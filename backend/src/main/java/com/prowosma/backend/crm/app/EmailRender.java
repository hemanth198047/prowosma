package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.CrmException;
import org.springframework.web.util.HtmlUtils;

import java.util.*;
import java.util.function.BiFunction;
import java.util.regex.*;

/** Turns template blocks into e-mail HTML. Everything a person typed is escaped; links must be http(s); merge fields come from a fixed list. */
final class EmailRender {
    private EmailRender() {}
    static final Set<String> TYPES = Set.of("HEADING", "TEXT", "IMAGE", "BUTTON", "DIVIDER", "SPACER");
    static final Set<String> FIELDS = Set.of("firstName", "lastName", "name", "email");
    static final int MAX_BLOCKS = 40, MAX_TEXT = 5000;
    private static final Pattern FIELD = Pattern.compile("\\{\\{\\s*([A-Za-z]+)\\s*}}");
    private static final Pattern URL = Pattern.compile("^https?://[^\\s<>\"']{3,1000}$");

    static String s(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    /** Checks and cleans blocks for saving; throws a plain message on the first problem. */
    static List<Map<String, Object>> clean(Object raw) {
        if (!(raw instanceof List<?> in) || in.isEmpty()) throw CrmException.invalid("Add at least one block.");
        if (in.size() > MAX_BLOCKS) throw CrmException.invalid("At most " + MAX_BLOCKS + " blocks.");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : in) {
            if (!(o instanceof Map<?, ?> m)) throw CrmException.invalid("A block isn't valid.");
            String type = s(m.get("type")).toUpperCase(Locale.ROOT);
            if (!TYPES.contains(type)) throw CrmException.invalid("\"" + type + "\" isn't a block type. Use heading, text, image, button, divider or spacer.");
            Map<String, Object> b = new LinkedHashMap<>(); b.put("type", type);
            switch (type) {
                case "HEADING", "TEXT" -> { String t = s(m.get("text")); if (t.isEmpty() || t.length() > MAX_TEXT) throw CrmException.invalid("Text is required and at most " + MAX_TEXT + " characters."); fields(t); b.put("text", t); }
                case "IMAGE" -> { b.put("url", url(m.get("url"), "An image needs an https:// address.")); String alt = s(m.get("alt")); if (alt.length() > 200) throw CrmException.invalid("Alternative text is at most 200 characters."); b.put("alt", alt); }
                case "BUTTON" -> { String l = s(m.get("label")); if (l.isEmpty() || l.length() > 60) throw CrmException.invalid("A button needs a label of up to 60 characters."); b.put("label", l); b.put("url", url(m.get("url"), "A button needs a link starting with http:// or https://.")); }
                default -> { }
            }
            out.add(b);
        }
        return out;
    }

    private static String url(Object v, String msg) { String u = s(v); if (!URL.matcher(u).matches()) throw CrmException.invalid(msg); return u; }

    /** Refuses {{unknown}} fields so a typo can't reach a customer as raw braces. */
    static void fields(String t) {
        Matcher m = FIELD.matcher(t);
        while (m.find()) if (!FIELDS.contains(m.group(1))) throw CrmException.invalid("{{" + m.group(1) + "}} isn't a merge field. Use firstName, lastName, name or email.");
    }

    static String merge(String t, Map<String, String> vars) {
        Matcher m = FIELD.matcher(t); StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(vars.getOrDefault(m.group(1), "")));
        m.appendTail(sb); return sb.toString();
    }

    /** Subject lines are plain text: merged, and stripped of line breaks so a name can't inject a header. */
    static String subject(String t, Map<String, String> vars) { return merge(t, vars).replaceAll("[\\r\\n]+", " ").trim(); }

    private static String h(String t) { return HtmlUtils.htmlEscape(t); }

    /**
     * @param link maps (button number, address) to the address to put in the mail: the tracking address, or the address itself
     */
    static String html(List<Map<String, Object>> blocks, String preheader, Map<String, String> vars, String address, String unsubUrl, String pixelUrl, BiFunction<Integer, String, String> link) {
        StringBuilder b = new StringBuilder("<!doctype html><html><body style=\"margin:0;background:#f4f4f5\"><div style=\"display:none;max-height:0;overflow:hidden\">").append(h(merge(preheader == null ? "" : preheader, vars))).append("</div>")
            .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\"><tr><td align=\"center\"><table role=\"presentation\" width=\"600\" style=\"max-width:600px;background:#fff;font-family:Arial,sans-serif;color:#111\" cellpadding=\"0\" cellspacing=\"0\"><tr><td style=\"padding:24px\">");
        int button = 0;
        for (Map<String, Object> bl : blocks) {
            switch (s(bl.get("type"))) {
                case "HEADING" -> b.append("<h1 style=\"font-size:24px;margin:0 0 12px\">").append(h(merge(s(bl.get("text")), vars))).append("</h1>");
                case "TEXT" -> b.append("<p style=\"font-size:15px;line-height:1.5;margin:0 0 12px\">").append(h(merge(s(bl.get("text")), vars)).replace("\n", "<br>")).append("</p>");
                case "IMAGE" -> b.append("<p style=\"margin:0 0 12px\"><img src=\"").append(h(s(bl.get("url")))).append("\" alt=\"").append(h(s(bl.get("alt")))).append("\" style=\"max-width:100%;height:auto\"></p>");
                case "BUTTON" -> { b.append("<p style=\"margin:0 0 16px\"><a href=\"").append(h(link.apply(button++, s(bl.get("url"))))).append("\" style=\"background:#1d4ed8;color:#fff;text-decoration:none;padding:10px 18px;border-radius:6px;display:inline-block\">").append(h(s(bl.get("label")))).append("</a></p>"); }
                case "DIVIDER" -> b.append("<hr style=\"border:0;border-top:1px solid #ddd;margin:16px 0\">");
                case "SPACER" -> b.append("<div style=\"height:24px\"></div>");
                default -> { }
            }
        }
        b.append("<hr style=\"border:0;border-top:1px solid #ddd;margin:24px 0 8px\"><p style=\"font-size:12px;color:#666;margin:0\">").append(h(address).replace("\n", "<br>")).append("<br>You are receiving this because you agreed to hear from us. <a href=\"").append(h(unsubUrl)).append("\">Unsubscribe</a></p>");
        if (pixelUrl != null) b.append("<img src=\"").append(h(pixelUrl)).append("\" width=\"1\" height=\"1\" alt=\"\">");
        return b.append("</td></tr></table></td></tr></table></body></html>").toString();
    }
}
