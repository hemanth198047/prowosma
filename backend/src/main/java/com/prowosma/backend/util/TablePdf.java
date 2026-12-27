package com.prowosma.backend.util;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * A plain table as a PDF: a title, notes under it, a header row repeated on every page, and every cell wrapped onto as many lines as it needs. Nothing is cut off:
 * a long text goes onto more lines and a number is never shortened (a word wider than its column is split across lines, whole). Column widths follow what the
 * column holds. Built-in fonts only, so any character they cannot print comes out as "?". Landscape when there are more than five columns. Not signed.
 */
public final class TablePdf {
    private TablePdf() {}
    private static final float SIZE = 9, LEAD = 11.5f;

    /** Only characters the built-in font can encode; everything else (controls, other scripts) prints as "?". */
    static String latin(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : (s == null ? "" : s).toCharArray()) b.append((ch >= 32 && ch <= 126) || (ch >= 161 && ch <= 255) || ch == 160 ? (ch == 160 ? ' ' : ch) : '?');
        return b.toString();
    }

    public static byte[] build(String title, List<String> notes, List<String> columns, List<List<String>> rows) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font reg = new PDType1Font(Standard14Fonts.FontName.HELVETICA), bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDRectangle size = columns.size() > 5 ? new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth()) : PDRectangle.A4;
            float margin = 40, width = size.getWidth() - 2 * margin, top = size.getHeight() - margin;
            int n = Math.max(1, columns.size());
            // widths follow the longest content of each column (between 8 and 40 characters' worth), then are scaled to the page
            float[] weight = new float[n]; float total = 0;
            for (int i = 0; i < n; i++) {
                int longest = columns.size() > i ? columns.get(i).length() : 0;
                for (List<String> r : rows) if (i < r.size() && r.get(i) != null) longest = Math.max(longest, r.get(i).length());
                weight[i] = Math.max(8, Math.min(40, longest)); total += weight[i];
            }
            float[] x = new float[n], w = new float[n]; float cur = margin;
            for (int i = 0; i < n; i++) { w[i] = width * weight[i] / total; x[i] = cur; cur += w[i]; }

            PDPage page = new PDPage(size); doc.addPage(page);
            PDPageContentStream cs = new PDPageContentStream(doc, page);
            float y = top;
            cs.beginText(); cs.setFont(bold, 15); cs.newLineAtOffset(margin, y - 15); cs.showText(fit(latin(title), bold, 15, width)); cs.endText(); y -= 22;
            for (String note : notes) for (String line : wrap(latin(note), reg, SIZE, width)) { cs.beginText(); cs.setFont(reg, SIZE); cs.newLineAtOffset(margin, y - SIZE); cs.showText(line); cs.endText(); y -= LEAD; }
            y -= 6;
            y = row(cs, bold, x, w, y, columns);
            for (List<String> r : rows) {
                int lines = lineCount(reg, w, r);
                if (y - lines * LEAD < margin) {
                    cs.close(); page = new PDPage(size); doc.addPage(page); cs = new PDPageContentStream(doc, page); y = top;
                    y = row(cs, bold, x, w, y, columns);
                }
                y = row(cs, reg, x, w, y, r);
            }
            cs.close(); doc.save(out); return out.toByteArray();
        } catch (IOException e) { throw new IllegalStateException("Could not build the PDF", e); }
    }

    private static String fit(String t, PDType1Font f, float size, float maxW) throws IOException { while (f.getStringWidth(t) / 1000 * size > maxW && t.length() > 1) t = t.substring(0, t.length() - 1); return t; }

    private static int lineCount(PDType1Font f, float[] w, List<String> cells) throws IOException {
        int max = 1; for (int i = 0; i < cells.size() && i < w.length; i++) max = Math.max(max, wrap(latin(cells.get(i)), f, SIZE, w[i] - 6).size());
        return max;
    }

    private static float row(PDPageContentStream cs, PDType1Font f, float[] x, float[] w, float y, List<String> cells) throws IOException {
        int lines = 1;
        for (int i = 0; i < cells.size() && i < x.length; i++) {
            List<String> ls = wrap(latin(cells.get(i)), f, SIZE, w[i] - 6); lines = Math.max(lines, ls.size());
            float yy = y;
            for (String l : ls) { cs.beginText(); cs.setFont(f, SIZE); cs.newLineAtOffset(x[i], yy - SIZE); cs.showText(l); cs.endText(); yy -= LEAD; }
        }
        return y - lines * LEAD;
    }

    /** Breaks text at spaces to fit the width; a single word wider than the width is split into pieces, all of it kept. */
    static List<String> wrap(String text, PDType1Font f, float size, float maxW) throws IOException {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ", -1)) {
            String w = word;
            while (width(f, w, size) > maxW && w.length() > 1) {                 // too long for a line of its own: split it, keep every character
                if (line.length() > 0) { lines.add(line.toString()); line.setLength(0); }
                int k = w.length(); while (k > 1 && width(f, w.substring(0, k), size) > maxW) k--;
                lines.add(w.substring(0, k)); w = w.substring(k);
            }
            String trial = line.length() == 0 ? w : line + " " + w;
            if (width(f, trial, size) <= maxW || line.length() == 0) { line.setLength(0); line.append(trial); }
            else { lines.add(line.toString()); line.setLength(0); line.append(w); }
        }
        lines.add(line.toString());
        return lines;
    }

    private static float width(PDType1Font f, String s, float size) throws IOException { return f.getStringWidth(s) / 1000 * size; }
}
