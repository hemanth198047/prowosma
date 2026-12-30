package com.prowosma.backend.crm.app;

import com.prowosma.backend.approvals.ApprovalBridge;
import com.prowosma.backend.approvals.ApprovalHub;
import com.prowosma.backend.crm.core.CrmNormalize;
import com.prowosma.backend.crm.model.CrmApprovalRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Puts the CRM's own approvals in the central My Approvals inbox, and gives them the same rules when someone leaves, a request waits too long or runs out:
 * the approver is replaced, a late request is also offered to someone else, an expired one closes. A person sees only the request's title, the rule, and the
 * record's name and kind: never the record.
 */
@Service
public class CrmApprovalBridge implements ApprovalBridge {
    private final CrmStore store; private final ApprovalHub hub;
    public CrmApprovalBridge(CrmStore store, @org.springframework.context.annotation.Lazy ApprovalHub hub) { this.store = store; this.hub = hub; }

    @Override public List<Map<String, Object>> pending(String org, String me) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (CrmApprovalRequest r : store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("status").is("PENDING")).with(Sort.by("createdAt")).limit(500), CrmApprovalRequest.class)) {
            if (r.getCurrentStep() >= r.getSteps().size()) continue;
            CrmApprovalRequest.Step st = r.getSteps().get(r.getCurrentStep());
            String turn = st.getApproverEmail(); String delegate = hub.activeDelegate(org, turn);
            boolean mine = me.equalsIgnoreCase(turn), covering = !mine && delegate != null && me.equalsIgnoreCase(delegate), esc = !mine && !covering && me.equalsIgnoreCase(st.getEscalatedTo());
            if (!mine && !covering && !esc) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("source", "CRM"); m.put("id", r.getId()); m.put("module", "CRM"); m.put("type", r.getRecordType()); m.put("title", r.getTitle());
            List<Map<String, String>> sum = new ArrayList<>();
            if (CrmApprovals.nameOf(r.getFacts()) != null) sum.add(Map.of("label", "Record", "value", CrmApprovals.nameOf(r.getFacts())));
            sum.add(Map.of("label", "Kind", "value", String.valueOf(r.getRecordType()))); if (r.getRuleName() != null) sum.add(Map.of("label", "Rule", "value", r.getRuleName()));
            m.put("summary", sum); m.put("requestedBy", r.getRequestedBy()); m.put("proposedByAi", false); m.put("status", r.getStatus());
            m.put("createdAt", r.getCreatedAt()); m.put("expiresAt", r.getExpiresAt()); m.put("stage", r.getCurrentStep() + 1); m.put("stages", r.getSteps().size());
            m.put("onBehalfOf", mine ? null : turn); m.put("selfRequest", me.equalsIgnoreCase(r.getRequestedBy()));
            m.put("canDecide", r.getRequestedBy() == null || !me.equalsIgnoreCase(r.getRequestedBy()));
            out.add(m);
        }
        return out;
    }

    /** This person can no longer approve: the step they were to decide goes to their alternate, manager or an administrator; with nobody eligible the request is closed. */
    @Override public int reroute(String org, String person, String why) {
        int n = 0;
        for (CrmApprovalRequest r : store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("status").is("PENDING").and("steps.approverEmail").regex("^" + java.util.regex.Pattern.quote(person) + "$", "i")).limit(1000), CrmApprovalRequest.class)) {
            for (int i = r.getCurrentStep(); i < r.getSteps().size(); i++) {
                CrmApprovalRequest.Step st = r.getSteps().get(i);
                if (!person.equalsIgnoreCase(st.getApproverEmail()) || !"WAITING".equals(st.getStatus())) continue;
                List<String> ex = new ArrayList<>(); r.getSteps().forEach(x -> ex.add(x.getApproverEmail())); if (r.getRequestedBy() != null) ex.add(r.getRequestedBy());
                String rep = hub.replacementFor(org, person, ex);
                String pre = "steps." + i;
                if (rep == null) {
                    store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is("PENDING")), new Update().set("status", "CANCELLED").set("decidedAt", Instant.now()).set("outcome", "Nobody eligible was left to decide (" + person + " " + why + ")"), CrmApprovalRequest.class);
                    n++; break;
                }
                Update u = new Update().set(pre + ".approverEmail", rep).set(pre + ".addedBecause", "Replaces " + person + " (" + why + ")").unset(pre + ".tokenHash").unset(pre + ".tokenExpiresAt").unset(pre + ".escalatedTo");
                if (i == r.getCurrentStep()) u.set(pre + ".askedAt", Instant.now()).unset(pre + ".remindedAt");
                var res = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is("PENDING").and(pre + ".approverEmail").is(st.getApproverEmail())), u, CrmApprovalRequest.class);
                if (res.getModifiedCount() > 0) n++;
            }
        }
        return n;
    }

    /** Closes expired requests and offers a request that has waited twice its deadline to the approver's alternate, manager or an administrator as well. */
    @Override public int sweep(Instant now) {
        int escalated = 0;
        for (CrmApprovalRequest r : store.mongo().find(Query.query(Criteria.where("status").is("PENDING")).limit(5000), CrmApprovalRequest.class)) {
            if (r.getExpiresAt() != null && now.isAfter(r.getExpiresAt())) {
                store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is("PENDING")), new Update().set("status", "EXPIRED").set("decidedAt", now).set("outcome", "Expired before anyone decided"), CrmApprovalRequest.class);
                continue;
            }
            if (r.getCurrentStep() >= r.getSteps().size() || r.getDeadlineHours() == null || r.getDeadlineHours() <= 0) continue;
            CrmApprovalRequest.Step st = r.getSteps().get(r.getCurrentStep());
            if (st.getAskedAt() == null || st.getEscalatedTo() != null || now.isBefore(st.getAskedAt().plus(2L * r.getDeadlineHours(), ChronoUnit.HOURS))) continue;
            List<String> ex = new ArrayList<>(); r.getSteps().forEach(x -> ex.add(x.getApproverEmail())); if (r.getRequestedBy() != null) ex.add(r.getRequestedBy());
            String rep = hub.replacementFor(org(r), st.getApproverEmail(), ex);
            if (rep == null) continue;
            String pre = "steps." + r.getCurrentStep();
            var res = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is("PENDING").and("currentStep").is(r.getCurrentStep()).and(pre + ".escalatedTo").is(null)), new Update().set(pre + ".escalatedTo", rep), CrmApprovalRequest.class);
            if (res.getModifiedCount() > 0) escalated++;
        }
        return escalated;
    }
    private static String org(CrmApprovalRequest r) { return r.getOrganizationId(); }
}
