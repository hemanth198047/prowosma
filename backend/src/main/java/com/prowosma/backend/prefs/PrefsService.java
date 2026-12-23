package com.prowosma.backend.prefs;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.ZoneId;
import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.ops.OpsStore.*;

/** Workspace regional settings and translation overrides. Managers edit; every member reads. The numbering system, financial-year start and formats are applied by the screens that use the shared formatter; tax and payroll rules are not part of this. */
@Service
public class PrefsService {
    private static final Set<String> LANGS = Set.of("en", "hi", "te", "kn", "ta", "es");
    /** Languages are stored in lower case, but OpsStore.oneOf upper-cases its input, so no language could ever be chosen. Compare in lower case. */
    private static String locale(Map<String, Object> b) {
        String v = OpsStore.str(b.get("defaultLocale")).toLowerCase(Locale.ROOT);
        if (v.isEmpty()) return "en";
        if (!LANGS.contains(v)) throw OpsException.invalid("INVALID_DEFAULTLOCALE", "defaultLocale must be one of " + new java.util.TreeSet<>(LANGS) + ".");
        return v;
    }
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_.]{1,120}");
    private final OpsStore store;
    public PrefsService(OpsStore store) { this.store = store; }

    public Map<String, Object> settings(OpsContext.Ctx c) {
        Document d = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, "px_settings"); Map<String, Object> m = new LinkedHashMap<>();
        m.put("defaultLocale", d == null ? "en" : d.getString("defaultLocale")); m.put("currency", d == null ? "INR" : d.getString("currency")); m.put("timezone", d == null ? "Asia/Kolkata" : d.getString("timezone")); m.put("numberSystem", d == null ? "INDIAN" : d.getString("numberSystem"));
        m.put("fyStartMonth", d == null ? 4 : d.getInteger("fyStartMonth")); m.put("timeFormat", d == null ? "12" : d.getString("timeFormat")); m.put("dateFormat", d == null ? "DD/MM/YYYY" : d.getString("dateFormat")); m.put("weekStart", d == null ? "MONDAY" : d.getString("weekStart")); m.put("saved", d != null); return m;
    }
    public Map<String, Object> save(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); String tz = text(b, "timezone", 60, true); try { ZoneId.of(tz); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_TIMEZONE", "Unknown time zone."); }
        String cur = text(b, "currency", 3, true).toUpperCase(Locale.ROOT); try { Currency.getInstance(cur); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_CURRENCY", "Unknown currency code."); }
        int fy = num(b.get("fyStartMonth"), "Financial year start month", 0, false, true).intValue(); if (fy < 1 || fy > 12) throw OpsException.invalid("INVALID_MONTH", "1 to 12.");
        Document d = new Document("_id", c.org()).append("organizationId", c.org()).append("defaultLocale", locale(b)).append("currency", cur).append("timezone", tz).append("numberSystem", oneOf(b, "numberSystem", Set.of("INDIAN", "INTERNATIONAL"), "INDIAN")).append("fyStartMonth", fy).append("timeFormat", oneOf(b, "timeFormat", Set.of("12", "24"), "12")).append("dateFormat", oneOf(b, "dateFormat", Set.of("DD/MM/YYYY", "MM/DD/YYYY", "YYYY-MM-DD"), "DD/MM/YYYY")).append("weekStart", oneOf(b, "weekStart", Set.of("MONDAY", "SUNDAY", "SATURDAY"), "MONDAY")).append("updatedBy", c.email()).append("updatedAt", new Date());
        store.mongo().save(d, "px_settings"); store.audit(c, "prefs", "settings", c.org(), "SAVED", null); return settings(c);
    }
    public Map<String, String> bundle(OpsContext.Ctx c, String lang) { if (!LANGS.contains(lang)) throw OpsException.invalid("UNKNOWN_LANGUAGE", "Unsupported language."); Map<String, String> m = new TreeMap<>(); for (Document d : store.mongo().find(Query.query(Criteria.where("organizationId").is(c.org()).and("lang").is(lang)), Document.class, "px_translations")) m.put(d.getString("key"), d.getString("value")); return m; }
    public Map<String, Object> setText(OpsContext.Ctx c, String lang, String key, String value) {
        c.requireManager(); if (!LANGS.contains(lang)) throw OpsException.invalid("UNKNOWN_LANGUAGE", "Unsupported language."); if (!KEY.matcher(key).matches()) throw OpsException.invalid("INVALID_KEY", "Keys use letters, digits, dots and underscores."); if (value == null || value.isBlank() || value.length() > 500) throw OpsException.invalid("INVALID_TEXT", "1 to 500 characters.");
        store.mongo().save(new Document("_id", c.org() + ":" + lang + ":" + key).append("organizationId", c.org()).append("lang", lang).append("key", key).append("value", value.trim()).append("by", c.email()).append("at", new Date()), "px_translations"); return Map.of("saved", true);
    }
    public Map<String, Object> clearText(OpsContext.Ctx c, String lang, String key) { c.requireManager(); store.mongo().remove(Query.query(Criteria.where("_id").is(c.org() + ":" + lang + ":" + key)), "px_translations"); return Map.of("removed", true); }
}
