package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Bank statement import from CSV, with matching suggestions against the ledger. Importing posts nothing and clears nothing: a person still ticks the lines and completes the reconciliation.
 * Columns: date (yyyy-MM-dd), description, and either amount (positive in, negative out) or debit and credit. Re-importing the same file adds nothing new.
 * Limitation: two genuinely identical lines (same date, text and amount) in separate files are treated as the same line.
 */
@Component
public class AccStatements {
    static final int MAX_LINES = 5000;
    static final int MAX_CHARS = 1_000_000;
    static final int WINDOW_DAYS = 5;

    private final MongoTemplate mongo;
    private final AccReconciliations recs;
    private final AccPeriods periods;

    public AccStatements(MongoTemplate mongo, AccReconciliations recs, AccPeriods periods) { this.mongo = mongo; this.recs = recs; this.periods = periods; }

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    public record ImportResult(int added, int alreadyThere, int skipped, List<String> problems) {}

    static List<String> splitCsv(String line) {
        List<String> out = new ArrayList<>(); StringBuilder cur = new StringBuilder(); boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (q) { if (ch == '"') { if (i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; } else q = false; } else cur.append(ch); }
            else if (ch == '"') q = true; else if (ch == ',') { out.add(cur.toString().trim()); cur.setLength(0); } else cur.append(ch);
        }
        out.add(cur.toString().trim());
        return out;
    }

    private static BigDecimal num(String s, String cur) {
        String t = s.replace(",", "").trim();
        if (t.isEmpty()) return null;
        boolean neg = t.startsWith("(") && t.endsWith(")");
        if (neg) t = t.substring(1, t.length() - 1);
        BigDecimal v = new BigDecimal(t);
        return neg ? v.negate() : v;
    }

    private static String sha(String s) {
        try { byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)); StringBuilder b = new StringBuilder(); for (int i = 0; i < 12; i++) b.append(String.format("%02x", d[i])); return b.toString(); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public ImportResult importCsv(AccContext.Ctx c, String accountId, String csv) {
        c.require(AccAction.POST_JOURNAL);
        AccAccount acc = mongo.findOne(Query.query(org(c).and("_id").is(accountId)), AccAccount.class);
        if (acc == null) throw AccException.notFound("account");
        if (acc.isGroup() || !"ASSET".equals(acc.getRootType())) throw AccException.invalid("NOT_BANK", "Only a bank or cash account can have a statement imported.");
        if (csv == null || csv.isBlank()) throw AccException.invalid("EMPTY", "Paste or upload the statement.");
        if (csv.length() > MAX_CHARS) throw AccException.invalid("TOO_LARGE", "That file is too large. Import it in parts.");
        String cur = periods.settings(c).getBaseCurrency();
        String[] rows = csv.replace("\r", "").split("\n");
        if (rows.length < 2) throw AccException.invalid("EMPTY", "The file has no lines.");
        List<String> head = new ArrayList<>(); for (String h : splitCsv(rows[0])) head.add(h.toLowerCase(Locale.ROOT));
        int di = head.indexOf("date"), ti = head.indexOf("description"), ai = head.indexOf("amount"), debi = head.indexOf("debit"), cri = head.indexOf("credit");
        if (di < 0 || ti < 0 || (ai < 0 && (debi < 0 || cri < 0))) throw AccException.invalid("COLUMNS", "The first row must name the columns: date, description and amount (or debit and credit).");
        if (rows.length - 1 > MAX_LINES) throw AccException.invalid("TOO_LARGE", "At most " + MAX_LINES + " lines at a time.");
        int added = 0, there = 0, skipped = 0; List<String> problems = new ArrayList<>(); Map<String, Integer> seen = new HashMap<>();
        for (int r = 1; r < rows.length; r++) {
            if (rows[r].isBlank()) continue;
            List<String> f = splitCsv(rows[r]);
            try {
                LocalDate d = LocalDate.parse(f.get(di)); String desc = f.get(ti).length() > 200 ? f.get(ti).substring(0, 200) : f.get(ti);
                BigDecimal amt;
                if (ai >= 0) amt = num(f.get(ai), cur); else { BigDecimal in = num(f.get(cri), cur), out = num(f.get(debi), cur); amt = (in == null ? BigDecimal.ZERO : in).subtract(out == null ? BigDecimal.ZERO : out); }
                if (amt == null || amt.signum() == 0) throw new IllegalArgumentException("no amount");
                if (amt.scale() > AccMoney.digits(cur)) throw new IllegalArgumentException("too many decimals for " + cur);
                String key = d + "|" + desc + "|" + amt.stripTrailingZeros().toPlainString();
                int n = seen.merge(key, 1, Integer::sum);
                AccStatementLine l = new AccStatementLine();
                l.setId(c.org() + ":" + accountId + ":" + sha(key) + "#" + n); l.setOrganizationId(c.org()); l.setAccountId(accountId); l.setDate(d.toString()); l.setDescription(desc); l.setAmount(AccMoney.fit(amt, cur)); l.setImportedBy(c.email()); l.setImportedAt(Instant.now());
                try { mongo.insert(l); added++; } catch (DuplicateKeyException dup) { there++; }
            } catch (RuntimeException e) { skipped++; if (problems.size() < 20) problems.add("Line " + (r + 1) + ": " + (e instanceof java.time.format.DateTimeParseException ? "date must look like 2026-04-01" : e instanceof NumberFormatException ? "amount isn't a number" : String.valueOf(e.getMessage()))); }
        }
        return new ImportResult(added, there, skipped, problems);
    }

    public record Row(String id, String date, String description, BigDecimal amount, List<AccReconciliations.Candidate> suggestions) {}

    /** Imported lines up to a date, each with ledger lines that have the same amount within a few days. A suggestion is a prompt to look, not a match. */
    public List<Row> lines(AccContext.Ctx c, String accountId, String upTo) {
        c.require(AccAction.READ);
        String day = PostingGate.parse(upTo, "date").toString();
        List<AccStatementLine> lines = mongo.find(Query.query(org(c).and("accountId").is(accountId).and("date").lte(day)).with(Sort.by("date")).limit(MAX_LINES), AccStatementLine.class);
        List<AccReconciliations.Candidate> pool = lines.isEmpty() ? List.of() : recs.candidates(c, accountId, day).lines();
        List<Row> out = new ArrayList<>();
        for (AccStatementLine l : lines) {
            List<AccReconciliations.Candidate> hit = new ArrayList<>();
            LocalDate ld = LocalDate.parse(l.getDate());
            for (AccReconciliations.Candidate k : pool) if (k.amount().compareTo(l.getAmount()) == 0 && Math.abs(ChronoUnit.DAYS.between(ld, LocalDate.parse(k.date()))) <= WINDOW_DAYS) hit.add(k);
            out.add(new Row(l.getId(), l.getDate(), l.getDescription(), l.getAmount(), hit));
        }
        return out;
    }

    public void remove(AccContext.Ctx c, String lineId) {
        c.require(AccAction.POST_JOURNAL);
        if (mongo.remove(Query.query(org(c).and("_id").is(lineId)), AccStatementLine.class).getDeletedCount() == 0) throw AccException.notFound("statement line");
    }
}
