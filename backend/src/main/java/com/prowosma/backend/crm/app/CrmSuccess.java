package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Account health for customers, worked out on request from tickets, logged contact and contracts. Nothing is stored or guessed: a source the
 * caller's role cannot read is left out and named in {@code ignored}, so a green score never hides a gap.
 */
@Service
public class CrmSuccess {
    static final Set<String> CONTACT_TYPES = Set.of("CALL", "EMAIL", "MEETING", "MESSAGE");
    private static final int LIMIT = 300;

    private final CrmStore store;

    public CrmSuccess(CrmStore store) { this.store = store; }

    public Map<String, Object> overview(CrmContext.Ctx ctx, String band) {
        ctx.require(CrmObject.HEALTH, CrmAction.READ);
        CrmStore.Scan<CrmCompany> cs = store.scan(CrmCompany.class, ctx, CrmObject.COMPANY, Criteria.where("type").is("CUSTOMER"), LIMIT);
        Map<String, Object> out = rows(ctx, cs.items());
        @SuppressWarnings("unchecked") List<Map<String, Object>> rows = (List<Map<String, Object>>) out.get("accounts");
        if (band != null && !band.isBlank()) rows.removeIf(r -> !band.equalsIgnoreCase(String.valueOf(r.get("band"))));
        out.put("isPartial", cs.partial());
        return out;
    }

    public Map<String, Object> forCompany(CrmContext.Ctx ctx, String companyId) {
        ctx.require(CrmObject.HEALTH, CrmAction.READ);
        CrmCompany c = store.load(CrmCompany.class, ctx, CrmObject.COMPANY, CrmAction.READ, companyId, "company");
        Map<String, Object> out = rows(ctx, List.of(c));
        @SuppressWarnings("unchecked") List<Map<String, Object>> rows = (List<Map<String, Object>>) out.get("accounts");
        out.put("account", rows.get(0));
        out.remove("accounts");
        return out;
    }

    private Map<String, Object> rows(CrmContext.Ctx ctx, List<CrmCompany> companies) {
        List<String> ignored = new ArrayList<>();
        List<String> ids = companies.stream().map(CrmCompany::getId).toList();
        Map<String, List<CrmTicket>> tickets = new HashMap<>();
        Map<String, List<CrmContract>> contracts = new HashMap<>();
        Map<String, Instant> lastContact = new HashMap<>();
        Set<String> anyActivity = new HashSet<>();
        Set<String> openRenewals = new HashSet<>();
        if (!ids.isEmpty()) {
            if (ctx.can(CrmObject.TICKET, CrmAction.READ))
                for (CrmTicket t : store.scan(CrmTicket.class, ctx, CrmObject.TICKET, Criteria.where("companyId").in(ids), 2000).items()) tickets.computeIfAbsent(t.getCompanyId(), k -> new ArrayList<>()).add(t);
            else ignored.add("tickets");
            if (ctx.can(CrmObject.CONTRACT, CrmAction.READ)) {
                List<CrmContract> all = store.scan(CrmContract.class, ctx, CrmObject.CONTRACT, Criteria.where("companyId").in(ids), 1000).items();
                for (CrmContract k : all) contracts.computeIfAbsent(k.getCompanyId(), x -> new ArrayList<>()).add(k);
                List<String> renewalIds = all.stream().map(CrmContract::getRenewalDealId).filter(Objects::nonNull).toList();
                if (!renewalIds.isEmpty() && ctx.can(CrmObject.DEAL, CrmAction.READ))
                    for (CrmDeal d : store.scan(CrmDeal.class, ctx, CrmObject.DEAL, Criteria.where("_id").in(renewalIds).and("status").is("OPEN"), 1000).items()) openRenewals.add(d.getId());
            } else ignored.add("contracts");
            if (ctx.can(CrmObject.ACTIVITY, CrmAction.READ)) {
                List<String> links = ids.stream().map(i -> "COMPANY:" + i).toList();
                for (CrmActivity a : store.scan(CrmActivity.class, ctx, CrmObject.ACTIVITY, Criteria.where("links").in(links).and("status").is("COMPLETED"), 3000).items())
                    for (String l : a.getLinks()) if (l.startsWith("COMPANY:")) {
                        String cid = l.substring(8);
                        anyActivity.add(cid);
                        Instant at = a.getCompletedAt() != null ? a.getCompletedAt() : a.getCreatedAt();
                        if (CONTACT_TYPES.contains(a.getType()) && at != null) lastContact.merge(cid, at, (x, y) -> x.isAfter(y) ? x : y);
                    }
            } else ignored.add("activities");
        }

        Instant now = Instant.now();
        List<Map<String, Object>> accounts = new ArrayList<>();
        for (CrmCompany c : companies) {
            List<CrmTicket> ts = tickets.getOrDefault(c.getId(), List.of());
            int open = 0, breached = 0, urgent = 0;
            for (CrmTicket t : ts) {
                boolean isOpen = !Set.of("RESOLVED", "CLOSED").contains(t.getStatus());
                if (isOpen) { open++; if ("URGENT".equals(t.getPriority())) urgent++; }
                boolean recent = isOpen || (t.getCreatedAt() != null && Duration.between(t.getCreatedAt(), now).toDays() <= 90);
                if (recent && missed(t, now)) breached++;
            }
            CrmContract k = contracts.getOrDefault(c.getId(), List.of()).stream().filter(x -> !"TERMINATED".equals(x.getStatus()) && x.getEndDate() != null)
                    .max(Comparator.comparing(CrmContract::getEndDate)).orElse(null);
            String state = k == null ? null : ContractDates.state(k.getStartDate(), k.getEndDate(), k.getNoticeDays(), LocalDate.now()).name();
            Instant lc = lastContact.get(c.getId());
            Integer days = lc == null ? null : (int) Duration.between(lc, now).toDays();
            HealthScore.Result r = HealthScore.compute(new HealthScore.Inputs(open, breached, urgent, days, state, k != null && k.getRenewalDealId() != null && openRenewals.contains(k.getRenewalDealId()), anyActivity.contains(c.getId())));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("companyId", c.getId()); row.put("name", c.getName()); row.put("ownerEmail", c.getOwnerEmail());
            row.put("score", r.score()); row.put("band", r.band().name());
            row.put("reasons", r.reasons().stream().map(x -> Map.<String, Object>of("text", x.text(), "points", x.points())).toList());
            row.put("openTickets", open); row.put("daysSinceContact", days);
            row.put("contractEnds", k == null ? null : k.getEndDate().toString()); row.put("contractState", state);
            accounts.add(row);
        }
        accounts.sort(Comparator.comparing((Map<String, Object> m) -> m.get("score") == null ? 1000 : (Integer) m.get("score")).thenComparing(m -> String.valueOf(m.get("name"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("accounts", accounts);
        out.put("ignored", ignored);
        return out;
    }

    /** A ticket missed its target if it was answered or resolved late, or is still waiting past a due time (time waiting on the customer already extended the due time). */
    static boolean missed(CrmTicket t, Instant now) {
        Instant created = t.getCreatedAt() == null ? now : t.getCreatedAt();
        boolean r = t.getResponseDueAt() != null && SlaPolicy.state(created, t.getResponseDueAt(), t.getFirstResponseAt(), now) == SlaPolicy.State.BREACHED;
        boolean s = t.getResolutionDueAt() != null && SlaPolicy.state(created, t.getResolutionDueAt(), t.getResolvedAt(), now) == SlaPolicy.State.BREACHED
                && !("WAITING_CUSTOMER".equals(t.getStatus()));
        return r || s;
    }
}
