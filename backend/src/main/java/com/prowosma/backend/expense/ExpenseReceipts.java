package com.prowosma.backend.expense;

import com.prowosma.backend.files.FileText;
import com.prowosma.backend.files.FilesService;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/**
 * Reads a receipt that is already in the file library with the free local tools (PDF text, or Tesseract for pictures when it is installed) and suggests the amount,
 * currency, date and merchant with a confidence for each. Suggestions only: nothing is added to a claim until the person adds the line themselves, and when they
 * add it from a reading the line records which fields they changed. Nothing leaves the server and no paid service is used.
 */
@Service
public class ExpenseReceipts {
    static final String READS = "exp_receipt_reads";
    static final int MAX_BYTES = 10 * 1024 * 1024;
    private final OpsStore store;
    private final FilesService files;
    private final FileText text;

    public ExpenseReceipts(OpsStore store, FilesService files, FileText text) { this.store = store; this.files = files; this.text = text; }

    public Map<String, Object> read(OpsContext.Ctx c, String fileId) {
        if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(fileId)), "file_items")) throw OpsException.invalid("RECEIPT_NOT_FOUND", "That receipt isn't in the file library.");
        FilesService.Download d = files.download(c, fileId, null, false);      // the same permission check as opening the file
        if (d.size() > MAX_BYTES) { close(d); throw OpsException.invalid("TOO_LARGE", "Receipts over 10 MB can't be read here. Type the amounts in by hand."); }
        byte[] data;
        try (InputStream in = d.stream()) { data = in.readNBytes(MAX_BYTES + 1); } catch (IOException e) { throw OpsException.notFound("stored file"); }
        FileText.Result r = text.extract(data, d.name(), d.contentType());
        if (r.text() == null || r.text().isBlank()) {
            String why = switch (r.status() == null ? "" : r.status()) {
                case "OCR_UNAVAILABLE" -> "This is a picture, and text recognition isn't installed on the server. Type the amounts in by hand.";
                case "ENCRYPTED" -> "This file is password-protected.";
                case "UNSUPPORTED" -> "That kind of file can't be read. Use a PDF, a picture (png, jpg, tif) or a text file.";
                default -> "Nothing readable was found on this receipt. Type the amounts in by hand.";
            };
            throw OpsException.conflict("NOT_READABLE", why);
        }
        ReceiptParser.Suggestion s = ReceiptParser.parse(r.text(), LocalDate.now());
        Document stored = new Document("fileId", fileId).append("readBy", c.email()).append("method", r.method()).append("at", new Date()).append("suggestion", asDoc(s)).append("needsReview", s.needsReview());
        store.insert(c, READS, stored);
        store.audit(c, "expense", "receipt-read", fileId, "READ", r.method());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("readId", stored.getString("_id")); out.put("fileId", fileId); out.put("method", r.method()); out.put("suggestion", stored.get("suggestion")); out.put("needsReview", s.needsReview());
        out.put("notice", "These are suggestions read by software. Check each one against the receipt before adding the line; nothing has been added to a claim.");
        return out;
    }

    private static void close(FilesService.Download d) { try { d.stream().close(); } catch (IOException ignored) { /* nothing to do */ } }

    private static Document asDoc(ReceiptParser.Suggestion s) {
        return new Document("amount", f(s.amount().value() == null ? null : s.amount().value().toPlainString(), s.amount().confidence(), s.amount().note()))
                .append("currency", f(s.currency().value(), s.currency().confidence(), s.currency().note()))
                .append("date", f(s.date().value() == null ? null : s.date().value().toString(), s.date().confidence(), s.date().note()))
                .append("merchant", f(s.merchant().value(), s.merchant().confidence(), s.merchant().note()));
    }

    private static Document f(String v, String conf, String note) { return new Document("value", v).append("confidence", conf).append("note", note); }

    /** For a line added from a reading: which of the suggested fields the person changed, so the correction is on record. Null if the reading isn't theirs or isn't for this receipt. */
    Document correctionRecord(OpsContext.Ctx c, String readId, String fileId, BigDecimal enteredAmount, String enteredCurrency, String enteredDate, String enteredMerchant) {
        Document r = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(readId).and("readBy").is(c.email()).and("fileId").is(fileId)), Document.class, READS);
        if (r == null) throw OpsException.invalid("READING_NOT_FOUND", "That reading isn't yours or isn't of this receipt.");
        Document s = r.get("suggestion", Document.class);
        List<String> changed = new ArrayList<>();
        BigDecimal sa = s.get("amount", Document.class).getString("value") == null ? null : new BigDecimal(s.get("amount", Document.class).getString("value"));
        if (sa == null || enteredAmount.compareTo(sa) != 0) changed.add("amount");
        String sc = s.get("currency", Document.class).getString("value");
        if (!Objects.equals(sc, enteredCurrency)) changed.add("currency");
        if (!Objects.equals(s.get("date", Document.class).getString("value"), enteredDate)) changed.add("date");
        String sm = s.get("merchant", Document.class).getString("value");
        if (sm == null || !sm.trim().equalsIgnoreCase(enteredMerchant == null ? "" : enteredMerchant.trim())) changed.add("merchant");
        return new Document("readId", readId).append("method", r.getString("method")).append("corrected", changed).append("needsReview", r.getBoolean("needsReview", true));
    }
}
