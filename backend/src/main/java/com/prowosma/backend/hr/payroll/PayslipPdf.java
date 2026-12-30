package com.prowosma.backend.hr.payroll;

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
import java.util.Map;

/**
 * A payslip as a PDF. It prints exactly what the payslip view holds (every figure was worked out and stored when the run was calculated), so
 * the PDF can never disagree with the screen. Who may fetch it is decided by the same check as the on-screen payslip. It is not signed,
 * stamped or sent from here. Built-in fonts: characters outside Latin-1 become "?", and amounts carry the currency code instead of a symbol.
 */
@Component
public class PayslipPdf {
    private static final float MARGIN = 48, LEAD = 15;

    @SuppressWarnings("unchecked")
    public byte[] render(Map<String, Object> s) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA), bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            Cursor p = new Cursor(doc, regular, bold);
            String cur = str(s.get("currency"));
            boolean fin = "APPROVED".equals(s.get("runStatus")) || "POSTED".equals(s.get("runStatus"));
            if (!fin) p.line("DRAFT - NOT APPROVED. These figures can still change.", bold, 12);
            p.line("Payslip for " + str(s.get("month")), bold, 18);
            p.line(str(s.get("employee")) + (s.get("employeeNumber") == null ? "" : "  (" + s.get("employeeNumber") + ")"), regular, 12);
            if (s.get("calendarName") != null) p.line("Pay period " + str(s.get("periodStart")) + " to " + str(s.get("periodEnd")) + "  (" + str(s.get("calendarName")) + ")", regular, 10);
            p.line("Days in month " + str(s.get("daysInMonth")) + "   Employed " + str(s.get("employedDays")) + "   Unpaid leave " + plain(s.get("lopDays")) + "   Paid days " + plain(s.get("payableDays")), regular, 10);
            if (s.get("paymentDate") != null) p.line("Payment date: " + s.get("paymentDate"), regular, 10);
            List<Map<String, Object>> lines = (List<Map<String, Object>>) s.get("lines");
            p.gap(); p.line("Earnings", bold, 11);
            for (Map<String, Object> l : lines) if (!"DEDUCTION".equals(l.get("kind"))) p.row(regular, str(l.get("name")), money(l.get("amount")));
            p.gap(); p.line("Deductions", bold, 11);
            for (Map<String, Object> l : lines) if ("DEDUCTION".equals(l.get("kind"))) p.row(regular, str(l.get("name")), money(l.get("amount")));
            p.gap();
            p.row(regular, "Gross (" + cur + ")", money(s.get("gross")));
            p.row(regular, "Total deductions (" + cur + ")", money(s.get("totalDeductions")));
            p.row(bold, "Net pay (" + cur + ")", money(s.get("net")));
            List<Map<String, Object>> employer = (List<Map<String, Object>>) s.get("employerLines");
            if (employer != null && !employer.isEmpty()) {
                p.gap(); p.line("Employer contributions (paid by the employer, not taken from your pay)", bold, 10);
                for (Map<String, Object> l : employer) p.row(regular, str(l.get("name")), money(l.get("amount")));
            }
            p.gap(); p.line(fin ? "Computer-generated from the approved payroll run. It is not signed." : "Computer-generated from a payroll run that has not been approved. It is not signed.", regular, 9);
            p.close();
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) { throw new IllegalStateException("Could not build the payslip PDF", e); }
    }

    /** The settlement statement: the lines a final settlement adds to one month. Printed from what is stored; not signed. */
    @SuppressWarnings("unchecked")
    public byte[] renderSettlement(Map<String, Object> s) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA), bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            Cursor p = new Cursor(doc, regular, bold);
            String cur = str(s.get("currency"));
            if (Boolean.TRUE.equals(s.get("waitingForApproval"))) p.line("PARTLY WAITING FOR APPROVAL. Lines marked (waiting) are not paid until approved.", bold, 11);
            p.line("Full and final settlement statement", bold, 18);
            p.line(str(s.get("employee")) + (s.get("employeeNumber") == null ? "" : "  (" + s.get("employeeNumber") + ")"), regular, 12);
            p.line("Last working day: " + str(s.get("exitDate")) + "   Paid with the payroll of: " + str(s.get("targetMonth")), regular, 10);
            p.gap(); p.line("Payable to the employee", bold, 11);
            for (Map<String, Object> l : (List<Map<String, Object>>) s.get("earnings")) p.row(regular, str(l.get("name")) + (Boolean.TRUE.equals(l.get("pending")) ? " (waiting)" : "") + (l.get("note") == null ? "" : " - " + l.get("note")), money(l.get("amount")));
            p.gap(); p.line("Recovered from the employee", bold, 11);
            for (Map<String, Object> l : (List<Map<String, Object>>) s.get("deductions")) p.row(regular, str(l.get("name")) + (Boolean.TRUE.equals(l.get("pending")) ? " (waiting)" : "") + (l.get("note") == null ? "" : " - " + l.get("note")), money(l.get("amount")));
            p.gap();
            p.row(regular, "Total payable (" + cur + ")", money(s.get("totalEarnings")));
            p.row(regular, "Total recovered (" + cur + ")", money(s.get("totalDeductions")));
            p.row(bold, "Settlement net (" + cur + ")", money(s.get("net")));
            p.gap(); p.line("Salary up to the last working day is on the normal payslip for that month and is not repeated here.", regular, 9);
            p.line(str(s.get("wording")), regular, 9);
            p.line("Computer-generated from the stored settlement. It is not signed and does not ask the employee to give up any right.", regular, 9);
            if (s.get("acknowledgedAt") != null) p.line("Receipt recorded on " + str(s.get("acknowledgedAt")) + " by " + str(s.get("acknowledgedBy")) + (Boolean.TRUE.equals(s.get("acknowledgedByEmployee")) ? " (recorded by the employee from their own sign-in" : " (recorded by a payroll administrator on the employee's behalf, not by the employee") + "; a record of receipt, not an electronic signature).", regular, 9);
            p.close();
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) { throw new IllegalStateException("Could not build the settlement PDF", e); }
    }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }
    private static String plain(Object o) { return o instanceof BigDecimal b ? b.stripTrailingZeros().toPlainString() : str(o); }
    /** The stored amount exactly as the screen shows it; the payroll run already rounded it for the currency. */
    private static String money(Object o) { return o instanceof BigDecimal b ? b.toPlainString() : str(o); }

    private static final class Cursor {
        final PDDocument doc; final PDType1Font regular, bold; PDPageContentStream cs; float y;
        Cursor(PDDocument doc, PDType1Font regular, PDType1Font bold) throws IOException { this.doc = doc; this.regular = regular; this.bold = bold; fresh(); }
        void fresh() throws IOException {
            if (cs != null) cs.close();
            PDPage page = new PDPage(PDRectangle.A4); doc.addPage(page);
            cs = new PDPageContentStream(doc, page); y = page.getMediaBox().getHeight() - MARGIN;
        }
        static String safe(PDType1Font f, String s) {
            StringBuilder b = new StringBuilder();
            for (char c : s.toCharArray()) {
                if (c == '\t') { b.append(' '); continue; }
                try { f.encode(String.valueOf(c)); b.append(c); } catch (Exception e) { b.append('?'); }
            }
            return b.toString();
        }
        void text(String s, PDType1Font f, float size, float x) throws IOException { cs.beginText(); cs.setFont(f, size); cs.newLineAtOffset(x, y); cs.showText(safe(f, s)); cs.endText(); }
        float width(String s, PDType1Font f, float size) throws IOException { return f.getStringWidth(safe(f, s)) / 1000 * size; }
        void room() throws IOException { if (y < MARGIN + LEAD) fresh(); }
        void line(String s, PDType1Font f, float size) throws IOException { room(); text(s, f, size, MARGIN); y -= Math.max(LEAD, size + 4); }
        void gap() { y -= LEAD / 2; }
        void row(PDType1Font f, String label, String amount) throws IOException {
            room();
            float right = PDRectangle.A4.getWidth() - MARGIN;
            String shown = label; while (shown.length() > 3 && width(shown, f, 10) > right - MARGIN - 110) shown = shown.substring(0, shown.length() - 1);
            text(shown, f, 10, MARGIN); text(amount, f, 10, right - width(amount, f, 10));
            y -= LEAD;
        }
        void close() throws IOException { cs.close(); }
    }
}
