package com.prowosma.backend.bi;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Dashboards of headline metrics. A dashboard holds metric keys, not numbers: opening it computes each metric for the person opening it, so a metric they may not see
 * (module off, no access) is shown as unavailable instead of a zero. The maker picks the metrics, the view of each (card, trend line or gauge) and the order.
 */
@Service
public class BiDashboards {
    static final int MAX_PER_PERSON = 20, MAX_WIDGETS = 16;
    private final MongoTemplate mongo;
    private final OpsContext ops;
    private final BusinessOverview overview;

    public BiDashboards(MongoTemplate mongo, OpsContext ops, BusinessOverview overview) { this.mongo = mongo; this.ops = ops; this.overview = overview; }

    private Criteria visible(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()).orOperator(Criteria.where("ownerEmail").is(c.email()), Criteria.where("shared").is(true)); }

    private BiDashboard mine(OpsContext.Ctx c, String id) {
        BiDashboard d = id == null ? null : mongo.findOne(Query.query(Criteria.where("_id").is(id).andOperator(visible(c))), BiDashboard.class);
        if (d == null) throw OpsException.notFound("dashboard");
        return d;
    }

    public List<Map<String, Object>> list(String email) {
        OpsContext.Ctx c = ops.of(email, BusinessOverview.MODULE);
        List<Map<String, Object>> out = new ArrayList<>();
        for (BiDashboard d : mongo.find(new Query(visible(c)).with(Sort.by("name")).limit(100), BiDashboard.class)) out.add(view(d, c));
        return out;
    }

    private Map<String, Object> view(BiDashboard d, OpsContext.Ctx c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.getId()); m.put("name", d.getName()); m.put("shared", d.isShared()); m.put("widgets", d.getWidgets()); m.put("mine", d.getOwnerEmail().equalsIgnoreCase(c.email())); m.put("owner", d.getOwnerEmail());
        return m;
    }

    private void fill(OpsContext.Ctx c, BiDashboard d, Map<String, Object> b) {
        String name = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
        if (name.isEmpty() || name.length() > 100) throw OpsException.invalid("INVALID_NAME", "Give the dashboard a name of up to 100 characters.");
        d.setName(name);
        d.setShared(Boolean.TRUE.equals(b.get("shared")) || "true".equals(String.valueOf(b.get("shared"))));
        Object raw = b.get("widgets");
        List<Map<String, String>> clean = new ArrayList<>();
        if (raw instanceof List<?> l) {
            if (l.size() > MAX_WIDGETS) throw OpsException.invalid("TOO_MANY", "A dashboard holds at most " + MAX_WIDGETS + " widgets.");
            Set<String> keys = new HashSet<>(); for (Map<String, Object> r : overview.overview(c.email())) keys.add(String.valueOf(r.get("key")));
            for (Object o : l) {
                if (!(o instanceof Map<?, ?> w)) throw OpsException.invalid("INVALID_WIDGET", "A widget needs a metric and a view.");
                String metric = String.valueOf(w.get("metric")), view = w.get("view") == null ? "CARD" : String.valueOf(w.get("view")).toUpperCase(Locale.ROOT);
                if (!keys.contains(metric)) throw OpsException.invalid("UNKNOWN_METRIC", "You can only put metrics you can see on a dashboard.");
                if (!Set.of("CARD", "TREND", "GAUGE").contains(view)) throw OpsException.invalid("INVALID_VIEW", "A widget's view is CARD, TREND or GAUGE.");
                String title = w.get("title") == null ? "" : String.valueOf(w.get("title")).trim();
                if (title.length() > 100) throw OpsException.invalid("INVALID_TITLE", "A widget title can be up to 100 characters.");
                Map<String, String> m = new LinkedHashMap<>(); m.put("metric", metric); m.put("view", view); if (!title.isEmpty()) m.put("title", title); clean.add(m);
            }
        }
        d.setWidgets(clean);
    }

    public Map<String, Object> create(String email, Map<String, Object> b) {
        OpsContext.Ctx c = ops.of(email, BusinessOverview.MODULE);
        if (mongo.count(Query.query(Criteria.where("organizationId").is(c.org()).and("ownerEmail").is(c.email())), BiDashboard.class) >= MAX_PER_PERSON) throw OpsException.conflict("TOO_MANY", "You can keep up to " + MAX_PER_PERSON + " dashboards.");
        BiDashboard d = new BiDashboard(); d.setId(UUID.randomUUID().toString()); d.setOrganizationId(c.org()); d.setOwnerEmail(c.email()); d.setCreatedAt(Instant.now()); d.setUpdatedAt(d.getCreatedAt());
        fill(c, d, b); mongo.save(d);
        return view(d, c);
    }

    public Map<String, Object> update(String email, String id, Map<String, Object> b) {
        OpsContext.Ctx c = ops.of(email, BusinessOverview.MODULE);
        BiDashboard d = mine(c, id);
        if (!d.getOwnerEmail().equalsIgnoreCase(c.email())) throw OpsException.forbidden("Only the person who made this dashboard can change it.");
        fill(c, d, b); d.setUpdatedAt(Instant.now()); mongo.save(d);
        return view(d, c);
    }

    public void remove(String email, String id) {
        OpsContext.Ctx c = ops.of(email, BusinessOverview.MODULE);
        BiDashboard d = mine(c, id);
        if (!d.getOwnerEmail().equalsIgnoreCase(c.email())) throw OpsException.forbidden("Only the person who made this dashboard can remove it.");
        mongo.remove(d);
    }

    /** The widgets with their current numbers, worked out for the person asking. */
    public Map<String, Object> run(String email, String id) {
        OpsContext.Ctx c = ops.of(email, BusinessOverview.MODULE);
        BiDashboard d = mine(c, id);
        Map<String, Map<String, Object>> now = new HashMap<>();
        for (Map<String, Object> r : overview.overview(email)) now.put(String.valueOf(r.get("key")), r);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, String> w : d.getWidgets()) {
            Map<String, Object> m = new LinkedHashMap<>(); m.put("metric", w.get("metric")); m.put("view", w.get("view"));
            Map<String, Object> r = now.get(w.get("metric"));
            if (r == null) { m.put("title", w.get("title") != null ? w.get("title") : w.get("metric")); m.put("available", false); m.put("reason", "You can't see this number, or its module is off."); }
            else {
                m.put("available", true); m.put("title", w.get("title") != null ? w.get("title") : r.get("label")); m.put("value", r.get("value")); m.put("unit", r.get("unit")); m.put("definition", r.get("definition"));
                if (r.containsKey("threshold")) { m.put("threshold", r.get("threshold")); m.put("breached", r.get("breached")); }
                if ("TREND".equals(w.get("view"))) m.put("history", overview.recorded(c.org(), w.get("metric")));   // visibility was already worked out above
            }
            out.add(m);
        }
        Map<String, Object> res = new LinkedHashMap<>(); res.put("id", d.getId()); res.put("name", d.getName()); res.put("widgets", out);
        return res;
    }
}
