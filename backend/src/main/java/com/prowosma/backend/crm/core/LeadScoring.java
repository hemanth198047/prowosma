package com.prowosma.backend.crm.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Deterministic lead scoring, configured as data (no code changes): each rule looks at one attribute of the lead and adds or removes points.
 * The result says why: every rule that fired is listed with its points, so a score can always be explained. No AI is involved.
 */
public final class LeadScoring {
    private LeadScoring() {}

    public enum Op { EQUALS, NOT_EQUALS, CONTAINS, IN, GT, LT, EXISTS, NOT_EXISTS }

    public record Rule(String id, String label, String field, Op op, String value, int points) {}

    /** Scores at or above {@code warm} are Warm, at or above {@code hot} Hot; below {@code warm}, Cold. */
    public record Model(int version, List<Rule> rules, int warm, int hot, int floor, int cap) {}

    public record Hit(String label, int points) {}

    public record Result(int score, String category, List<Hit> explanation) {}

    public static Result score(Model m, Map<String, Object> lead) {
        int total = 0;
        List<Hit> hits = new ArrayList<>();
        for (Rule r : m.rules()) {
            if (matches(r, lead)) { total += r.points(); hits.add(new Hit(r.label(), r.points())); }
        }
        total = Math.max(m.floor(), Math.min(m.cap(), total));
        return new Result(total, category(m, total), hits);
    }

    public static String category(Model m, int score) { return score >= m.hot() ? "HOT" : score >= m.warm() ? "WARM" : "COLD"; }

    /** Engagement fades: {@code pointsPerWeek} off for each full week of inactivity, never below the model's floor. */
    public static int decay(Model m, int score, long inactiveDays, int pointsPerWeek) {
        long weeks = Math.max(0, inactiveDays) / 7;
        return (int) Math.max(m.floor(), score - weeks * pointsPerWeek);
    }

    static boolean matches(Rule r, Map<String, Object> lead) {
        Object raw = lead.get(r.field());
        String have = raw == null ? "" : String.valueOf(raw).trim();
        String want = r.value() == null ? "" : r.value().trim();
        String h = have.toLowerCase(Locale.ROOT), w = want.toLowerCase(Locale.ROOT);
        return switch (r.op()) {
            case EXISTS -> !have.isEmpty();
            case NOT_EXISTS -> have.isEmpty();
            case EQUALS -> !have.isEmpty() && h.equals(w);
            case NOT_EQUALS -> !h.equals(w);
            case CONTAINS -> !have.isEmpty() && !w.isEmpty() && java.util.Arrays.stream(w.split("\\|")).anyMatch(x -> !x.isBlank() && h.contains(x.trim()));
            case IN -> !have.isEmpty() && java.util.Arrays.stream(w.split("\\|")).anyMatch(x -> h.equals(x.trim()));
            case GT -> num(have) != null && num(want) != null && num(have) > num(want);
            case LT -> num(have) != null && num(want) != null && num(have) < num(want);
        };
    }

    private static Double num(String s) { try { return Double.parseDouble(s); } catch (NumberFormatException e) { return null; } }

    /** A sensible starting model an administrator can change. */
    public static Model defaultModel() {
        return new Model(1, List.of(
                new Rule("title-senior", "Senior job title", "jobTitle", Op.CONTAINS, "chief|ceo|cto|cfo|vp|director|head of|founder|owner|president", 15),
                new Rule("business-email", "Business email address", "emailFreeMail", Op.EQUALS, "false", 10),
                new Rule("free-email", "Personal email address", "emailFreeMail", Op.EQUALS, "true", -5),
                new Rule("has-phone", "Phone number given", "phone", Op.EXISTS, "", 5),
                new Rule("has-company", "Company named", "companyName", Op.EXISTS, "", 5),
                new Rule("source-referral", "Came by referral", "source", Op.IN, "REFERRAL|PARTNER", 15),
                new Rule("source-web", "Asked through the website", "source", Op.IN, "WEBSITE_FORM|LANDING_PAGE|PHONE_ENQUIRY", 10),
                new Rule("budget-known", "Budget stated", "budget", Op.GT, "0", 10),
                new Rule("budget-large", "Large budget", "budget", Op.GT, "500000", 10),
                new Rule("meeting", "Meeting held", "meetings", Op.GT, "0", 15),
                new Rule("replied", "Replied to us", "replies", Op.GT, "0", 10),
                new Rule("unsubscribed", "Unsubscribed from messages", "unsubscribed", Op.EQUALS, "true", -20)
        ), 25, 50, 0, 100);
    }
}
