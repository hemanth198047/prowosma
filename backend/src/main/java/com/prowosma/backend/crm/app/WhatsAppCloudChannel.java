package com.prowosma.backend.crm.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prowosma.backend.automationx.vault.OutboundHttp;
import com.prowosma.backend.automationx.vault.VaultModels.Destination;
import com.prowosma.backend.crm.core.CrmException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;

/**
 * WhatsApp through Meta's WhatsApp Cloud API, per workspace. OFF until an administrator links an approved graph.facebook.com destination (the access token stays in the vault),
 * enters the phone-number id and an approved template, ticks that the people on the list opted in to WhatsApp, and switches it on. While off (or for a workspace that never set it up)
 * messages are only recorded, exactly as before. Only approved TEMPLATE messages are sent (the marketing text fills the template's one variable); phone numbers must carry a country code.
 */
@Component
public class WhatsAppCloudChannel implements MessageChannel {
    public static final String SETTINGS = "crm_whatsapp_settings";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final MongoTemplate mongo; @Autowired(required = false) private OutboundHttp http;
    @Value("${app.whatsapp.graph-version:v21.0}") private String version;

    public WhatsAppCloudChannel(MongoTemplate mongo) { this.mongo = mongo; }

    @Override public String id() { return "WHATSAPP"; }
    @Override public boolean live() { return false; }
    @Override public boolean live(String org) { org.bson.Document d = doc(org); return d != null && Boolean.TRUE.equals(d.getBoolean("enabled")) && d.getString("destinationId") != null; }
    @Override public boolean send(String to, String toName, String subject, String content) { return true; }

    private org.bson.Document doc(String org) { return org == null ? null : mongo.findOne(Query.query(Criteria.where("_id").is(org)), org.bson.Document.class, SETTINGS); }
    String path(String phoneNumberId) { return "/" + version + "/" + phoneNumberId + "/messages"; }

    @Override public boolean send(String org, String to, String toName, String subject, String content) {
        if (!live(org)) return true;                                   // not connected: recorded only
        org.bson.Document d = doc(org);
        String phone = normalize(to);
        if (phone == null || http == null) return false;
        ObjectNode body = JSON.createObjectNode(); body.put("messaging_product", "whatsapp"); body.put("to", phone); body.put("type", "template");
        ObjectNode t = body.putObject("template"); t.put("name", d.getString("templateName")); t.putObject("language").put("code", d.getString("languageCode"));
        ObjectNode c = t.putArray("components").addObject(); c.put("type", "body"); c.putArray("parameters").addObject().put("type", "text").put("text", param(content));
        try {
            OutboundHttp.Reply r = http.postBody(org, d.getString("destinationId"), path(d.getString("phoneNumberId")), body.toString(), "application/json", null, null);
            if (r.status() < 200 || r.status() >= 300) return false;
            JsonNode m = JSON.readTree(r.body()).path("messages");
            return m.isArray() && m.size() > 0 && !m.get(0).path("id").asText("").isBlank();
        } catch (Exception e) { return false; }
    }

    /** Digits only with a leading country code written as +; anything else is refused rather than guessed. */
    static String normalize(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (!t.startsWith("+")) return null;
        String digits = t.substring(1).replaceAll("[\\s\\-()]", "");
        return digits.matches("[1-9]\\d{7,14}") ? digits : null;
    }

    /** Template variables may not contain new lines, tabs or runs of spaces, and are limited in length. */
    static String param(String s) { String x = s == null ? "" : s.replaceAll("\\s+", " ").trim(); if (x.isEmpty()) x = "-"; return x.length() > 900 ? x.substring(0, 900) : x; }

    public List<Map<String, String>> candidates(String org) {
        List<Map<String, String>> out = new ArrayList<>();
        for (Destination d : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("host").is("graph.facebook.com")), Destination.class)) out.add(Map.of("id", d.getId(), "name", String.valueOf(d.getName())));
        return out;
    }

    public Map<String, Object> view(String org) {
        org.bson.Document d = doc(org); Map<String, Object> m = new LinkedHashMap<>();
        m.put("destinationId", d == null ? null : d.getString("destinationId")); m.put("phoneNumberId", d == null ? null : d.getString("phoneNumberId"));
        m.put("templateName", d == null ? null : d.getString("templateName")); m.put("languageCode", d == null ? "en" : d.getString("languageCode"));
        m.put("enabled", live(org)); m.put("optInConfirmedBy", d == null ? null : d.getString("optInConfirmedBy")); m.put("destinations", candidates(org));
        return m;
    }

    /** Saves the workspace's WhatsApp link. Switching on needs every field, a valid destination and the administrator's opt-in confirmation (recorded with their name and the time). */
    public void save(String org, String adminEmail, Map<String, Object> b) {
        org.bson.Document cur = doc(org); org.bson.Document n = new org.bson.Document("_id", org);
        String dest = b.containsKey("destinationId") ? str(b.get("destinationId")) : cur == null ? "" : nz(cur.getString("destinationId"));
        String pn = b.containsKey("phoneNumberId") ? str(b.get("phoneNumberId")) : cur == null ? "" : nz(cur.getString("phoneNumberId"));
        String tpl = b.containsKey("templateName") ? str(b.get("templateName")) : cur == null ? "" : nz(cur.getString("templateName"));
        String lang = b.containsKey("languageCode") ? str(b.get("languageCode")) : cur == null ? "en" : nz(cur.getString("languageCode"));
        boolean on = b.containsKey("enabled") ? Boolean.TRUE.equals(b.get("enabled")) : cur != null && Boolean.TRUE.equals(cur.getBoolean("enabled"));
        boolean confirm = Boolean.TRUE.equals(b.get("confirmOptIn"));
        if (!pn.isEmpty() && !pn.matches("\\d{5,20}")) throw CrmException.invalid("The WhatsApp phone-number id is digits only (from your Meta dashboard).");
        if (!tpl.isEmpty() && !tpl.matches("[a-z0-9_]{1,200}")) throw CrmException.invalid("The template name uses lower-case letters, digits and underscores, exactly as approved in Meta.");
        if (!lang.matches("[a-z]{2,3}(_[A-Z]{2})?")) throw CrmException.invalid("The language code looks like en or en_US.");
        if (!dest.isEmpty()) {
            Destination d = mongo.findOne(Query.query(Criteria.where("_id").is(dest).and("organizationId").is(org)), Destination.class);
            if (d == null) throw CrmException.invalid("That destination isn't registered. An administrator must approve graph.facebook.com under Automation connections first.");
            if (!"graph.facebook.com".equalsIgnoreCase(d.getHost())) throw CrmException.invalid("Only a destination on graph.facebook.com can be used for WhatsApp.");
            if (!d.isEnabled() || d.getVerifiedAt() == null) throw CrmException.invalid("The destination must be switched on and verified.");
            if (!d.getMethods().contains("POST")) throw CrmException.invalid("The destination must allow POST.");
            if (d.getSecretId() == null) throw CrmException.invalid("Store your WhatsApp access token in the vault and attach it to the destination first.");
            String pre = d.getPathPrefix() == null ? "/" : d.getPathPrefix(), pth = "/" + version + "/" + (pn.isEmpty() ? "0" : pn) + "/messages";
            if (!(pre.equals("/") || pth.equals(pre) || pth.startsWith(pre.endsWith("/") ? pre : pre + "/"))) throw CrmException.invalid("The destination's path prefix must cover /" + version + "/.");
        }
        String by = cur == null ? null : cur.getString("optInConfirmedBy");
        if (on) {
            if (dest.isEmpty() || pn.isEmpty() || tpl.isEmpty()) throw CrmException.invalid("To switch WhatsApp on, choose the destination and enter the phone-number id and the approved template name.");
            if (!confirm && by == null) throw CrmException.invalid("Confirm that the people you will message opted in to receive WhatsApp messages from you.");
        }
        if (confirm) { by = adminEmail; n.append("optInConfirmedAt", Date.from(Instant.now())); }
        n.append("destinationId", dest.isEmpty() ? null : dest).append("phoneNumberId", pn.isEmpty() ? null : pn).append("templateName", tpl.isEmpty() ? null : tpl).append("languageCode", lang).append("enabled", on).append("optInConfirmedBy", by);
        mongo.save(n, SETTINGS);
    }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private static String nz(String s) { return s == null ? "" : s; }
}
