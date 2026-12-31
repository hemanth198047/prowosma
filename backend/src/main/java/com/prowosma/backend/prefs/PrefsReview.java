package com.prowosma.backend.prefs;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * I18N-010: the native-language review workflow. A language is never "certified" because a machine or a developer produced it: a string is only REVIEWED when a
 * named native reviewer, listed for that language by a manager, approved or corrected it at the current English wording; a later change to the English text or
 * the translation makes it stale again. Glossary terms are checked before approval; long text must be checked against the screen. Certification is a recorded
 * attestation of that review (who, when, which strings), not something the system can verify, and it lapses by itself as soon as any string is no longer reviewed.
 * Missing or unreviewed strings still fall back to English on screen (the i18next fallback); this class only tracks review.
 */
@Service
public class PrefsReview {
    static final String ITEMS = "px_i18n_items", REVIEWERS = "px_i18n_reviewers", GLOSSARY = "px_i18n_glossary", CERTS = "px_i18n_certs";
    static final Set<String> LANGS = Set.of("hi", "te", "kn", "ta", "es");     // English is the source text and needs no review
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_.]{1,120}");
    private final OpsStore store;
    public PrefsReview(OpsStore store) { this.store = store; }

    private static String lang(String l) { if (!LANGS.contains(l)) throw OpsException.invalid("UNKNOWN_LANGUAGE", "Review is for hi, te, kn, ta or es. English is the source text."); return l; }
    static String hash(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))).substring(0, 16); } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static String id(OpsContext.Ctx c, String lang, String key) { return c.org() + ":" + lang + ":" + key; }
    private Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private List<Document> find(OpsContext.Ctx c, String coll, Criteria extra, Sort sort, int limit) {
        Query q = Query.query(extra == null ? org(c) : new Criteria().andOperator(org(c), extra)); if (sort != null) q.with(sort); return store.mongo().find(q.limit(limit), Document.class, coll);
    }
    private boolean isReviewer(OpsContext.Ctx c, String lang) { return store.mongo().exists(Query.query(Criteria.where("_id").is(c.org() + ":" + lang + ":" + c.email().toLowerCase(Locale.ROOT))), REVIEWERS); }

    // ───────────── reviewers ─────────────
    public List<Map<String, Object>> reviewers(OpsContext.Ctx c, String lang) {
        lang(lang); List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : find(c, REVIEWERS, Criteria.where("lang").is(lang), Sort.by("email"), 50)) out.add(Map.of("email", d.getString("email"), "qualification", String.valueOf(d.getString("qualification")), "addedBy", d.getString("addedBy")));
        return out;
    }
    public Map<String, Object> addReviewer(OpsContext.Ctx c, String lang, Map<String, Object> b) {
        c.requireManager(); lang(lang);
        String email = text(b, "email", 160, true).toLowerCase(Locale.ROOT); if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw OpsException.invalid("INVALID_EMAIL", "Give the reviewer's e-mail address.");
        String q = text(b, "qualification", 300, true); if (q.length() < 5) throw OpsException.invalid("QUALIFICATION_REQUIRED", "Say why this person can review the language (native speaker, profession, experience).");
        store.mongo().save(new Document("_id", c.org() + ":" + lang + ":" + email).append("organizationId", c.org()).append("lang", lang).append("email", email).append("qualification", q).append("addedBy", c.email()).append("at", new Date()), REVIEWERS);
        store.audit(c, "prefs", "i18n-reviewer", lang, "ADDED", email); return Map.of("added", true);
    }
    public Map<String, Object> removeReviewer(OpsContext.Ctx c, String lang, String email) {
        c.requireManager(); lang(lang); store.mongo().remove(Query.query(Criteria.where("_id").is(c.org() + ":" + lang + ":" + email.toLowerCase(Locale.ROOT))), REVIEWERS);
        store.audit(c, "prefs", "i18n-reviewer", lang, "REMOVED", email); return Map.of("removed", true);
    }

    // ───────────── glossary ─────────────
    public List<Map<String, Object>> glossary(OpsContext.Ctx c, String lang) {
        lang(lang); List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : find(c, GLOSSARY, Criteria.where("lang").is(lang), Sort.by("term"), 500)) out.add(Map.of("term", d.getString("term"), "preferred", d.getString("preferred"), "note", String.valueOf(d.getString("note") == null ? "" : d.getString("note"))));
        return out;
    }
    public Map<String, Object> saveTerm(OpsContext.Ctx c, String lang, Map<String, Object> b) {
        c.requireManager(); lang(lang);
        String term = text(b, "term", 80, true).toLowerCase(Locale.ROOT), preferred = text(b, "preferred", 120, true);
        store.mongo().save(new Document("_id", c.org() + ":" + lang + ":" + term).append("organizationId", c.org()).append("lang", lang).append("term", term).append("preferred", preferred).append("note", text(b, "note", 300, false)).append("by", c.email()).append("at", new Date()), GLOSSARY);
        return Map.of("saved", true);
    }
    public Map<String, Object> removeTerm(OpsContext.Ctx c, String lang, String term) { c.requireManager(); lang(lang); store.mongo().remove(Query.query(Criteria.where("_id").is(c.org() + ":" + lang + ":" + term.toLowerCase(Locale.ROOT))), GLOSSARY); return Map.of("removed", true); }

    /** Glossary terms that appear in the English text but whose preferred wording is missing from the translation. */
    List<String> glossaryProblems(OpsContext.Ctx c, String lang, String source, String target) {
        List<String> out = new ArrayList<>(); String s = source.toLowerCase(Locale.ROOT);
        for (Document g : find(c, GLOSSARY, Criteria.where("lang").is(lang), null, 500)) {
            String term = g.getString("term"); if (!Pattern.compile("\\b" + Pattern.quote(term) + "\\b").matcher(s).find()) continue;
            if (!target.contains(g.getString("preferred"))) out.add("\"" + term + "\" should be \"" + g.getString("preferred") + "\"");
        }
        return out;
    }
    static boolean longText(String source, String target) { return target.length() > source.length() * 3 / 2 + 10; }

    // ───────────── submitting strings for review ─────────────
    /** The screen sends the English text and the shipped (machine or human first draft) translation. Reviewed strings whose text changed go back to review. */
    public Map<String, Object> submit(OpsContext.Ctx c, String lang, Map<String, Object> b) {
        c.requireManager(); lang(lang);
        if (!(b.get("items") instanceof List<?> raw) || raw.isEmpty() || raw.size() > 300) throw OpsException.invalid("ITEMS_REQUIRED", "Send 1 to 300 strings at a time.");
        String origin = oneOf(b, "origin", Set.of("MACHINE_DRAFT", "HUMAN_DRAFT"), "MACHINE_DRAFT");
        int added = 0, reset = 0, same = 0;
        for (Object o : raw) {
            if (!(o instanceof Map<?, ?> m)) throw OpsException.invalid("INVALID_ITEM", "Each string needs a key, source and target.");
            String key = OpsStore.str(m.get("key")), source = OpsStore.str(m.get("source")).trim(), target = OpsStore.str(m.get("target")).trim();
            if (!KEY.matcher(key).matches()) throw OpsException.invalid("INVALID_KEY", "Keys use letters, digits, dots and underscores: " + key);
            if (source.isEmpty() || source.length() > 500 || target.isEmpty() || target.length() > 500) throw OpsException.invalid("INVALID_TEXT", "Source and translation are 1 to 500 characters (" + key + ").");
            Document cur = store.mongo().findOne(Query.query(Criteria.where("_id").is(id(c, lang, key))), Document.class, ITEMS);
            String sh = hash(source), th = hash(target);
            if (cur != null && sh.equals(cur.getString("sourceHash")) && th.equals(cur.getString("targetHash"))) { same++; continue; }
            Document d = new Document("_id", id(c, lang, key)).append("organizationId", c.org()).append("lang", lang).append("key", key).append("source", source).append("target", target).append("sourceHash", sh).append("targetHash", th).append("origin", origin).append("status", "IN_REVIEW").append("submittedBy", c.email()).append("at", new Date());
            if (cur != null && "REVIEWED".equals(cur.getString("status"))) { d.append("previousReviewer", cur.getString("reviewer")); reset++; } else added++;
            store.mongo().save(d, ITEMS);
        }
        return Map.of("added", added, "backToReview", reset, "unchanged", same);
    }

    public Map<String, Object> items(OpsContext.Ctx c, String lang, String status) {
        lang(lang); Criteria cr = Criteria.where("lang").is(lang); if (status != null && !status.isBlank()) cr = cr.and("status").is(status.toUpperCase(Locale.ROOT));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : find(c, ITEMS, cr, Sort.by("key"), 1000)) {
            Map<String, Object> m = new LinkedHashMap<>(); for (String k : List.of("key", "source", "target", "origin", "status", "reviewer", "note")) m.put(k, d.get(k)); m.put("longText", longText(d.getString("source"), d.getString("target")));
            m.put("glossary", glossaryProblems(c, lang, d.getString("source"), d.getString("target"))); out.add(m);
        }
        return Map.of("items", out, "canReview", isReviewer(c, lang));
    }

    // ───────────── review decisions ─────────────
    public Map<String, Object> decide(OpsContext.Ctx c, String lang, Map<String, Object> b) {
        lang(lang);
        if (!isReviewer(c, lang)) throw OpsException.forbidden("Only a native reviewer listed for this language can review its strings.");
        String key = text(b, "key", 120, true); Document d = store.mongo().findOne(Query.query(Criteria.where("_id").is(id(c, lang, key))), Document.class, ITEMS);
        if (d == null) throw OpsException.notFound("string");
        if (!"IN_REVIEW".equals(d.getString("status")) && !"REJECTED".equals(d.getString("status"))) throw OpsException.conflict("NOT_IN_REVIEW", "That string is already reviewed. A change to the English or the translation puts it back in review.");
        String decision = oneOf(b, "decision", Set.of("APPROVE", "CORRECT", "REJECT"), null), note = text(b, "note", 500, false);
        if (c.email().equalsIgnoreCase(String.valueOf(d.getString("submittedBy"))) && "HUMAN_DRAFT".equals(d.getString("origin"))) throw OpsException.conflict("OWN_DRAFT", "You can't review a translation you supplied yourself.");
        String target = d.getString("target");
        if ("REJECT".equals(decision)) {
            if (note == null || note.length() < 5) throw OpsException.invalid("NOTE_REQUIRED", "Say what is wrong.");
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(d.getString("_id"))), new org.springframework.data.mongodb.core.query.Update().set("status", "REJECTED").set("reviewer", c.email()).set("note", note).set("reviewedAt", new Date()), ITEMS);
            return Map.of("status", "REJECTED");
        }
        if ("CORRECT".equals(decision)) { target = text(b, "corrected", 500, true).trim(); if (target.equals(d.getString("target"))) throw OpsException.invalid("NO_CHANGE", "The corrected text is the same as the draft. Approve it instead."); }
        List<String> gl = glossaryProblems(c, lang, d.getString("source"), target);
        if (!gl.isEmpty() && !Boolean.TRUE.equals(b.get("overrideGlossary"))) throw new OpsException(org.springframework.http.HttpStatus.CONFLICT, "GLOSSARY_MISMATCH", "The wording doesn't follow the glossary: " + String.join("; ", gl) + ". Correct it, or approve anyway with a note.");
        if (!gl.isEmpty() && (note == null || note.length() < 5)) throw OpsException.invalid("NOTE_REQUIRED", "Say why the glossary wording isn't used.");
        if (longText(d.getString("source"), target) && !Boolean.TRUE.equals(b.get("uiChecked"))) throw OpsException.conflict("UI_CHECK_REQUIRED", "This text is much longer than the English. Confirm you checked that it fits the screen without being cut off (uiChecked).");
        var upd = new org.springframework.data.mongodb.core.query.Update().set("status", "REVIEWED").set("reviewer", c.email()).set("note", note).set("reviewedAt", new Date()).set("reviewedSourceHash", d.getString("sourceHash")).set("target", target).set("targetHash", hash(target));
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(d.getString("_id")).and("status").in("IN_REVIEW", "REJECTED").and("targetHash").is(d.getString("targetHash")).and("sourceHash").is(d.getString("sourceHash"))), upd, ITEMS);
        Document after = store.mongo().findOne(Query.query(Criteria.where("_id").is(d.getString("_id"))), Document.class, ITEMS);
        if (after == null || !"REVIEWED".equals(after.getString("status")) || !c.email().equals(after.getString("reviewer"))) throw OpsException.conflict("CHANGED", "The string changed while you were reviewing it. Open it again.");
        if ("CORRECT".equals(decision)) store.mongo().save(new Document("_id", c.org() + ":" + lang + ":" + key).append("organizationId", c.org()).append("lang", lang).append("key", key).append("value", target).append("by", c.email()).append("at", new Date()), "px_translations");
        store.audit(c, "prefs", "i18n-review", lang + ":" + key, decision, note);
        return Map.of("status", "REVIEWED");
    }

    // ───────────── status and certification ─────────────
    public Map<String, Object> status(OpsContext.Ctx c) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String l : new TreeSet<>(LANGS)) out.put(l, languageStatus(c, l, null));
        return out;
    }

    private Map<String, Object> languageStatus(OpsContext.Ctx c, String lang, Collection<String> requiredKeys) {
        Map<String, Integer> n = new TreeMap<>(); Set<String> reviewed = new HashSet<>();
        for (Document d : find(c, ITEMS, Criteria.where("lang").is(lang), null, 5000)) { n.merge(d.getString("status"), 1, Integer::sum); if ("REVIEWED".equals(d.getString("status")) && d.getString("sourceHash").equals(d.getString("reviewedSourceHash"))) reviewed.add(d.getString("key")); }
        Document cert = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + lang)), Document.class, CERTS);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("counts", n); m.put("reviewers", reviewers(c, lang).size());
        String state = "NOT_CERTIFIED";
        if (cert != null) {
            @SuppressWarnings("unchecked") List<String> keys = (List<String>) cert.get("keys"); state = reviewed.containsAll(keys) && !n.containsKey("IN_REVIEW") && !n.containsKey("REJECTED") ? "CERTIFIED" : "LAPSED";
            m.put("certifiedBy", cert.getString("name")); m.put("qualification", cert.getString("qualification")); m.put("certifiedAt", cert.get("at")); m.put("certifiedStrings", keys.size());
        }
        m.put("state", state); m.put("note", "CERTIFIED means a named native reviewer attested to the reviewed strings; the system cannot check the language itself. Strings not reviewed fall back to English or show the first draft.");
        return m;
    }

    /** Records the reviewer's attestation. Every string the screen lists must be reviewed at the current wording. */
    public Map<String, Object> certify(OpsContext.Ctx c, String lang, Map<String, Object> b) {
        lang(lang);
        if (!isReviewer(c, lang)) throw OpsException.forbidden("Only a native reviewer listed for this language can certify it.");
        if (!Boolean.TRUE.equals(b.get("confirmNativeReview"))) throw OpsException.invalid("CONFIRM_REQUIRED", "Confirm that you reviewed every listed string as a native speaker.");
        String name = text(b, "name", 120, true);
        if (!(b.get("keys") instanceof List<?> ks) || ks.isEmpty() || ks.size() > 5000) throw OpsException.invalid("KEYS_REQUIRED", "Send the list of strings the language pack contains.");
        List<String> keys = new ArrayList<>(); for (Object k : ks) keys.add(OpsStore.str(k));
        Map<String, Document> have = new HashMap<>(); for (Document d : find(c, ITEMS, Criteria.where("lang").is(lang), null, 5000)) have.put(d.getString("key"), d);
        List<String> missing = new ArrayList<>();
        for (String k : keys) { Document d = have.get(k); if (d == null || !"REVIEWED".equals(d.getString("status")) || !d.getString("sourceHash").equals(d.getString("reviewedSourceHash"))) missing.add(k); }
        if (!missing.isEmpty()) throw new OpsException(org.springframework.http.HttpStatus.CONFLICT, "NOT_FULLY_REVIEWED", missing.size() + " string(s) are not reviewed at the current wording, for example " + String.join(", ", missing.subList(0, Math.min(5, missing.size()))) + ".");
        String q = null; Document rv = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + lang + ":" + c.email().toLowerCase(Locale.ROOT))), Document.class, REVIEWERS); if (rv != null) q = rv.getString("qualification");
        store.mongo().save(new Document("_id", c.org() + ":" + lang).append("organizationId", c.org()).append("lang", lang).append("name", name).append("by", c.email()).append("qualification", q).append("keys", keys).append("at", new Date()), CERTS);
        store.audit(c, "prefs", "i18n-cert", lang, "CERTIFIED", name + ", " + keys.size() + " strings");
        return languageStatus(c, lang, keys);
    }
}
