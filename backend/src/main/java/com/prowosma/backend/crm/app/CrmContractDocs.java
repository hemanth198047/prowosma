package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Contract wording from templates and clauses, versions and redlines, comments, approvals, signers (in order or together), evidence and tamper checks.
 * The signature it records is BASIC_ELECTRONIC (typed name, consent, time, address, fingerprint of the exact text). It is not certificate-backed or
 * provider-backed, and nothing here claims legal certification. Nothing is e-mailed: signing links are shown once to the sender to pass on.
 */
@Service
public class CrmContractDocs {
    public static final String ASSURANCE = "BASIC_ELECTRONIC";
    private static final Pattern VAR = Pattern.compile("\\{\\{\\s*([A-Za-z][A-Za-z0-9_.]{0,39})\\s*}}");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final int MAX_BODY = 200_000;
    private final CrmStore store;
    private final CrmAudit audit;
    private final CrmFeature feature;

    public CrmContractDocs(CrmStore store, CrmAudit audit, CrmFeature feature) { this.store = store; this.audit = audit; this.feature = feature; }

    private static String s(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static String sha(String x) { return SignatureRules.sha256(x); }
    private static String id8() { return UUID.randomUUID().toString().substring(0, 8); }

    // ── clause library ───────────────────────────────────────────────────────
    public List<CrmClause> clauses(CrmContext.Ctx ctx) { ctx.require(CrmObject.CONTRACT, CrmAction.READ); return store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org())).with(Sort.by("category", "title")).limit(1000), CrmClause.class); }

    public CrmClause saveClause(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        ctx.require(CrmObject.CONTRACT, CrmAction.UPDATE);
        CrmClause c;
        if (id == null) { c = new CrmClause(); c.setOrganizationId(ctx.org()); }
        else { c = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmClause.class); if (c == null) throw CrmException.notFound("clause"); }
        String title = s(b.get("title")), body = s(b.get("body")), risk = s(b.get("risk")).isEmpty() ? c.getRisk() : s(b.get("risk")).toUpperCase(Locale.ROOT);
        if (title.isEmpty() || title.length() > 120) throw CrmException.invalid("Give the clause a title of up to 120 characters.");
        if (body.isEmpty() || body.length() > 20_000) throw CrmException.invalid("The clause text is required (up to 20,000 characters).");
        if (!Set.of("LOW", "MEDIUM", "HIGH").contains(risk)) throw CrmException.invalid("Risk is LOW, MEDIUM or HIGH.");
        if (id != null && !body.equals(c.getBody())) c.setVersion(c.getVersion() + 1);
        c.setTitle(title); c.setBody(body); c.setRisk(risk); c.setCategory(s(b.get("category")).isEmpty() ? null : s(b.get("category")));
        if (b.get("active") instanceof Boolean a) c.setActive(a);
        c.setUpdatedBy(ctx.email()); c.setUpdatedAt(Instant.now());
        try { return store.mongo().save(c); } catch (org.springframework.dao.DuplicateKeyException e) { throw CrmException.conflict("DUPLICATE", "A clause with that title already exists."); }
    }

    // ── templates ────────────────────────────────────────────────────────────
    public List<CrmContractTemplate> templates(CrmContext.Ctx ctx) { ctx.require(CrmObject.CONTRACT, CrmAction.READ); return store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org())).with(Sort.by("name")).limit(500), CrmContractTemplate.class); }

    public CrmContractTemplate saveTemplate(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        ctx.require(CrmObject.CONTRACT, CrmAction.UPDATE);
        CrmContractTemplate t;
        if (id == null) { t = new CrmContractTemplate(); t.setOrganizationId(ctx.org()); }
        else { t = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmContractTemplate.class); if (t == null) throw CrmException.notFound("template"); }
        String name = s(b.get("name")), body = s(b.get("body"));
        if (name.isEmpty() || name.length() > 120) throw CrmException.invalid("Give the template a name of up to 120 characters.");
        if (body.length() > MAX_BODY) throw CrmException.invalid("That template is too long.");
        List<String> ids = new ArrayList<>();
        if (b.get("clauseIds") instanceof List<?> l) for (Object o : l) { String cid = s(o); if (cid.isEmpty()) continue; if (!store.mongo().exists(Query.query(Criteria.where("_id").is(cid).and("organizationId").is(ctx.org())), CrmClause.class)) throw CrmException.invalid("One of the chosen clauses doesn't exist."); ids.add(cid); }
        if (body.isEmpty() && ids.isEmpty()) throw CrmException.invalid("A template needs some text or at least one clause.");
        t.setName(name); t.setBody(body); t.setClauseIds(ids); if (b.get("active") instanceof Boolean a) t.setActive(a);
        t.setUpdatedBy(ctx.email()); t.setUpdatedAt(Instant.now());
        try { return store.mongo().save(t); } catch (org.springframework.dao.DuplicateKeyException e) { throw CrmException.conflict("DUPLICATE", "A template with that name already exists."); }
    }

    // ── documents ────────────────────────────────────────────────────────────
    private CrmContractDoc load(CrmContext.Ctx ctx, String id, CrmAction action) {
        ctx.require(CrmObject.CONTRACT, action);
        CrmContractDoc d = id == null ? null : store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmContractDoc.class);
        if (d == null || !ctx.reaches(CrmObject.CONTRACT, action, d.getOwnerEmail())) throw CrmException.notFound("contract document");
        return d;
    }

    private CrmContractDoc save(CrmContractDoc d) {
        d.setUpdatedAt(Instant.now());
        try { return store.mongo().save(d); }
        catch (org.springframework.dao.OptimisticLockingFailureException e) { throw CrmException.conflict("STALE_VERSION", "Someone else changed this contract. Reload it and try again."); }
    }

    private static CrmContractDoc.Ver current(CrmContractDoc d) { return d.getVersions().get(d.getVersions().size() - 1); }

    private static CrmContractDoc.Ver newVersion(CrmContractDoc d, String body, String by, String note) {
        CrmContractDoc.Ver v = new CrmContractDoc.Ver(); v.setN(d.getVersions().size() + 1); v.setBody(body); v.setHash(sha(body)); v.setBy(by); v.setAt(Instant.now()); v.setNote(note);
        d.getVersions().add(v); return v;
    }

    /** Fills {{variables}} in the template and appends its clauses. Every variable in the text must be given, so a contract never goes out with a hole in it. */
    String render(CrmContext.Ctx ctx, CrmContractTemplate t, Map<String, String> vars) {
        StringBuilder text = new StringBuilder(t.getBody() == null ? "" : t.getBody());
        for (String cid : t.getClauseIds()) {
            CrmClause c = store.mongo().findOne(Query.query(Criteria.where("_id").is(cid).and("organizationId").is(ctx.org())), CrmClause.class);
            if (c == null || !c.isActive()) throw CrmException.conflict("CLAUSE_UNAVAILABLE", "A clause in this template was removed or switched off. Edit the template first.");
            text.append(text.length() > 0 ? "\n\n" : "").append(c.getTitle()).append("\n").append(c.getBody());
        }
        Matcher m = VAR.matcher(text); StringBuilder out = new StringBuilder(); Set<String> missing = new TreeSet<>();
        while (m.find()) { String v = vars.get(m.group(1)); if (v == null || v.isBlank()) missing.add(m.group(1)); m.appendReplacement(out, Matcher.quoteReplacement(v == null ? "" : v)); }
        m.appendTail(out);
        if (!missing.isEmpty()) throw CrmException.invalid("Fill in: " + String.join(", ", missing) + ".").with("missing", missing);
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    public CrmContractDoc create(CrmContext.Ctx ctx, Map<String, Object> b) {
        ctx.require(CrmObject.CONTRACT, CrmAction.CREATE);
        String title = s(b.get("title"));
        if (title.isEmpty() || title.length() > 160) throw CrmException.invalid("Give the contract a title of up to 160 characters.");
        String body = s(b.get("body"));
        if (!s(b.get("templateId")).isEmpty()) {
            CrmContractTemplate t = store.mongo().findOne(Query.query(Criteria.where("_id").is(s(b.get("templateId"))).and("organizationId").is(ctx.org()).and("active").is(true)), CrmContractTemplate.class);
            if (t == null) throw CrmException.notFound("template");
            Map<String, String> vars = new HashMap<>(); if (b.get("variables") instanceof Map<?, ?> vm) vm.forEach((k, v) -> vars.put(s(k), s(v)));
            body = render(ctx, t, vars);
        }
        if (body.isEmpty()) throw CrmException.invalid("Choose a template or write the contract text.");
        if (body.length() > MAX_BODY) throw CrmException.invalid("That contract is too long.");
        CrmContractDoc d = new CrmContractDoc();
        d.setOrganizationId(ctx.org()); d.setOwnerEmail(ctx.email()); d.setTitle(title); d.setCreatedAt(Instant.now());
        if (!s(b.get("companyId")).isEmpty()) { store.loadForLink(CrmCompany.class, ctx, CrmObject.COMPANY, s(b.get("companyId")), "company"); d.setCompanyId(s(b.get("companyId"))); }
        if (!s(b.get("contractId")).isEmpty()) { store.loadForLink(CrmContract.class, ctx, CrmObject.CONTRACT, s(b.get("contractId")), "contract"); d.setContractId(s(b.get("contractId"))); }
        if (!s(b.get("value")).isEmpty()) { try { d.setValue(new BigDecimal(s(b.get("value")))); } catch (NumberFormatException e) { throw CrmException.invalid("The value must be a number."); } if (d.getValue().signum() < 0) throw CrmException.invalid("The value can't be negative."); d.setCurrency(s(b.get("currency")).isEmpty() ? "INR" : s(b.get("currency")).toUpperCase(Locale.ROOT)); }
        d.setNumber(String.format("CD-%05d", store.nextNumber(ctx.org(), "contractdoc")));
        newVersion(d, body, ctx.email(), "First draft");
        CrmContractDoc saved = save(d);
        audit.record(ctx, "CREATE", "CONTRACT_DOC", saved.getId(), Map.of("number", Arrays.asList(null, saved.getNumber())), null);
        return saved;
    }

    public CrmContractDoc get(CrmContext.Ctx ctx, String id) { return load(ctx, id, CrmAction.READ); }

    public List<Map<String, Object>> list(CrmContext.Ctx ctx, String status) {
        ctx.require(CrmObject.CONTRACT, CrmAction.READ);
        Criteria c = Criteria.where("organizationId").is(ctx.org());
        if (!s(status).isEmpty()) c = c.and("status").is(status);
        if (ctx.scope(CrmObject.CONTRACT, CrmAction.READ) == CrmScope.OWN) c = c.and("ownerEmail").is(ctx.email());
        List<Map<String, Object>> out = new ArrayList<>();
        for (CrmContractDoc d : store.mongo().find(Query.query(c).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(500), CrmContractDoc.class)) {
            Map<String, Object> m = new LinkedHashMap<>(); m.put("id", d.getId()); m.put("number", d.getNumber()); m.put("title", d.getTitle()); m.put("status", d.getStatus()); m.put("value", d.getValue()); m.put("currency", d.getCurrency()); m.put("versions", d.getVersions().size()); m.put("signers", d.getSigners().size()); m.put("signed", d.getSigners().stream().filter(x -> "SIGNED".equals(x.getStatus())).count()); m.put("createdAt", d.getCreatedAt()); out.add(m);
        }
        return out;
    }

    /** A new version with new wording. Only while the contract is still being drafted or reviewed; once it is out for signature the wording is frozen. */
    public CrmContractDoc revise(CrmContext.Ctx ctx, String id, String body, String note) {
        CrmContractDoc d = load(ctx, id, CrmAction.UPDATE);
        if (!Set.of("DRAFT", "IN_REVIEW").contains(d.getStatus())) throw CrmException.conflict("LOCKED", "The wording can't change in status " + d.getStatus() + ". Void it and start a new one if it must change.");
        String b = body == null ? "" : body.strip();
        if (b.isEmpty() || b.length() > MAX_BODY) throw CrmException.invalid("The contract text is required (up to 200,000 characters).");
        if (sha(b).equals(current(d).getHash())) throw CrmException.invalid("Nothing changed from the current version.");
        newVersion(d, b, ctx.email(), s(note).length() > 200 ? s(note).substring(0, 200) : s(note));
        // earlier approvals were for earlier wording
        if (!d.getApprovals().isEmpty()) { d.getApprovals().clear(); d.setStatus("DRAFT"); }
        audit.record(ctx, "REVISE", "CONTRACT_DOC", id, Map.of("version", Arrays.asList(d.getVersions().size() - 1, d.getVersions().size())), null);
        return save(d);
    }

    /** Line-by-line comparison of two versions. */
    public List<Map<String, Object>> redline(CrmContext.Ctx ctx, String id, int from, int to) {
        CrmContractDoc d = load(ctx, id, CrmAction.READ);
        if (from < 1 || to < 1 || from > d.getVersions().size() || to > d.getVersions().size()) throw CrmException.invalid("Choose two versions that exist.");
        String[] a = d.getVersions().get(from - 1).getBody().split("\n", -1), b = d.getVersions().get(to - 1).getBody().split("\n", -1);
        if ((long) a.length * b.length > 4_000_000L) throw CrmException.invalid("These versions are too long to compare line by line.");
        int[][] t = new int[a.length + 1][b.length + 1];
        for (int i = a.length - 1; i >= 0; i--) for (int j = b.length - 1; j >= 0; j--) t[i][j] = a[i].equals(b[j]) ? t[i + 1][j + 1] + 1 : Math.max(t[i + 1][j], t[i][j + 1]);
        List<Map<String, Object>> out = new ArrayList<>(); int i = 0, j = 0;
        while (i < a.length || j < b.length) {
            if (i < a.length && j < b.length && a[i].equals(b[j])) { out.add(Map.of("op", "same", "text", a[i])); i++; j++; }
            else if (j < b.length && (i == a.length || t[i][j + 1] >= t[i + 1][j])) { out.add(Map.of("op", "add", "text", b[j])); j++; }
            else { out.add(Map.of("op", "del", "text", a[i])); i++; }
        }
        return out;
    }

    // ── negotiation comments ─────────────────────────────────────────────────
    public CrmContractDoc remark(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        CrmContractDoc d = load(ctx, id, CrmAction.UPDATE);
        String text = s(b.get("text")), quote = s(b.get("quote"));
        if (text.isEmpty() || text.length() > 2000) throw CrmException.invalid("Write a comment of up to 2,000 characters.");
        CrmContractDoc.Remark r = new CrmContractDoc.Remark(); r.setId(id8()); r.setVersionN(current(d).getN()); r.setBy(ctx.email()); r.setAt(Instant.now()); r.setText(text); r.setQuote(quote.length() > 300 ? quote.substring(0, 300) : quote);
        d.getRemarks().add(r);
        return save(d);
    }

    public CrmContractDoc resolveRemark(CrmContext.Ctx ctx, String id, String remarkId, boolean resolved) {
        CrmContractDoc d = load(ctx, id, CrmAction.UPDATE);
        CrmContractDoc.Remark r = d.getRemarks().stream().filter(x -> x.getId().equals(remarkId)).findFirst().orElseThrow(() -> CrmException.notFound("comment"));
        r.setResolved(resolved);
        return save(d);
    }

    // ── approvals ────────────────────────────────────────────────────────────
    public CrmContractDoc requestApproval(CrmContext.Ctx ctx, String id, List<String> approvers) {
        CrmContractDoc d = load(ctx, id, CrmAction.UPDATE);
        if (!"DRAFT".equals(d.getStatus())) throw CrmException.conflict("BAD_STATE", "Approval can be requested for a draft.");
        if (approvers == null || approvers.isEmpty() || approvers.size() > 10) throw CrmException.invalid("Choose 1 to 10 approvers.");
        d.getApprovals().clear();
        for (String a : approvers) { String e = s(a).toLowerCase(Locale.ROOT); if (!EMAIL.matcher(e).matches()) throw CrmException.invalid("'" + e + "' isn't an email address."); if (d.getApprovals().stream().anyMatch(x -> x.getApprover().equals(e))) continue; CrmContractDoc.Approval ap = new CrmContractDoc.Approval(); ap.setApprover(e); d.getApprovals().add(ap); }
        d.setStatus("IN_REVIEW");
        audit.record(ctx, "REQUEST_APPROVAL", "CONTRACT_DOC", id, Map.of("approvers", Arrays.asList(null, d.getApprovals().size())), null);
        return save(d);
    }

    /** An approver decides on the current wording. Rejecting sends it back to draft. */
    public CrmContractDoc decide(CrmContext.Ctx ctx, String id, boolean approve, String comment) {
        ctx.require(CrmObject.CONTRACT, CrmAction.READ);
        CrmContractDoc d = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmContractDoc.class);
        if (d == null) throw CrmException.notFound("contract document");
        if (!"IN_REVIEW".equals(d.getStatus())) throw CrmException.conflict("BAD_STATE", "This contract isn't waiting for approval.");
        CrmContractDoc.Approval ap = d.getApprovals().stream().filter(x -> x.getApprover().equalsIgnoreCase(ctx.email()) && "PENDING".equals(x.getStatus())).findFirst().orElseThrow(() -> CrmException.forbidden("You aren't a pending approver on this contract."));
        if (!approve && s(comment).isEmpty()) throw CrmException.invalid("Say what needs to change.");
        ap.setStatus(approve ? "APPROVED" : "REJECTED"); ap.setComment(s(comment).isEmpty() ? null : s(comment)); ap.setAt(Instant.now());
        if (!approve) d.setStatus("DRAFT");
        else if (d.getApprovals().stream().allMatch(x -> "APPROVED".equals(x.getStatus()))) d.setStatus("APPROVED");
        audit.record(ctx, approve ? "APPROVE" : "REJECT", "CONTRACT_DOC", id, Map.of(), comment);
        return save(d);
    }

    // ── risk review ──────────────────────────────────────────────────────────
    private static final List<String[]> FLAGS = List.of(
            new String[]{"unlimited liability", "HIGH", "Mentions unlimited liability."}, new String[]{"indemnif", "MEDIUM", "Contains an indemnity."},
            new String[]{"automatically renew", "MEDIUM", "Renews automatically."}, new String[]{"auto-renew", "MEDIUM", "Renews automatically."},
            new String[]{"exclusive", "MEDIUM", "Contains exclusivity."}, new String[]{"non-compete", "MEDIUM", "Contains a non-compete."},
            new String[]{"sole discretion", "MEDIUM", "Gives one side sole discretion."}, new String[]{"irrevocabl", "MEDIUM", "Contains an irrevocable commitment."},
            new String[]{"liquidated damages", "MEDIUM", "Sets liquidated damages."}, new String[]{"governing law", "INFO", "States governing law."});

    /** Fixed word and clause checks to point a reviewer at the risky parts. This is not legal advice and does not read meaning. */
    public Map<String, Object> risk(CrmContext.Ctx ctx, String id) {
        CrmContractDoc d = load(ctx, id, CrmAction.READ);
        String text = current(d).getBody().toLowerCase(Locale.ROOT);
        List<Map<String, String>> flags = new ArrayList<>();
        for (String[] f : FLAGS) if (text.contains(f[0])) flags.add(Map.of("level", f[1], "note", f[2]));
        if (!text.contains("terminat")) flags.add(Map.of("level", "MEDIUM", "note", "No mention of termination."));
        if (!text.contains("governing law") && !text.contains("jurisdiction")) flags.add(Map.of("level", "MEDIUM", "note", "No governing law or jurisdiction found."));
        if (!VAR.matcher(text).results().findAny().isEmpty()) flags.add(Map.of("level", "HIGH", "note", "Contains {{placeholders}} that were never filled in."));
        long clausesHigh = 0;
        for (CrmClause c : store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org()).and("risk").is("HIGH")), CrmClause.class)) if (current(d).getBody().contains(c.getBody())) { clausesHigh++; flags.add(Map.of("level", "HIGH", "note", "Uses the high-risk clause '" + c.getTitle() + "'.")); }
        long open = d.getRemarks().stream().filter(r -> !r.isResolved()).count();
        if (open > 0) flags.add(Map.of("level", "MEDIUM", "note", open + " comment(s) are still unresolved."));
        String level = flags.stream().anyMatch(f -> "HIGH".equals(f.get("level"))) ? "HIGH" : flags.stream().anyMatch(f -> "MEDIUM".equals(f.get("level"))) ? "MEDIUM" : "LOW";
        return Map.of("level", level, "flags", flags, "basis", "Fixed word and clause checks. Not legal advice.");
    }

    // ── signing ──────────────────────────────────────────────────────────────
    /** Sets who must sign and sends the contract out. Signing links are returned once, for the sender to pass on. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> sendForSignature(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        CrmContractDoc d = load(ctx, id, CrmAction.UPDATE);
        boolean needsApproval = !d.getApprovals().isEmpty();
        if (!(needsApproval ? "APPROVED" : "DRAFT").equals(d.getStatus()) && !("APPROVED".equals(d.getStatus()))) throw CrmException.conflict("BAD_STATE", needsApproval ? "Get the approvals first." : "Only a draft or approved contract can be sent for signature.");
        String mode = s(b.get("mode")).isEmpty() ? "SEQUENTIAL" : s(b.get("mode")).toUpperCase(Locale.ROOT);
        if (!Set.of("SEQUENTIAL", "PARALLEL").contains(mode)) throw CrmException.invalid("Signing is SEQUENTIAL or PARALLEL.");
        int days = 14; if (!s(b.get("days")).isEmpty()) { try { days = Integer.parseInt(s(b.get("days"))); } catch (NumberFormatException e) { throw CrmException.invalid("Days must be a whole number."); } }
        if (days < 1 || days > 90) throw CrmException.invalid("Signing links can last 1 to 90 days.");
        if (!(b.get("signers") instanceof List<?> sl) || sl.isEmpty() || sl.size() > 10) throw CrmException.invalid("Add 1 to 10 signers.");
        if (!VAR.matcher(current(d).getBody()).results().findAny().isEmpty()) throw CrmException.conflict("PLACEHOLDERS", "The text still has {{placeholders}}. Fill them in with a new version first.");
        d.getSigners().clear(); d.setSigningMode(mode);
        Map<String, Object> links = new LinkedHashMap<>(); int order = 1; Set<String> seen = new HashSet<>();
        for (Object o : sl) {
            if (!(o instanceof Map<?, ?> m)) continue;
            CrmContractDoc.Signer sg = new CrmContractDoc.Signer(); sg.setId(id8()); sg.setName(s(m.get("name"))); sg.setEmail(s(m.get("email")).toLowerCase(Locale.ROOT)); sg.setOrder("SEQUENTIAL".equals(mode) ? order++ : 1); sg.setRequireInitials(Boolean.TRUE.equals(m.get("requireInitials")));
            if (!SignatureRules.validName(sg.getName())) throw CrmException.invalid("Each signer needs a full name.");
            if (!EMAIL.matcher(sg.getEmail()).matches() || !seen.add(sg.getEmail())) throw CrmException.invalid("Each signer needs a different, valid email address.");
            String token = SignatureRules.newToken(); sg.setTokenHash(sha(token)); d.getSigners().add(sg);
            links.put(sg.getEmail(), "/contract-sign/" + token);
        }
        d.setStatus("OUT_FOR_SIGNATURE"); d.setSentAt(Instant.now()); d.setSentHash(current(d).getHash()); d.setExpiresAt(Instant.now().plus(Duration.ofDays(days)));
        save(d);
        audit.record(ctx, "SEND_FOR_SIGNATURE", "CONTRACT_DOC", id, Map.of("signers", Arrays.asList(null, d.getSigners().size()), "mode", Arrays.asList(null, mode)), null);
        return Map.of("links", links, "expiresAt", d.getExpiresAt(), "assurance", ASSURANCE, "note", "Copy the links now. They won't be shown again. Nothing has been e-mailed.");
    }

    /** Notes that a reminder was sent by hand and gives a fresh link for that signer. Nothing is e-mailed from here. */
    public Map<String, Object> remind(CrmContext.Ctx ctx, String id, String signerId) {
        CrmContractDoc d = load(ctx, id, CrmAction.UPDATE);
        if (!"OUT_FOR_SIGNATURE".equals(d.getStatus())) throw CrmException.conflict("BAD_STATE", "This contract isn't out for signature.");
        CrmContractDoc.Signer sg = d.getSigners().stream().filter(x -> x.getId().equals(signerId) && "PENDING".equals(x.getStatus())).findFirst().orElseThrow(() -> CrmException.notFound("pending signer"));
        String token = SignatureRules.newToken(); sg.setTokenHash(sha(token));
        d.setRemindersLogged(d.getRemindersLogged() + 1); d.setLastReminderAt(Instant.now());
        save(d); audit.record(ctx, "REMIND", "CONTRACT_DOC", id, Map.of("signer", Arrays.asList(null, sg.getEmail())), null);
        return Map.of("link", "/contract-sign/" + token, "note", "The earlier link for this person no longer works. Nothing has been e-mailed.");
    }

    public CrmContractDoc voidDoc(CrmContext.Ctx ctx, String id, String reason) {
        CrmContractDoc d = load(ctx, id, CrmAction.UPDATE);
        if (Set.of("SIGNED", "VOIDED").contains(d.getStatus())) throw CrmException.conflict("BAD_STATE", "A signed or voided contract can't be voided.");
        if (s(reason).isEmpty()) throw CrmException.invalid("Say why it is being voided.");
        d.setStatus("VOIDED"); d.setVoidReason(s(reason));
        d.getSigners().forEach(x -> x.setTokenHash(null));
        audit.record(ctx, "VOID", "CONTRACT_DOC", id, Map.of(), reason);
        return save(d);
    }

    /** Daily: contracts out for signature past their date become EXPIRED and their links stop working. */
    @Scheduled(cron = "0 20 2 * * *")
    public void expireOverdue() {
        try {
            for (CrmContractDoc d : store.mongo().find(Query.query(Criteria.where("status").is("OUT_FOR_SIGNATURE").and("expiresAt").lt(Instant.now())).limit(500), CrmContractDoc.class)) {
                d.setStatus("EXPIRED"); d.getSigners().forEach(x -> x.setTokenHash(null));
                try { save(d); } catch (RuntimeException ignored) { }
            }
        } catch (RuntimeException ignored) { }
    }

    // ── public signing (no sign-in) ──────────────────────────────────────────
    private CrmContractDoc byToken(String token) {
        if (!SignatureRules.looksLikeToken(token)) throw new CrmException(HttpStatus.NOT_FOUND, "LINK_INVALID", "This link isn't valid.");
        CrmContractDoc d = store.mongo().findOne(Query.query(Criteria.where("signers.tokenHash").is(sha(token))), CrmContractDoc.class);
        if (d == null) throw new CrmException(HttpStatus.NOT_FOUND, "LINK_INVALID", "This link isn't valid.");
        feature.require(d.getOrganizationId());
        return d;
    }

    private CrmContractDoc.Signer me(CrmContractDoc d, String token) { return d.getSigners().stream().filter(x -> sha(token).equals(x.getTokenHash())).findFirst().orElseThrow(() -> new CrmException(HttpStatus.NOT_FOUND, "LINK_INVALID", "This link isn't valid.")); }

    private void checkOpen(CrmContractDoc d, CrmContractDoc.Signer sg) {
        if (!"OUT_FOR_SIGNATURE".equals(d.getStatus())) throw new CrmException(HttpStatus.GONE, "NOT_OPEN", "This contract is no longer open for signature (" + d.getStatus().toLowerCase(Locale.ROOT).replace('_', ' ') + ").");
        if (d.getExpiresAt() != null && d.getExpiresAt().isBefore(Instant.now())) throw new CrmException(HttpStatus.GONE, "LINK_EXPIRED", "This link has expired. Ask the sender for a new one.");
        if (!"PENDING".equals(sg.getStatus())) throw new CrmException(HttpStatus.GONE, "ALREADY_DECIDED", "You have already responded. Thank you.");
        if (!sha(current(d).getBody()).equals(d.getSentHash())) throw new CrmException(HttpStatus.CONFLICT, "TAMPERED", "The text no longer matches what was sent. Signing is blocked. Tell the sender.");
    }

    private boolean myTurn(CrmContractDoc d, CrmContractDoc.Signer sg) {
        if (!"SEQUENTIAL".equals(d.getSigningMode())) return true;
        return d.getSigners().stream().noneMatch(x -> x.getOrder() < sg.getOrder() && !"SIGNED".equals(x.getStatus()));
    }

    public Map<String, Object> signView(String token) {
        CrmContractDoc d = byToken(token); CrmContractDoc.Signer sg = me(d, token); checkOpen(d, sg);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", d.getTitle()); m.put("number", d.getNumber()); m.put("body", current(d).getBody()); m.put("documentHash", d.getSentHash()); m.put("signerName", sg.getName());
        m.put("yourTurn", myTurn(d, sg)); m.put("requireInitials", sg.isRequireInitials()); m.put("expiresAt", d.getExpiresAt()); m.put("assurance", ASSURANCE);
        m.put("assuranceNote", "Signing here records your typed name, your agreement, the time, your network address and a fingerprint of this exact text. It is a basic electronic signature, not a certificate-backed or provider-backed one.");
        m.put("signed", d.getSigners().stream().filter(x -> "SIGNED".equals(x.getStatus())).count()); m.put("of", d.getSigners().size());
        return m;
    }

    public Map<String, Object> sign(String token, String typedName, String initials, boolean agree, String ip, String ua) {
        CrmContractDoc d = byToken(token); CrmContractDoc.Signer sg = me(d, token); checkOpen(d, sg);
        if (!myTurn(d, sg)) throw new CrmException(HttpStatus.CONFLICT, "NOT_YET", "Others need to sign before you. Try again later.");
        if (!SignatureRules.validName(typedName)) throw CrmException.invalid("Type your full name to sign.");
        if (!agree) throw CrmException.invalid("Tick the box to confirm you agree to sign.");
        if (sg.isRequireInitials() && s(initials).length() < 1) throw CrmException.invalid("Add your initials.");
        // only the first of two simultaneous attempts wins
        var r = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(d.getId()).and("signers").elemMatch(Criteria.where("id").is(sg.getId()).and("status").is("PENDING"))),
                new Update().set("signers.$.status", "SIGNED").set("signers.$.typedName", typedName.trim()).set("signers.$.initials", s(initials).isEmpty() ? null : SignatureRules.tidy(initials, 8)).set("signers.$.at", Instant.now()).set("signers.$.ip", SignatureRules.tidy(ip, 64)).set("signers.$.userAgent", SignatureRules.tidy(ua, 200)), CrmContractDoc.class);
        if (r.getModifiedCount() == 0) throw new CrmException(HttpStatus.GONE, "ALREADY_DECIDED", "You have already responded.");
        CrmContractDoc fresh = store.mongo().findById(d.getId(), CrmContractDoc.class);
        boolean all = fresh.getSigners().stream().allMatch(x -> "SIGNED".equals(x.getStatus()));
        if (all) {
            fresh.setStatus("SIGNED"); fresh.setSignedAt(Instant.now()); fresh.setFinalHash(finalHash(fresh));
            fresh.getSigners().forEach(x -> x.setTokenHash(null));
            try { save(fresh); } catch (RuntimeException e) { /* a concurrent write; the next read recomputes the state */ }
        }
        audit.record(new CrmContext.Ctx(d.getOrganizationId(), "signer:" + sg.getEmail(), CrmRole.CRM_ADMIN), "SIGN", "CONTRACT_DOC", d.getId(), Map.of("signer", Arrays.asList(null, typedName.trim())), null);
        return Map.of("signed", true, "complete", all);
    }

    public Map<String, Object> declineSign(String token, String reason, String ip, String ua) {
        CrmContractDoc d = byToken(token); CrmContractDoc.Signer sg = me(d, token); checkOpen(d, sg);
        if (s(reason).isEmpty()) throw CrmException.invalid("Tell us why you're declining.");
        d.getSigners().stream().filter(x -> x.getId().equals(sg.getId())).forEach(x -> { x.setStatus("DECLINED"); x.setDeclineReason(SignatureRules.tidy(reason, 500)); x.setAt(Instant.now()); x.setIp(SignatureRules.tidy(ip, 64)); x.setUserAgent(SignatureRules.tidy(ua, 200)); });
        d.setStatus("DECLINED"); d.getSigners().forEach(x -> x.setTokenHash(null));
        save(d);
        audit.record(new CrmContext.Ctx(d.getOrganizationId(), "signer:" + sg.getEmail(), CrmRole.CRM_ADMIN), "DECLINE_SIGN", "CONTRACT_DOC", d.getId(), Map.of(), reason);
        return Map.of("declined", true);
    }

    static String finalHash(CrmContractDoc d) {
        StringBuilder b = new StringBuilder(d.getSentHash() == null ? "" : d.getSentHash());
        for (CrmContractDoc.Signer s : d.getSigners()) b.append('|').append(s.getEmail()).append(':').append(s.getTypedName()).append(':').append(s.getAt() == null ? "" : s.getAt().toEpochMilli()).append(':').append(s.getIp());
        return sha(b.toString());
    }

    /** Checks the stored wording and, once signed, the signature evidence against the fingerprints taken at the time. */
    public Map<String, Object> verify(CrmContext.Ctx ctx, String id) {
        CrmContractDoc d = load(ctx, id, CrmAction.READ);
        List<String> problems = new ArrayList<>();
        for (CrmContractDoc.Ver v : d.getVersions()) if (!sha(v.getBody()).equals(v.getHash())) problems.add("Version " + v.getN() + " no longer matches its fingerprint.");
        if (d.getSentHash() != null && d.getVersions().stream().noneMatch(v -> v.getHash().equals(d.getSentHash()))) problems.add("The version that was sent can't be found.");
        if ("SIGNED".equals(d.getStatus()) && !finalHash(d).equals(d.getFinalHash())) problems.add("The signature record no longer matches its fingerprint.");
        return Map.of("intact", problems.isEmpty(), "problems", problems, "assurance", ASSURANCE, "sentHash", d.getSentHash() == null ? "" : d.getSentHash(), "finalHash", d.getFinalHash() == null ? "" : d.getFinalHash());
    }

    // ── obligations ──────────────────────────────────────────────────────────
    public CrmContractDoc addObligation(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        CrmContractDoc d = load(ctx, id, CrmAction.UPDATE);
        String title = s(b.get("title"));
        if (title.isEmpty() || title.length() > 200) throw CrmException.invalid("Describe the obligation in up to 200 characters.");
        if (d.getObligations().size() >= 100) throw CrmException.invalid("At most 100 obligations per contract.");
        CrmContractDoc.Obligation o = new CrmContractDoc.Obligation(); o.setId(id8()); o.setTitle(title); o.setOwner(s(b.get("owner")).isEmpty() ? null : s(b.get("owner")).toLowerCase(Locale.ROOT));
        if (!s(b.get("dueDate")).isEmpty()) { try { o.setDueDate(LocalDate.parse(s(b.get("dueDate")))); } catch (RuntimeException e) { throw CrmException.invalid("Dates are year-month-day."); } }
        d.getObligations().add(o);
        return save(d);
    }

    public CrmContractDoc completeObligation(CrmContext.Ctx ctx, String id, String obId, boolean done) {
        CrmContractDoc d = load(ctx, id, CrmAction.UPDATE);
        CrmContractDoc.Obligation o = d.getObligations().stream().filter(x -> x.getId().equals(obId)).findFirst().orElseThrow(() -> CrmException.notFound("obligation"));
        o.setStatus(done ? "DONE" : "OPEN"); o.setDoneAt(done ? Instant.now() : null);
        return save(d);
    }

    // ── reminders, repository and analytics ──────────────────────────────────
    /** What needs attention soon: obligations due, contracts waiting on signers, and contracts whose notice window has opened. Nothing is e-mailed. */
    public Map<String, Object> upcoming(CrmContext.Ctx ctx, int days) {
        ctx.require(CrmObject.CONTRACT, CrmAction.READ);
        int n = Math.max(1, Math.min(days, 180)); LocalDate today = LocalDate.now(), until = today.plusDays(n);
        List<Map<String, Object>> obs = new ArrayList<>(), waiting = new ArrayList<>(), renewals = new ArrayList<>();
        Criteria c = Criteria.where("organizationId").is(ctx.org()).orOperator(Criteria.where("obligations.status").is("OPEN"), Criteria.where("status").is("OUT_FOR_SIGNATURE"));
        if (ctx.scope(CrmObject.CONTRACT, CrmAction.READ) == CrmScope.OWN) c = Criteria.where("organizationId").is(ctx.org()).and("ownerEmail").is(ctx.email()).orOperator(Criteria.where("obligations.status").is("OPEN"), Criteria.where("status").is("OUT_FOR_SIGNATURE"));
        for (CrmContractDoc d : store.mongo().find(Query.query(c).limit(1000), CrmContractDoc.class)) {
            for (CrmContractDoc.Obligation o : d.getObligations()) if ("OPEN".equals(o.getStatus()) && o.getDueDate() != null && !o.getDueDate().isAfter(until)) obs.add(Map.of("docId", d.getId(), "number", d.getNumber(), "title", o.getTitle(), "due", o.getDueDate().toString(), "overdue", o.getDueDate().isBefore(today), "owner", o.getOwner() == null ? "" : o.getOwner()));
            if ("OUT_FOR_SIGNATURE".equals(d.getStatus())) waiting.add(Map.of("docId", d.getId(), "number", d.getNumber(), "title", d.getTitle(), "waitingOn", d.getSigners().stream().filter(x -> "PENDING".equals(x.getStatus())).map(CrmContractDoc.Signer::getEmail).toList(), "expiresAt", String.valueOf(d.getExpiresAt())));
        }
        var cs = store.scan(CrmContract.class, ctx, CrmObject.CONTRACT, Criteria.where("status").is("ACTIVE").and("endDate").lte(until.plusDays(180)), 1000);
        for (CrmContract k : cs.items()) if (k.getEndDate() != null) { LocalDate notice = k.getEndDate().minusDays(k.getNoticeDays()); if (!notice.isAfter(until)) renewals.add(Map.of("contractId", k.getId(), "number", String.valueOf(k.getNumber()), "title", String.valueOf(k.getTitle()), "endDate", k.getEndDate().toString(), "noticeBy", notice.toString(), "autoRenew", k.isAutoRenew())); }
        obs.sort(Comparator.comparing(m -> String.valueOf(m.get("due"))));
        return Map.of("days", n, "obligations", obs, "awaitingSignature", waiting, "renewals", renewals);
    }

    public Map<String, Object> analytics(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.CONTRACT, CrmAction.READ);
        Criteria c = Criteria.where("organizationId").is(ctx.org());
        if (ctx.scope(CrmObject.CONTRACT, CrmAction.READ) == CrmScope.OWN) c = c.and("ownerEmail").is(ctx.email());
        Map<String, Integer> by = new TreeMap<>(); Map<String, BigDecimal> signedValue = new TreeMap<>(); long signed = 0, totalSecs = 0, openObl = 0, overdueObl = 0;
        LocalDate today = LocalDate.now();
        for (CrmContractDoc d : store.mongo().find(Query.query(c).limit(5000), CrmContractDoc.class)) {
            by.merge(d.getStatus(), 1, Integer::sum);
            if ("SIGNED".equals(d.getStatus())) { signed++; if (d.getSentAt() != null && d.getSignedAt() != null) totalSecs += Math.max(0, ChronoUnit.SECONDS.between(d.getSentAt(), d.getSignedAt())); if (d.getValue() != null) signedValue.merge(d.getCurrency(), d.getValue(), BigDecimal::add); }
            for (CrmContractDoc.Obligation o : d.getObligations()) if ("OPEN".equals(o.getStatus())) { openObl++; if (o.getDueDate() != null && o.getDueDate().isBefore(today)) overdueObl++; }
        }
        Map<String, Object> out = new LinkedHashMap<>(); out.put("byStatus", by); out.put("signed", signed); out.put("avgHoursToSign", signed == 0 ? null : Math.round(totalSecs / 3600.0 / signed)); out.put("signedValueByCurrency", signedValue); out.put("openObligations", openObl); out.put("overdueObligations", overdueObl);
        return out;
    }
}
