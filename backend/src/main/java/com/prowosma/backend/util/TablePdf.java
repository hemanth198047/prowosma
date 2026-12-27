package com.prowosma.backend.util;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * A plain table as a PDF: a title, notes under it, a header row repeated on every page, and rows cut to fit their column. Built-in fonts only, so characters
 * outside Latin-1 print as "?". Landscape when there are more than five columns. Not signed.
 */
public final class TablePdf {
    private TablePdf() {}

    static String latin(String s) { StringBuilder b = new StringBuilder(); for (char ch : (s == null ? "" : s).toCharArray()) b.append(ch >= 32 && ch <= 255 ? ch : '?'); return b.toString(); }

    public static byte[] build(String title, List<String> notes, List<String> columns, List<List<String>> rows) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font reg = new PDType1Font(Standard14Fonts.FontName.HELVETICA), bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDRectangle size = columns.size() > 5 ? new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth()) : PDRectangle.A4;
            float margin = 40, width = size.getWidth() - 2 * margin, top = size.getHeight() - margin;
            int n = Math.max(1, columns.size());
            float cw = width / n;
            PDPage page = new PDPage(size); doc.addPage(page);
            PDPageContentStream cs = new PDPageContentStream(doc, page);
            float y = top;
            y = text(cs, bold, 15, margin, y, latin(title)) - 2;
            for (String note : notes) y = text(cs, reg, 9, margin, y, latin(note));
            y -= 6;
            y = row(cs, bold, 9, margin, cw, y, columns);
            for (List<String> r : rows) {
                if (y < margin + 14) {
                    cs.close(); page = new PDPage(size); doc.addPage(page); cs = new PDPageContentStream(doc, page); y = top;
                    y = row(cs, bold, 9, margin, cw, y, columns);
                }
                y = row(cs, reg, 9, margin, cw, y, r);
            }
            cs.close(); doc.save(out); return out.toByteArray();
        } catch (IOException e) { throw new IllegalStateException("Could not build the PDF", e); }
    }

    private static float text(PDPageContentStream cs, PDType1Font f, float size, float x, float y, String t) throws IOException {
        float maxW = 760; while (f.getStringWidth(t) / 1000 * size > maxW && t.length() > 1) t = t.substring(0, t.length() - 1);
        cs.beginText(); cs.setFont(f, size); cs.newLineAtOffset(x, y - size); cs.showText(t); cs.endText(); return y - size - 4;
    }

    private static float row(PDPageContentStream cs, PDType1Font f, float size, float margin, float cw, float y, List<String> cells) throws IOException {
        for (int i = 0; i < cells.size(); i++) {
            String t = latin(cells.get(i));
            while (f.getStringWidth(t) / 1000 * size > cw - 6 && t.length() > 1) t = t.substring(0, t.length() - 1);
            cs.beginText(); cs.setFont(f, size); cs.newLineAtOffset(margin + i * cw, y - size); cs.showText(t); cs.endText();
        }
        return y - size - 4;
    }
}
