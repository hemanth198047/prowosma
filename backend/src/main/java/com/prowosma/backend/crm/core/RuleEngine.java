package com.prowosma.backend.crm.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Decides whether an automation rule applies to an event, and checks a rule is well formed before it is saved. Pure: it does nothing itself. */
public final class RuleEngine {
    private RuleEngine() {}

    public static final Set<String> EVENTS = Set.of("LEAD_CREATED", "DEAL_CREATED", "DEAL_STAGE_CHANGED", "TICKET_CREATED", "LEAD_INACTIVE", "DEAL_INACTIVE");
    /** Events a daily job raises (the record is open and has had no activity or change for some days; conditions can test {@code daysInactive}). Not raised by a person's edit. */
    public static final Set<String> SCHEDULED_EVENTS = Set.of("LEAD_INACTIVE", "DEAL_INACTIVE");
    public static final Set<String> ACTIONS = Set.of("CREATE_FOLLOW_UP", "ADD_TAG", "ASSIGN_OWNER", "SEND_EMAIL", "REQUEST_APPROVAL");
    public static final Set<String> OPS = Set.of("EQUALS", "NOT_EQUALS", "CONTAINS", "IN", "GT", "LT", "EXISTS");

    public record Condition(String field, String op, String value) {}
    public record Action(String type, Map<String, String> params) {}

    /** Every condition must hold (AND). A rule with no conditions applies to every event of its type. */
    public static boolean matches(List<Condition> conditions, Map<String, Object> facts) {
        if (conditions == null) return true;
        for (Condition c : conditions) if (!one(c, facts)) return false;
        return true;
    }

    private static boolean one(Condition c, Map<String, Object> facts) {
        Object raw = facts.get(c.field());
        String actual = raw == null ? null : String.valueOf(raw);
        String want = c.value() == null ? "" : c.value();
        return switch (c.op()) {
            case "EXISTS" -> actual != null && !actual.isBlank();
            case "EQUALS" -> actual != null && actual.equalsIgnoreCase(want);
            case "NOT_EQUALS" -> actual == null || !actual.equalsIgnoreCase(want);
            case "CONTAINS" -> actual != null && actual.toLowerCase(Locale.ROOT).contains(want.toLowerCase(Locale.ROOT));
            case "IN" -> actual != null && java.util.Arrays.stream(want.split("\\|")).anyMatch(v -> v.trim().equalsIgnoreCase(actual));
            case "GT" -> number(actual) != null && number(want) != null && number(actual) > number(want);
            case "LT" -> number(actual) != null && number(want) != null && number(actual) < number(want);
            default -> false;
        };
    }

    private static Double number(String s) { try { return s == null ? null : Double.parseDouble(s); } catch (NumberFormatException e) { return null; } }

    /** Plain-language problems with a rule; empty when it can be saved. */
    public static List<String> validate(String name, String event, List<Condition> conditions, List<Action> actions) {
        List<String> p = new ArrayList<>();
        if (name == null || name.isBlank()) p.add("Give the rule a name.");
        if (event == null || !EVENTS.contains(event)) p.add("Choose when the rule runs.");
        if (conditions != null) for (Condition c : conditions) {
            if (c.field() == null || c.field().isBlank()) p.add("Every condition needs a field.");
            if (c.op() == null || !OPS.contains(c.op())) p.add("\"" + c.op() + "\" isn't a condition type.");
            else if (!"EXISTS".equals(c.op()) && (c.value() == null || c.value().isBlank())) p.add("The condition on " + c.field() + " needs a value.");
        }
        if (actions == null || actions.isEmpty()) { p.add("Add at least one thing for the rule to do."); return p; }
        if (actions.size() > 5) p.add("A rule can do at most 5 things.");
        for (Action a : actions) {
            if (a.type() == null || !ACTIONS.contains(a.type())) { p.add("\"" + a.type() + "\" isn't something a rule can do."); continue; }
            Map<String, String> m = a.params() == null ? Map.of() : a.params();
            switch (a.type()) {
                case "CREATE_FOLLOW_UP" -> {
                    if (m.getOrDefault("subject", "").isBlank()) p.add("A follow-up needs a subject.");
                    int days = days(m.get("dueInDays"));
                    if (days < 0 || days > 365) p.add("A follow-up is due in 0 to 365 days.");
                }
                case "ADD_TAG" -> { if (m.getOrDefault("tag", "").isBlank()) p.add("A tag action needs a tag."); }
                case "ASSIGN_OWNER" -> { if (!CrmNormalize.validEmail(CrmNormalize.email(m.get("ownerEmail")))) p.add("Assigning needs a valid e-mail address."); }
                case "SEND_EMAIL" -> {
                    String to = m.getOrDefault("to", "").trim();
                    if (!"OWNER".equalsIgnoreCase(to) && !CrmNormalize.validEmail(CrmNormalize.email(to))) p.add("An e-mail action goes to OWNER (the record's owner) or to a team member's e-mail address.");
                    if (m.getOrDefault("subject", "").isBlank() || m.get("subject").length() > 150) p.add("An e-mail needs a subject of up to 150 characters.");
                    if (m.getOrDefault("body", "").length() > 1000) p.add("An e-mail body can be up to 1000 characters.");
                }
                case "REQUEST_APPROVAL" -> {
                    List<String> who = approvers(m.get("approvers"));
                    if (who.isEmpty() || who.size() > 5) p.add("An approval needs 1 to 5 approvers, as e-mail addresses separated by commas.");
                    else if (who.stream().anyMatch(x -> !CrmNormalize.validEmail(x))) p.add("Every approver must be a valid e-mail address.");
                    else if (who.stream().distinct().count() != who.size()) p.add("Each approver can appear once.");
                    if (m.getOrDefault("title", "").length() > 120) p.add("An approval title can be up to 120 characters.");
                    if (!m.getOrDefault("deadlineHours", "").isBlank()) { int h = days(m.get("deadlineHours")); if (h < 1 || h > 720) p.add("The approval deadline is 1 to 720 hours, or left blank for none."); }
                }
                default -> { }
            }
        }
        if (actions.stream().filter(a -> "REQUEST_APPROVAL".equals(a.type())).count() > 1) p.add("A rule can ask for approval once. Put what should wait for it after that step.");
        return p;
    }

    public static int days(String s) { try { return s == null || s.isBlank() ? 0 : Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return -1; } }

    /** The approvers named in an approval action, in order, lower-cased. */
    public static List<String> approvers(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String x : raw.split("[,;\\s]+")) { String e = CrmNormalize.email(x); if (e != null && !e.isBlank()) out.add(e); }
        return out;
    }
}
