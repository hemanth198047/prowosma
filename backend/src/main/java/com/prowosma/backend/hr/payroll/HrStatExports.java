package com.prowosma.backend.hr.payroll;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/**
 * Versioned file layouts and the files made from them (PAY-020, PAY-021, PAY-027 and the bank payment file). A layout is data typed in from an official or bank document; with no layout the
 * generator refuses (FORMAT_MISSING). A file is made as a draft from approved payslips, checked, approved by a second person, and stored byte for byte with its hash. Nothing is transmitted.
 */
@Service
public class HrStatExports {
    /** What this system can supply per person, and what rule (if any) a field needs before it can be worked out. */
    public static final Map<String, String> FIELDS = new LinkedHashMap<>();
    static {
        for (String f : List.of("employeeNumber", "employeeName", "uan", "esiNumber", "grossWages", "statutoryWage", "epfEmployee", "epfEmployerTotal", "esiEmployee", "esiEmployer", "ncpDays", "netPay", "tds", "professionalTax", "bankAccount", "bankCode", "holderName")) FIELDS.put(f, null);
        for (String f : List.of("epsWages", "epsEmployer", "epfEmployerShare", "edliWages")) FIELDS.put(f, "EPF_SPLIT");
    }
    private static final Set<String> NUMERIC = Set.of("grossWages", "statutoryWage", "epfEmployee", "epfEmployerTotal", "esiEmployee", "esiEmployer", "ncpDays", "netPay", "tds", "professionalTax", "epsWages", "epsEmployer", "epfEmployerShare", "edliWages");
    private final MongoTemplate mongo;
    private final HrPayroll pay;

    public HrStatExports(MongoTemplate mongo, @Lazy HrPayroll pay) { this.mongo = mongo; this.pay = pay; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String txt(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private void admin(HrContext.Ctx c) { pay.requireAdminAccess(c); }

    // ───────────────────────── layouts ─────────────────────────
    public Map<String, Object> fieldCatalogue(HrContext.Ctx c) {
        admin(c);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("fields", FIELDS);
        m.put("note", "A layout may use only these fields. A field with a rule kind needs a rule of that kind on file for the month, or the file is refused (EPF_SPLIT parameters: epsRate, epsWageCeiling, edliWageCeiling). Bank account numbers are held by payroll only and are masked in every view.");
        return m;
    }

    private Map<String, Object> view(PayFormat f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", f.getId()); m.put("key", f.getKey()); m.put("version", f.getVersion()); m.put("name", f.getName()); m.put("authority", f.getAuthority()); m.put("sourceTitle", f.getSourceTitle()); m.put("sourceUrl", f.getSourceUrl()); m.put("verifiedOn", f.getVerifiedOn());
        m.put("effectiveFrom", f.getEffectiveFrom()); m.put("population", f.getPopulation()); m.put("delimiter", f.getDelimiter()); m.put("lineEnding", f.getLineEnding()); m.put("extension", f.getExtension()); m.put("header", f.isHeader()); m.put("columns", f.getColumns());
        m.put("createdBy", f.getCreatedBy()); m.put("signedOff", f.getSignedOffBy() != null); m.put("signedOffBy", f.getSignedOffBy()); m.put("signedOffRole", f.getSignedOffRole()); m.put("signedOffName", f.getSignedOffName());
        return m;
    }

    public List<Map<String, Object>> formats(HrContext.Ctx c) {
        admin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayFormat f : mongo.find(Query.query(org(c.org())).with(Sort.by("key").and(Sort.by(Sort.Direction.DESC, "version"))), PayFormat.class)) out.add(view(f));
        return out;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> addFormat(HrContext.Ctx c, Map<String, Object> b) {
        admin(c);
        String key = txt(b.get("key")).toUpperCase(Locale.ROOT);
        if (!key.matches("[A-Z][A-Z0-9_]{2,39}")) throw HrException.invalid("INVALID_KEY", "The key is a short code such as EPF_RETURN or BANK_PAYMENT.");
        String url = txt(b.get("sourceUrl")), title = txt(b.get("sourceTitle")), authority = txt(b.get("authority")), name = txt(b.get("name"));
        if (!url.startsWith("https://") || url.length() > 500 || url.contains(" ")) throw HrException.invalid("INVALID_SOURCE", "Give the official document (or the bank's specification) as an https link.");
        if (title.isEmpty() || title.length() > 200 || authority.isEmpty() || authority.length() > 120 || name.isEmpty() || name.length() > 120) throw HrException.invalid("INVALID_SOURCE", "Name the layout, the authority or bank, and the source document.");
        LocalDate verified;
        try { verified = LocalDate.parse(txt(b.get("verifiedOn"))); } catch (RuntimeException e) { throw HrException.invalid("INVALID_VERIFIED", "Say the date you checked the layout against the source."); }
        if (verified.isAfter(LocalDate.now())) throw HrException.invalid("INVALID_VERIFIED", "The verification date can't be in the future.");
        YearMonth from;
        try { from = YearMonth.parse(txt(b.get("effectiveFrom"))); } catch (RuntimeException e) { throw HrException.invalid("INVALID_MONTH", "effectiveFrom is yyyy-mm."); }
        String population = txt(b.get("population")).toUpperCase(Locale.ROOT);
        if (!Set.of("EPF", "ESI", "ALL").contains(population)) throw HrException.invalid("INVALID_POPULATION", "population is EPF, ESI or ALL.");
        String delimiter = b.get("delimiter") == null ? "" : String.valueOf(b.get("delimiter"));
        if (delimiter.length() > 5 || delimiter.contains("\n") || delimiter.contains("\r")) throw HrException.invalid("INVALID_DELIMITER", "The delimiter is up to 5 characters, empty for a fixed-width file.");
        String eol = txt(b.get("lineEnding")).isEmpty() ? "LF" : txt(b.get("lineEnding")).toUpperCase(Locale.ROOT);
        if (!Set.of("LF", "CRLF").contains(eol)) throw HrException.invalid("INVALID_LINE_ENDING", "lineEnding is LF or CRLF.");
        String ext = txt(b.get("extension")).isEmpty() ? "txt" : txt(b.get("extension")).toLowerCase(Locale.ROOT);
        if (!ext.matches("[a-z0-9]{1,5}")) throw HrException.invalid("INVALID_EXTENSION", "The extension is letters and digits, up to 5.");
        if (!(b.get("columns") instanceof List<?> cols) || cols.isEmpty() || cols.size() > 60) throw HrException.invalid("INVALID_COLUMNS", "Give between 1 and 60 columns.");
        List<PayFormat.Column> out = new ArrayList<>();
        for (Object o : cols) {
            if (!(o instanceof Map<?, ?> cm)) throw HrException.invalid("INVALID_COLUMNS", "Each column is an object.");
            PayFormat.Column col = new PayFormat.Column();
            col.setField(txt(cm.get("field"))); col.setHeader(txt(cm.get("header")).isEmpty() ? col.getField() : txt(cm.get("header")));
            if (!FIELDS.containsKey(col.getField())) throw HrException.invalid("UNKNOWN_FIELD", "\"" + col.getField() + "\" is not a field this system can supply. Available: " + String.join(", ", FIELDS.keySet()) + ".");
            col.setType(txt(cm.get("type")).isEmpty() ? (NUMERIC.contains(col.getField()) ? "DECIMAL" : "TEXT") : txt(cm.get("type")).toUpperCase(Locale.ROOT));
            if (!Set.of("TEXT", "INTEGER", "DECIMAL").contains(col.getType())) throw HrException.invalid("INVALID_TYPE", "type is TEXT, INTEGER or DECIMAL.");
            if (!col.getType().equals("TEXT") && !NUMERIC.contains(col.getField())) throw HrException.invalid("INVALID_TYPE", col.getField() + " is text.");
            col.setScale(cm.get("scale") == null ? 2 : Integer.parseInt(txt(cm.get("scale")))); if (col.getScale() < 0 || col.getScale() > 6) throw HrException.invalid("INVALID_SCALE", "scale is 0 to 6.");
            col.setWidth(cm.get("width") == null ? 0 : Integer.parseInt(txt(cm.get("width")))); col.setMaxLength(cm.get("maxLength") == null ? 0 : Integer.parseInt(txt(cm.get("maxLength"))));
            if (col.getWidth() < 0 || col.getWidth() > 500 || col.getMaxLength() < 0 || col.getMaxLength() > 500) throw HrException.invalid("INVALID_WIDTH", "width and maxLength are 0 to 500.");
            col.setAlign(txt(cm.get("align")).isEmpty() ? "LEFT" : txt(cm.get("align")).toUpperCase(Locale.ROOT)); if (!Set.of("LEFT", "RIGHT").contains(col.getAlign())) throw HrException.invalid("INVALID_ALIGN", "align is LEFT or RIGHT.");
            col.setPad(cm.get("pad") == null || String.valueOf(cm.get("pad")).isEmpty() ? " " : String.valueOf(cm.get("pad"))); if (col.getPad().length() != 1) throw HrException.invalid("INVALID_PAD", "pad is one character.");
            col.setRequired(cm.get("required") == null || Boolean.parseBoolean(txt(cm.get("required")))); col.setUpper(Boolean.parseBoolean(txt(cm.get("upper"))));
            if (delimiter.isEmpty() && col.getWidth() == 0) throw HrException.invalid("INVALID_WIDTH", "A fixed-width file needs a width on every column.");
            out.add(col);
        }
        int version = (int) mongo.count(Query.query(org(c.org()).and("key").is(key)), PayFormat.class) + 1;
        PayFormat f = new PayFormat(); f.setId(UUID.randomUUID().toString()); f.setOrganizationId(c.org()); f.setKey(key); f.setVersion(version); f.setName(name); f.setAuthority(authority); f.setSourceTitle(title); f.setSourceUrl(url);
        f.setVerifiedOn(verified.toString()); f.setEffectiveFrom(from.toString()); f.setPopulation(population); f.setDelimiter(delimiter); f.setLineEnding(eol); f.setExtension(ext); f.setHeader(Boolean.parseBoolean(txt(b.get("header")))); f.setColumns(out);
        f.setCreatedBy(c.email()); f.setCreatedAt(Instant.now());
        mongo.insert(f);
        return view(f);
    }

    /** A second administrator confirms the layout matches the source. Done once; a layout is never edited after. */
    public Map<String, Object> signOff(HrContext.Ctx c, String id, Map<String, Object> b) {
        admin(c);
        PayFormat f = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayFormat.class);
        if (f == null) throw HrException.notFound("file layout");
        if (f.getSignedOffBy() != null) throw HrException.conflict("ALREADY_SIGNED_OFF", "This layout is already signed off.");
        if (f.getCreatedBy().equalsIgnoreCase(c.email())) throw HrException.conflict("SECOND_PERSON_NEEDED", "Someone other than the person who entered the layout must check it against the source and sign it off.");
        String role = txt(b.get("role")).toUpperCase(Locale.ROOT), name = txt(b.get("name"));
        if (!Set.of("PAYROLL", "CHARTERED_ACCOUNTANT", "BANK").contains(role)) throw HrException.invalid("INVALID_ROLE", "role is PAYROLL, CHARTERED_ACCOUNTANT or BANK.");
        if (name.length() < 2 || name.length() > 120) throw HrException.invalid("INVALID_NAME", "Give the name of the person or firm signing off.");
        if (!Boolean.parseBoolean(txt(b.get("confirmChecked")))) throw HrException.invalid("CONFIRM_REQUIRED", "Check the layout against its source, then confirm.");
        mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id).and("signedOffBy").is(null)), new Update().set("signedOffBy", c.email()).set("signedOffRole", role).set("signedOffName", name).set("signedOffAt", Instant.now()), PayFormat.class);
        return view(mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayFormat.class));
    }

    private PayFormat formatFor(String org, String key, YearMonth ym) {
        PayFormat f = mongo.findOne(Query.query(org(org).and("key").is(key).and("effectiveFrom").lte(ym.toString())).with(Sort.by(Sort.Direction.DESC, "effectiveFrom").and(Sort.by(Sort.Direction.DESC, "version"))).limit(1), PayFormat.class);
        if (f == null) throw HrException.conflict("FORMAT_MISSING", "No " + key + " file layout is on file for " + ym + ". Nothing is built in: add the layout from the authority's or the bank's own specification, with its source, first.");
        return f;
    }

    // ───────────────────────── files ─────────────────────────
    private static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
    private static BigDecimal lineSum(List<Payslip.Line> ls, String source) { BigDecimal s = BigDecimal.ZERO; if (ls != null) for (Payslip.Line l : ls) if (source.equals(l.getSource())) s = s.add(nz(l.getAmount())); return s; }

    public Map<String, Object> prepare(HrContext.Ctx c, Map<String, Object> b) {
        admin(c);
        String key = txt(b.get("key")).toUpperCase(Locale.ROOT);
        YearMonth ym;
        try { ym = YearMonth.parse(txt(b.get("month"))); } catch (RuntimeException e) { throw HrException.invalid("INVALID_MONTH", "month is yyyy-mm."); }
        PayFormat f = formatFor(c.org(), key, ym);
        String filingId = txt(b.get("filingId")).isEmpty() ? null : txt(b.get("filingId"));
        if (filingId != null) {
            PayFiling fl = mongo.findOne(Query.query(org(c.org()).and("_id").is(filingId)), PayFiling.class);
            if (fl == null) throw HrException.invalid("FILING_NOT_FOUND", "That filing-register entry doesn't exist.");
            if (!ym.toString().equals(fl.getPeriod())) throw HrException.conflict("FILING_PERIOD_MISMATCH", "The filing is for " + fl.getPeriod() + ", not " + ym + ".");
            if (!key.equalsIgnoreCase(fl.getReturnType())) throw HrException.conflict("FILING_TYPE_MISMATCH", "The filing is for " + fl.getReturnType() + ", not " + key + ".");
            if ("FILED".equals(fl.getStatus())) throw HrException.conflict("FILING_ALREADY_FILED", "That filing is already marked filed. Its record can't be pointed at another file.");
        }
        List<String> runIds = new ArrayList<>();
        for (PayrollRun r : mongo.find(Query.query(org(c.org()).and("month").is(ym.toString()).and("status").in("APPROVED", "POSTED")), PayrollRun.class)) runIds.add(r.getId());
        if (runIds.isEmpty()) throw HrException.conflict("NO_PAYSLIPS", "No payroll for " + ym + " is approved, so there is nothing to put in a file.");
        boolean needSplit = f.getColumns().stream().anyMatch(col -> "EPF_SPLIT".equals(FIELDS.get(col.getField())));
        Map<String, String> split = null;
        if (needSplit) { split = pay.ruleFor(c.org(), "EPF_SPLIT", "IN", ym).getParameters(); for (String k : List.of("epsRate", "epsWageCeiling", "edliWageCeiling")) if (split.get(k) == null) throw HrException.conflict("RULE_PARAMETER_MISSING", "The EPF_SPLIT rule has no \"" + k + "\" value."); }
        Map<String, Payslip> slips = new LinkedHashMap<>(); Set<String> many = new HashSet<>();
        for (Payslip p : mongo.find(Query.query(org(c.org()).and("runId").in(runIds)).with(Sort.by("employeeNumber")), Payslip.class)) if (slips.putIfAbsent(p.getEmployeeId(), p) != null) many.add(p.getEmployeeId());
        PayExport x = new PayExport(); x.setId(UUID.randomUUID().toString()); x.setOrganizationId(c.org()); x.setFormatId(f.getId()); x.setFormatKey(f.getKey()); x.setFormatVersion(f.getVersion()); x.setMonth(ym.toString()); x.setFilingId(filingId); x.setStatus("DRAFT");
        x.setPreparedBy(c.email()); x.setPreparedAt(Instant.now());
        if (f.getSignedOffBy() == null) x.getWarnings().add("This layout has not been signed off. The file can be previewed but not approved.");
        String eol = "CRLF".equals(f.getLineEnding()) ? "\r\n" : "\n";
        StringBuilder sb = new StringBuilder(); List<String> lines = new ArrayList<>();
        if (f.isHeader()) { List<String> h = new ArrayList<>(); for (PayFormat.Column col : f.getColumns()) h.add(col.getHeader()); lines.add(String.join(f.getDelimiter(), h)); }
        Map<String, BigDecimal> exported = new LinkedHashMap<>(), source = new LinkedHashMap<>();
        int rows = 0;
        for (Payslip p : slips.values()) {
            String who = p.getEmployeeNumber() + " " + p.getEmployeeName();
            PayStatProfile pr = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + p.getEmployeeId())), PayStatProfile.class);
            if ("EPF".equals(f.getPopulation()) && (pr == null || !pr.isEpfMember())) continue;
            if ("ESI".equals(f.getPopulation()) && (pr == null || !pr.isEsiMember())) continue;
            if ("ALL".equals(f.getPopulation()) && nz(p.getNet()).signum() <= 0) continue;
            if (many.contains(p.getEmployeeId())) { x.getErrors().add(who + ": has several payslips in " + ym + " (weekly or fortnightly pay). A monthly file can't be made for them."); continue; }
            PayBankAccount bank = f.getColumns().stream().anyMatch(col -> Set.of("bankAccount", "bankCode", "holderName").contains(col.getField())) ? mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + p.getEmployeeId())), PayBankAccount.class) : null;
            Map<String, Object> v = new HashMap<>();
            BigDecimal wage = nz(p.getStatutoryWage());
            v.put("employeeNumber", p.getEmployeeNumber()); v.put("employeeName", p.getEmployeeName()); v.put("uan", pr == null ? null : pr.getUan()); v.put("esiNumber", pr == null ? null : pr.getEsiNumber());
            v.put("grossWages", nz(p.getGross())); v.put("statutoryWage", wage); v.put("epfEmployee", lineSum(p.getLines(), "STAT_EPF")); v.put("epfEmployerTotal", lineSum(p.getEmployerLines(), "STAT_EPF"));
            v.put("esiEmployee", lineSum(p.getLines(), "STAT_ESI")); v.put("esiEmployer", lineSum(p.getEmployerLines(), "STAT_ESI")); v.put("netPay", nz(p.getNet())); v.put("tds", nz(p.getTdsAmount())); v.put("professionalTax", lineSum(p.getLines(), "STAT_PT"));
            v.put("ncpDays", BigDecimal.valueOf(p.getDaysInMonth()).subtract(nz(p.getPayableDays())).max(BigDecimal.ZERO));
            if (bank != null) { v.put("bankAccount", bank.getAccountNumber()); v.put("bankCode", bank.getBankCode()); v.put("holderName", bank.getHolderName()); }
            if (split != null) {
                BigDecimal epsWages = wage.min(new BigDecimal(split.get("epsWageCeiling"))), eps = epsWages.multiply(new BigDecimal(split.get("epsRate"))).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
                v.put("epsWages", epsWages); v.put("epsEmployer", eps); v.put("epfEmployerShare", ((BigDecimal) v.get("epfEmployerTotal")).subtract(eps)); v.put("edliWages", wage.min(new BigDecimal(split.get("edliWageCeiling"))));
            }
            List<String> cells = new ArrayList<>(); boolean bad = false;
            for (PayFormat.Column col : f.getColumns()) {
                Object raw = v.get(col.getField()); String cell;
                if (raw == null || txt(raw).isEmpty()) { if (col.isRequired()) { x.getErrors().add(who + ": " + col.getHeader() + " is empty (" + col.getField() + ")."); bad = true; } cell = ""; }
                else if (raw instanceof BigDecimal n) {
                    BigDecimal r = "INTEGER".equals(col.getType()) ? n.setScale(0, RoundingMode.HALF_UP) : n.setScale(col.getScale(), RoundingMode.HALF_UP);
                    cell = r.toPlainString(); exported.merge(col.getField(), r, BigDecimal::add); source.merge(col.getField(), n, BigDecimal::add);
                } else { cell = txt(raw); if (col.isUpper()) cell = cell.toUpperCase(Locale.ROOT); }
                if (col.getMaxLength() > 0 && cell.length() > col.getMaxLength()) { x.getErrors().add(who + ": " + col.getHeader() + " is longer than " + col.getMaxLength() + " characters."); bad = true; }
                if (!f.getDelimiter().isEmpty() && cell.contains(f.getDelimiter())) { x.getErrors().add(who + ": " + col.getHeader() + " contains the column separator."); bad = true; }
                if (col.getWidth() > 0) {
                    if (cell.length() > col.getWidth()) { x.getErrors().add(who + ": " + col.getHeader() + " does not fit in " + col.getWidth() + " characters."); bad = true; }
                    else { String padding = col.getPad().repeat(col.getWidth() - cell.length()); cell = "RIGHT".equals(col.getAlign()) ? padding + cell : cell + padding; }
                }
                cells.add(cell);
            }
            if (!bad) { lines.add(String.join(f.getDelimiter(), cells)); rows++; }
        }
        if (rows == 0 && x.getErrors().isEmpty()) x.getErrors().add("No one qualifies for this file in " + ym + ".");
        for (Map.Entry<String, BigDecimal> en : source.entrySet()) {
            Map<String, String> r = new LinkedHashMap<>(); r.put("field", en.getKey()); r.put("payslips", en.getValue().setScale(2, RoundingMode.HALF_UP).toPlainString()); r.put("file", exported.get(en.getKey()).toPlainString());
            r.put("difference", exported.get(en.getKey()).subtract(en.getValue()).setScale(2, RoundingMode.HALF_UP).toPlainString()); x.getReconciliation().add(r);
        }
        for (Map<String, String> r : x.getReconciliation()) if (new BigDecimal(r.get("difference")).signum() != 0) { x.getWarnings().add("Rounding to the layout's precision moves the total of " + r.get("field") + " by " + r.get("difference") + " against the payslips."); }
        for (String l : lines) sb.append(l).append(eol);
        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        x.setRows(rows); x.setContent(bytes); x.setSha256(sha(bytes)); x.setFileName(key.toLowerCase(Locale.ROOT) + "-" + ym + "-v" + f.getVersion() + "." + f.getExtension());
        mongo.insert(x);
        return exportView(x);
    }

    private static String sha(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private Map<String, Object> exportView(PayExport x) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", x.getId()); m.put("filingId", x.getFilingId()); m.put("formatKey", x.getFormatKey()); m.put("formatVersion", x.getFormatVersion()); m.put("month", x.getMonth()); m.put("status", x.getStatus()); m.put("rows", x.getRows()); m.put("errors", x.getErrors()); m.put("warnings", x.getWarnings());
        m.put("reconciliation", x.getReconciliation()); m.put("sha256", x.getSha256()); m.put("fileName", x.getFileName()); m.put("preparedBy", x.getPreparedBy()); m.put("approvedBy", x.getApprovedBy()); m.put("downloads", x.getDownloads()); m.put("voidReason", x.getVoidReason());
        m.put("preview", previewOf(x));
        return m;
    }

    /** First lines of the file with bank account numbers masked, for the screen. The download is the real file. */
    private String previewOf(PayExport x) {
        if (x.getContent() == null) return "";
        String all = new String(x.getContent(), StandardCharsets.UTF_8); String[] ls = all.split("\r?\n");
        PayFormat f = mongo.findOne(Query.query(Criteria.where("_id").is(x.getFormatId())), PayFormat.class);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(ls.length, 20); i++) {
            String line = ls[i];
            if (f != null && f.getColumns().stream().anyMatch(col -> col.getField().equals("bankAccount")) && !(f.isHeader() && i == 0)) line = maskBank(f, line);
            sb.append(line).append('\n');
        }
        return sb.toString();
    }
    private static String maskBank(PayFormat f, String line) {
        int pos = 0;
        for (PayFormat.Column col : f.getColumns()) {
            String cell; int start = pos;
            if (!f.getDelimiter().isEmpty()) { int end = line.indexOf(f.getDelimiter(), pos); if (end < 0) end = line.length(); cell = line.substring(pos, end); pos = Math.min(line.length(), end + f.getDelimiter().length()); }
            else { int end = Math.min(line.length(), pos + col.getWidth()); cell = line.substring(pos, end); pos = end; }
            if (col.getField().equals("bankAccount") && cell.trim().length() > 4) { String t = cell.trim(); String masked = "*".repeat(t.length() - 4) + t.substring(t.length() - 4); return line.substring(0, start) + masked + line.substring(start + cell.trim().length()); }
        }
        return line;
    }

    public List<Map<String, Object>> exports(HrContext.Ctx c) {
        admin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayExport x : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "preparedAt")).limit(200), PayExport.class)) out.add(exportView(x));
        return out;
    }

    private PayExport load(HrContext.Ctx c, String id) {
        PayExport x = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayExport.class);
        if (x == null) throw HrException.notFound("export");
        return x;
    }

    public Map<String, Object> get(HrContext.Ctx c, String id) { admin(c); return exportView(load(c, id)); }

    public Map<String, Object> approve(HrContext.Ctx c, String id) {
        admin(c);
        PayExport x = load(c, id);
        if (!"DRAFT".equals(x.getStatus())) throw HrException.conflict("NOT_DRAFT", "Only a draft can be approved.");
        if (!x.getErrors().isEmpty()) throw HrException.conflict("HAS_ERRORS", "This draft has errors. Fix the data and prepare it again.");
        if (x.getPreparedBy().equalsIgnoreCase(c.email())) throw HrException.conflict("SECOND_PERSON_NEEDED", "Someone other than the person who prepared the file must approve it.");
        PayFormat f = mongo.findOne(Query.query(Criteria.where("_id").is(x.getFormatId())), PayFormat.class);
        if (f == null || f.getSignedOffBy() == null) throw HrException.conflict("FORMAT_NOT_SIGNED_OFF", "The file layout has not been signed off against its source, so no file made from it can be approved.");
        if (!sha(x.getContent()).equals(x.getSha256())) throw HrException.conflict("FILE_CHANGED", "The stored file no longer matches its hash.");
        var r = mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id).and("status").is("DRAFT")), new Update().set("status", "APPROVED").set("approvedBy", c.email()).set("approvedAt", Instant.now()), PayExport.class);
        if (r.getModifiedCount() == 0) throw HrException.conflict("NOT_DRAFT", "Only a draft can be approved.");
        if (x.getFilingId() != null) mongo.updateFirst(Query.query(org(c.org()).and("_id").is(x.getFilingId())), new Update().set("exportId", id).set("exportSha256", x.getSha256()).set("exportApprovedBy", c.email()).set("exportApprovedAt", Instant.now()), PayFiling.class);
        return exportView(load(c, id));
    }

    public Map<String, Object> voidExport(HrContext.Ctx c, String id, Map<String, Object> b) {
        admin(c);
        String reason = txt(b.get("reason")); if (reason.length() < 3 || reason.length() > 500) throw HrException.invalid("REASON_REQUIRED", "Say why in 3 to 500 characters.");
        PayExport x = load(c, id);
        if ("VOID".equals(x.getStatus())) throw HrException.conflict("ALREADY_VOID", "Already void.");
        mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id)), new Update().set("status", "VOID").set("voidedBy", c.email()).set("voidReason", reason), PayExport.class);
        if (x.getFilingId() != null) mongo.updateFirst(Query.query(org(c.org()).and("_id").is(x.getFilingId()).and("exportId").is(id)), new Update().unset("exportId").unset("exportSha256").unset("exportApprovedBy").unset("exportApprovedAt"), PayFiling.class);
        return exportView(load(c, id));
    }

    public record Download(String name, byte[] bytes, String sha256) {}

    /** The approved file, exactly as approved. A file whose bytes no longer match the approved hash is refused. */
    public Download download(HrContext.Ctx c, String id) {
        admin(c);
        PayExport x = load(c, id);
        if (!"APPROVED".equals(x.getStatus())) throw HrException.conflict("NOT_APPROVED", "Only an approved file can be downloaded. A second administrator approves it first.");
        if (!sha(x.getContent()).equals(x.getSha256())) throw HrException.conflict("FILE_CHANGED", "The stored file no longer matches the approved hash, so it is not given out.");
        mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id)), new Update().inc("downloads", 1), PayExport.class);
        return new Download(x.getFileName(), x.getContent(), x.getSha256());
    }
}
