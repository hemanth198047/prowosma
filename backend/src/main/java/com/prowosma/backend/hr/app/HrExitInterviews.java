package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrExitInterview;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Exit interviews (HR-008). HR administrators record what a leaver said; the summary hides itself until there are enough interviews that no one can be picked out. */
@Service
public class HrExitInterviews {
    public static final int MIN_FOR_SUMMARY = 5;
    private static final Set<String> REASONS = Set.of("BETTER_PAY", "CAREER_GROWTH", "MANAGER", "WORK_CULTURE", "RELOCATION", "PERSONAL", "HEALTH", "RETIREMENT", "OTHER");
    private static final Set<String> YMN = Set.of("YES", "NO", "MAYBE");
    private final MongoTemplate mongo;

    public HrExitInterviews(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private static String text(Map<String, Object> b, String k) { return b.get(k) == null ? "" : String.valueOf(b.get(k)).trim(); }

    private Map<String, Object> view(HrExitInterview x) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", x.getId()); m.put("employeeId", x.getEmployeeId()); m.put("conductedOn", x.getConductedOn()); m.put("interviewer", x.getInterviewer());
        m.put("primaryReason", x.getPrimaryReason()); m.put("wouldRecommend", x.getWouldRecommend()); m.put("wouldReturn", x.getWouldReturn());
        m.put("whatWorked", x.getWhatWorked()); m.put("whatToImprove", x.getWhatToImprove()); m.put("updatedBy", x.getUpdatedBy());
        return m;
    }

    public Map<String, Object> get(HrContext.Ctx c, String employeeId) {
        c.requireAdmin();
        HrExitInterview x = mongo.findOne(Query.query(org(c.org()).and("employeeId").is(employeeId)), HrExitInterview.class);
        return x == null ? null : view(x);
    }

    /** Records or replaces the interview of a person who has left. */
    public Map<String, Object> save(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        c.requireAdmin();
        HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(employeeId)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        if (!"TERMINATED".equals(e.getStatus())) throw HrException.conflict("NOT_LEFT", "Exit interviews are recorded once the person's exit has been recorded.");
        String reason = text(b, "primaryReason"), rec = text(b, "wouldRecommend"), ret = text(b, "wouldReturn");
        if (!REASONS.contains(reason)) throw HrException.invalid("INVALID_REASON", "The main reason is one of " + new TreeSet<>(REASONS) + ".");
        if (!YMN.contains(rec) || !YMN.contains(ret)) throw HrException.invalid("INVALID_ANSWER", "Answer YES, NO or MAYBE.");
        String when = text(b, "conductedOn");
        try { when = LocalDate.parse(when).toString(); } catch (DateTimeParseException ex) { throw HrException.invalid("INVALID_DATE", "Enter the interview date as year-month-day."); }
        String worked = text(b, "whatWorked"), improve = text(b, "whatToImprove");
        if (worked.length() > 3000 || improve.length() > 3000) throw HrException.invalid("TOO_LONG", "Each comment can be up to 3,000 characters.");
        HrExitInterview x = mongo.findOne(Query.query(org(c.org()).and("employeeId").is(employeeId)), HrExitInterview.class);
        if (x == null) { x = new HrExitInterview(); x.setOrganizationId(c.org()); x.setEmployeeId(employeeId); x.setCreatedAt(Instant.now()); x.setInterviewer(c.email()); }
        x.setConductedOn(when); x.setPrimaryReason(reason); x.setWouldRecommend(rec); x.setWouldReturn(ret); x.setWhatWorked(worked.isEmpty() ? null : worked); x.setWhatToImprove(improve.isEmpty() ? null : improve);
        x.setUpdatedBy(c.email()); x.setUpdatedAt(Instant.now());
        try { mongo.save(x); } catch (org.springframework.dao.DuplicateKeyException ex) { throw HrException.conflict("SAVED_ELSEWHERE", "Someone just saved this interview. Reload it and try again."); }
        return view(x);
    }

    /** Why people leave and whether they would recommend the company. Counts only, no names, and nothing at all below {@value #MIN_FOR_SUMMARY} interviews. */
    public Map<String, Object> summary(HrContext.Ctx c) {
        c.requireAdmin();
        List<HrExitInterview> all = mongo.find(Query.query(org(c.org())), HrExitInterview.class);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("interviews", all.size()); m.put("minimum", MIN_FOR_SUMMARY);
        if (all.size() < MIN_FOR_SUMMARY) { m.put("hidden", true); return m; }
        Map<String, Integer> reasons = new TreeMap<>(), rec = new TreeMap<>(), ret = new TreeMap<>();
        for (HrExitInterview x : all) { reasons.merge(x.getPrimaryReason(), 1, Integer::sum); rec.merge(x.getWouldRecommend(), 1, Integer::sum); ret.merge(x.getWouldReturn(), 1, Integer::sum); }
        m.put("hidden", false); m.put("reasons", reasons); m.put("wouldRecommend", rec); m.put("wouldReturn", ret);
        return m;
    }
}
