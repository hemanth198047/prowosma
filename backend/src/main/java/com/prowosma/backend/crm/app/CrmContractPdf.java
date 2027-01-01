package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.model.CrmContractDoc;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * A contract's current wording as a PDF with its status and signature record. It prints what is stored and claims no certification:
 * the footer states the assurance level. Built-in fonts, so characters outside Latin-1 become "?".
 */
@Component
public class CrmContractPdf {
    private static final float MARGIN = 54, LEAD = 14;

    public byte[] render(CrmContractDoc d) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA), bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            Cursor c = new Cursor(doc, regular);
            CrmContractDoc.Ver v = d.getVersions().get(d.getVersions().size() - 1);
            c.line(nz(d.getNumber()) + "  " + nz(d.getTitle()), bold, 16);
            c.line("Status: " + nz(d.getStatus()) + "    Version " + v.getN() + "    Fingerprint " + nz(v.getHash()).substring(0, Math.min(16, nz(v.getHash()).length())), regular, 9);
            c.gap();
            for (String para : nz(v.getBody()).split("\\R")) { if (para.isBlank()) c.gap(); else c.wrapped(para, regular); }
            c.gap();
            c.line("Signatures", bold, 12);
            if (d.getSigners().isEmpty()) c.line("Not sent for signature yet.", regular, 10);
            for (CrmContractDoc.Signer s : d.getSigners()) {
                c.line(nz(s.getName()) + " <" + nz(s.getEmail()) + ">  " + nz(s.getStatus()) + (s.getAt() == null ? "" : "  at " + s.getAt()), regular, 10);
            }
            c.gap();
            String assurance = d.getProviderId() == null ? CrmContractDocs.ASSURANCE : "PROVIDER_" + d.getProviderId();
            c.wrapped("Assurance: " + assurance + ". " + (d.getProviderId() == null || "TEST".equals(d.getProviderId())
                    ? "This is a basic electronic record (typed name, consent, time, network address). It is not a certificate-backed signature." : ""), regular);
            c.close();
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) { throw new IllegalStateException("Could not build the contract PDF", e); }
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static final class Cursor {
        final PDDocument doc; final PDType1Font regular; PDPageContentStream cs; float y;
        Cursor(PDDocument doc, PDType1Font regular) throws IOException { this.doc = doc; this.regular = regular; fresh(); }
        void fresh() throws IOException {
            if (cs != null) cs.close();
            PDPage page = new PDPage(PDRectangle.A4); doc.addPage(page);
            cs = new PDPageContentStream(doc, page); y = page.getMediaBox().getHeight() - MARGIN;
        }
        void close() throws IOException { cs.close(); }
        static String safe(PDType1Font f, String s) {
            StringBuilder b = new StringBuilder();
            for (char ch : s.toCharArray()) { if (ch == '\t') { b.append(' '); continue; } try { f.encode(String.valueOf(ch)); b.append(ch); } catch (Exception e) { b.append('?'); } }
            return b.toString();
        }
        float width(String s, PDType1Font f, float size) throws IOException { return f.getStringWidth(safe(f, s)) / 1000 * size; }
        void line(String s, PDType1Font f, float size) throws IOException {
            if (y < MARGIN + LEAD) fresh();
            cs.beginText(); cs.setFont(f, size); cs.newLineAtOffset(MARGIN, y); cs.showText(safe(f, s)); cs.endText(); y -= Math.max(LEAD, size + 4);
        }
        void gap() { y -= LEAD / 2; }
        void wrapped(String s, PDType1Font f) throws IOException {
            float max = PDRectangle.A4.getWidth() - 2 * MARGIN; StringBuilder cur = new StringBuilder();
            for (String w : s.split(" ")) {
                String t = cur.length() == 0 ? w : cur + " " + w;
                if (width(t, f, 10) > max && cur.length() > 0) { line(cur.toString(), f, 10); cur = new StringBuilder(w); } else cur = new StringBuilder(t);
            }
            if (cur.length() > 0) line(cur.toString(), f, 10);
        }
    }
}
