package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.model.CrmQuote;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;

/**
 * A quote as a PDF, for the person to download and send. It prints exactly what the server stored (the amounts were worked out on the server
 * when the quote was saved), makes no signature or legal claim, and is not e-mailed from here. Built-in fonts only, so characters outside
 * Latin-1 (for example the rupee sign) are replaced with "?" rather than failing; amounts show the currency code instead of a symbol.
 */
@Component
public class CrmQuotePdf {
    private static final float MARGIN = 48, LEAD = 15;

    public byte[] render(CrmQuote q, String companyName) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA), bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            Page p = new Page(doc, regular, bold);
            p.line("Quote " + nz(q.getNumber()), bold, 18);
            if (q.getTitle() != null) p.line(q.getTitle(), regular, 12);
            if (companyName != null) p.line("For: " + companyName, regular, 11);
            p.line("Status: " + nz(q.getStatus()) + (q.getValidUntil() == null ? "" : "    Valid until: " + q.getValidUntil()), regular, 10);
            p.gap();
            p.row(bold, "Description", "Qty", "Unit price", "Disc %", "Tax %", "Amount");
            String cur = nz(q.getCurrency());
            for (CrmQuote.Line l : q.getLines()) {
                BigDecimal net = l.getNetAmount() == null ? BigDecimal.ZERO : l.getNetAmount();
                p.row(regular, nz(l.getDescription()), plain(l.getQuantity()), money(l.getUnitPrice()), plain(l.getDiscountPct()), plain(l.getTaxPct()), money(net));
            }
            p.gap();
            p.right("Subtotal (" + cur + "): " + money(q.getSubtotal()), regular);
            if (q.getDiscountTotal() != null && q.getDiscountTotal().signum() > 0) p.right("Discount (" + cur + "): " + money(q.getDiscountTotal()), regular);
            p.right("Tax (" + cur + "): " + money(q.getTaxTotal()), regular);
            p.right("Total (" + cur + "): " + money(q.getTotal()), bold);
            if (q.getTerms() != null && !q.getTerms().isBlank()) { p.gap(); p.line("Terms", bold, 11); for (String t : q.getTerms().split("\\R")) p.wrapped(t, regular); }
            if (q.getNotes() != null && !q.getNotes().isBlank()) { p.gap(); p.line("Notes", bold, 11); for (String t : q.getNotes().split("\\R")) p.wrapped(t, regular); }
            p.close();
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) { throw new IllegalStateException("Could not build the quote PDF", e); }
    }

    private static String nz(String s) { return s == null ? "" : s; }
    private static String plain(BigDecimal v) { return v == null ? "" : v.stripTrailingZeros().toPlainString(); }
    private static String money(BigDecimal v) { return v == null ? "" : v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(); }

    /** A page cursor that starts a new page when it runs out of room. */
    private static final class Page {
        final PDDocument doc; final PDType1Font regular, bold; PDPageContentStream cs; float y;
        Page(PDDocument doc, PDType1Font regular, PDType1Font bold) throws IOException { this.doc = doc; this.regular = regular; this.bold = bold; fresh(); }
        void fresh() throws IOException {
            if (cs != null) cs.close();
            PDPage page = new PDPage(PDRectangle.A4); doc.addPage(page);
            cs = new PDPageContentStream(doc, page); y = page.getMediaBox().getHeight() - MARGIN;
        }
        void room() throws IOException { if (y < MARGIN + LEAD) fresh(); }
        static String safe(PDType1Font f, String s) {
            StringBuilder b = new StringBuilder();
            for (char c : s.toCharArray()) {
                if (c == '\t') { b.append(' '); continue; }
                try { f.encode(String.valueOf(c)); b.append(c); } catch (Exception e) { b.append('?'); }
            }
            return b.toString();
        }
        void text(String s, PDType1Font f, float size, float x) throws IOException {
            cs.beginText(); cs.setFont(f, size); cs.newLineAtOffset(x, y); cs.showText(safe(f, s)); cs.endText();
        }
        float width(String s, PDType1Font f, float size) throws IOException { return f.getStringWidth(safe(f, s)) / 1000 * size; }
        void line(String s, PDType1Font f, float size) throws IOException { room(); text(s, f, size, MARGIN); y -= Math.max(LEAD, size + 4); }
        void gap() { y -= LEAD / 2; }
        void right(String s, PDType1Font f) throws IOException { room(); text(s, f, 11, PDRectangle.A4.getWidth() - MARGIN - width(s, f, 11)); y -= LEAD; }
        void wrapped(String s, PDType1Font f) throws IOException {
            float max = PDRectangle.A4.getWidth() - 2 * MARGIN; StringBuilder cur = new StringBuilder();
            for (String w : s.split(" ")) {
                String tryLine = cur.length() == 0 ? w : cur + " " + w;
                if (width(tryLine, f, 10) > max && cur.length() > 0) { line(cur.toString(), f, 10); cur = new StringBuilder(w); } else { cur = new StringBuilder(tryLine); }
            }
            if (cur.length() > 0) line(cur.toString(), f, 10);
        }
        void row(PDType1Font f, String desc, String qty, String unit, String disc, String tax, String amount) throws IOException {
            room();
            float w = PDRectangle.A4.getWidth() - 2 * MARGIN, d = Math.max(1, w * 0.38f);
            String shown = desc; while (shown.length() > 3 && width(shown, f, 10) > d - 6) shown = shown.substring(0, shown.length() - 1);
            if (!shown.equals(desc)) shown = shown.substring(0, Math.max(0, shown.length() - 1)) + "...";
            text(shown, f, 10, MARGIN);
            float[] xs = {MARGIN + w * 0.42f, MARGIN + w * 0.54f, MARGIN + w * 0.70f, MARGIN + w * 0.80f};
            text(qty, f, 10, xs[0]); text(unit, f, 10, xs[1]); text(disc, f, 10, xs[2]); text(tax, f, 10, xs[3]);
            text(amount, f, 10, MARGIN + w - width(amount, f, 10));
            y -= LEAD;
        }
        void close() throws IOException { cs.close(); }
    }
}
