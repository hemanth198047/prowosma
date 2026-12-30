package com.prowosma.backend.mfg;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.payroll.HrPayroll;
import com.prowosma.backend.hr.payroll.PayAssignment;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * MFG-010 authorised rates. A work centre's labour and machine rates can be taken from the payroll and asset masters, in two separate steps by separate permissions:
 * a payroll administrator (for labour) or an assets manager (for machines) RELEASES a snapshot, which keeps only the resulting hourly rate, the number of people or machines behind it and the inputs
 * (never anyone's pay); a manufacturing manager then APPLIES a released snapshot to a work centre. A snapshot is never edited. Labour needs at least three people so no one person's pay can be worked out.
 * Labour uses each person's current basic pay plus an on-cost percentage you give; machine rate uses straight-line depreciation (cost less salvage over useful life) per machine-hour.
 * Orders already completed keep the cost they were completed with.
 */
@Service
public class MfgRates {
    static final String SNAPS = "mfg_rate_snapshots";
    private final OpsStore store; private final MongoTemplate mongo; private final OpsContext context; private final HrContext hr; private final HrPayroll payroll;
    public MfgRates(OpsStore store, OpsContext context, HrContext hr, HrPayroll payroll) { this.store = store; this.mongo = store.mongo(); this.context = context; this.hr = hr; this.payroll = payroll; }

    private static BigDecimal bd(Object o) { return o == null ? BigDecimal.ZERO : o instanceof org.bson.types.Decimal128 d ? d.bigDecimalValue() : new BigDecimal(String.valueOf(o)); }
    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    @SuppressWarnings("unchecked")
    public Map<String, Object> release(OpsContext.Ctx c, Map<String, Object> b) {
        String wcId = str(b.get("workCenterId"));
        store.get(c, MfgService.WC, wcId, "work centre");
        BigDecimal hours = num(b.get("hoursPerMonth"), "Productive hours per month", 2, false, true);
        if (hours.compareTo(new BigDecimal("744")) > 0) throw OpsException.invalid("INVALID_HOURS", "A month has at most 744 hours.");
        Document snap = new Document("workCenterId", wcId).append("hoursPerMonth", dec(hours)).append("releasedBy", c.email()).append("status", "RELEASED");
        boolean any = false;
        if (b.get("employeeIds") instanceof List<?> emps && !emps.isEmpty()) {
            boolean admin;
            try { admin = payroll.isPayrollAdmin(hr.of(c.email())); } catch (RuntimeException e) { admin = false; }
            if (!admin) throw OpsException.forbidden("Only a payroll administrator can release a labour rate from payroll.");
            Set<String> ids = new LinkedHashSet<>(); for (Object o : emps) ids.add(str(o));
            if (ids.size() < 3) throw OpsException.invalid("TOO_FEW_PEOPLE", "A labour rate needs at least 3 people so nobody's pay can be read from it.");
            BigDecimal onCost = Optional.ofNullable(num(b.get("onCostPercent"), "On-cost percentage", 2, true, false)).orElse(BigDecimal.ZERO);
            if (onCost.compareTo(new BigDecimal("200")) > 0) throw OpsException.invalid("INVALID_PERCENT", "On-costs above 200% look like a mistake.");
            String today = LocalDate.now().toString(); BigDecimal total = BigDecimal.ZERO;
            for (String id : ids) {
                PayAssignment a = mongo.findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("employeeId").is(id).and("effectiveFrom").lte(today)).with(Sort.by(Sort.Direction.DESC, "effectiveFrom")), PayAssignment.class);
                if (a == null || a.getMonthlyBasic() == null) throw OpsException.invalid("NO_PAY", "One of those people has no pay on record in payroll.");
                total = total.add(a.getMonthlyBasic());
            }
            BigDecimal avg = total.divide(BigDecimal.valueOf(ids.size()), 6, RoundingMode.HALF_UP);
            BigDecimal rate = avg.multiply(BigDecimal.ONE.add(onCost.divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP))).divide(hours, 2, RoundingMode.HALF_UP);
            snap.append("laborCostPerHour", dec(rate)).append("laborBasis", new Document("people", ids.size()).append("onCostPercent", dec(onCost)).append("source", "payroll basic pay, current versions on " + today));
            any = true;
        }
        if (b.get("assetIds") instanceof List<?> as && !as.isEmpty()) {
            if (!context.of(c.email(), OpsContext.ASSETS).manager()) throw OpsException.forbidden("Only an assets manager can release a machine rate from the asset register.");
            Set<String> ids = new LinkedHashSet<>(); for (Object o : as) ids.add(str(o));
            BigDecimal monthly = BigDecimal.ZERO;
            for (String id : ids) {
                Document a = mongo.findOne(Query.query(org(c).and("_id").is(id)), Document.class, "ast_assets");
                if (a == null) throw OpsException.notFound("asset");
                if (a.get("purchaseCost") == null || a.getInteger("usefulLifeMonths") == null || a.getInteger("usefulLifeMonths") <= 0) throw OpsException.invalid("NO_COST_DATA", "Asset " + a.getString("tag") + " has no purchase cost or useful life recorded.");
                monthly = monthly.add(bd(a.get("purchaseCost")).subtract(bd(a.get("salvageValue"))).max(BigDecimal.ZERO).divide(BigDecimal.valueOf(a.getInteger("usefulLifeMonths")), 6, RoundingMode.HALF_UP));
            }
            BigDecimal rate = monthly.divide(BigDecimal.valueOf(ids.size()), 6, RoundingMode.HALF_UP).divide(hours, 2, RoundingMode.HALF_UP);
            snap.append("machineCostPerHour", dec(rate)).append("machineBasis", new Document("machines", ids.size()).append("source", "asset register: straight-line depreciation per machine-hour"));
            any = true;
        }
        if (!any) throw OpsException.invalid("NO_SOURCE", "Choose people from payroll or machines from the asset register.");
        store.insert(c, SNAPS, snap);
        store.audit(c, "manufacturing", "rates", wcId, "RATE_SNAPSHOT_RELEASED", c.email());
        return view(snap);
    }

    private static Map<String, Object> view(Document d) { Map<String, Object> m = new LinkedHashMap<>(OpsStore.view(d)); return m; }

    public List<Map<String, Object>> snapshots(OpsContext.Ctx c) { c.requireManager(); return OpsStore.views(store.list(c, SNAPS, null, Sort.by(Sort.Direction.DESC, "createdAt"), 200)); }

    /** Puts a released snapshot's rates on its work centre. Only the rates the snapshot has are changed. */
    public Map<String, Object> apply(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document s = store.get(c, SNAPS, id, "rate snapshot");
        if (!"RELEASED".equals(s.getString("status"))) throw OpsException.conflict("ALREADY_APPLIED", "That snapshot was already applied.");
        Update up = new Update(); if (s.get("laborCostPerHour") != null) up.set("laborCostPerHour", s.get("laborCostPerHour")); if (s.get("machineCostPerHour") != null) up.set("machineCostPerHour", s.get("machineCostPerHour"));
        long n = mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org()).and("status").is("RELEASED")), new Update().set("status", "APPLIED").set("appliedBy", c.email()).set("appliedAt", new Date()), SNAPS).getModifiedCount();
        if (n != 1) throw OpsException.conflict("ALREADY_APPLIED", "That snapshot was already applied.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(s.getString("workCenterId")).and("organizationId").is(c.org())), up, MfgService.WC);
        store.audit(c, "manufacturing", "rates", s.getString("workCenterId"), "RATE_SNAPSHOT_APPLIED", id);
        return view(store.get(c, SNAPS, id, "rate snapshot"));
    }
}
