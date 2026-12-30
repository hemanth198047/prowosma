package com.prowosma.backend.hr.payroll;

import org.springframework.data.mongodb.core.query.Query;

import java.util.*;

final class PayPlacement {
    private PayPlacement() {}

    /** The rule that places this person for pay effective on this date: the most specific (designation and department) then highest priority. Null when none match; AMBIGUOUS when two equally good ones disagree. */
    static PayPlacementRule match(org.springframework.data.mongodb.core.MongoTemplate mongo, String orgId, String designationId, String departmentId, String onDate) {
        List<PayPlacementRule> hits = new ArrayList<>();
        for (PayPlacementRule r : mongo.find(Query.query(org.springframework.data.mongodb.core.query.Criteria.where("organizationId").is(orgId).and("active").is(true).and("effectiveFrom").lte(onDate)), PayPlacementRule.class)) {
            if (r.getDesignationId() != null && !r.getDesignationId().equals(designationId)) continue;
            if (r.getDepartmentId() != null && !r.getDepartmentId().equals(departmentId)) continue;
            hits.add(r);
        }
        if (hits.isEmpty()) return null;
        hits.sort(Comparator.comparingInt((PayPlacementRule r) -> (r.getDesignationId() != null ? 1 : 0) + (r.getDepartmentId() != null ? 1 : 0)).thenComparingInt(PayPlacementRule::getPriority).reversed());
        PayPlacementRule top = hits.get(0);
        for (int i = 1; i < hits.size(); i++) {
            PayPlacementRule o = hits.get(i);
            int sa = (top.getDesignationId() != null ? 1 : 0) + (top.getDepartmentId() != null ? 1 : 0), sb = (o.getDesignationId() != null ? 1 : 0) + (o.getDepartmentId() != null ? 1 : 0);
            if (sa == sb && top.getPriority() == o.getPriority() && !o.getGradeId().equals(top.getGradeId())) { PayPlacementRule amb = new PayPlacementRule(); amb.setId("AMBIGUOUS"); return amb; }
        }
        return top;
    }
}
