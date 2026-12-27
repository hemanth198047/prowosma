package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.AccException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * The financial statements as a downloadable Excel workbook or PDF. Both are printed from the same report the screen shows (read by the same
 * code, with the same access check), so a file can never disagree with the screen. Excel cells hold real numbers; text that starts like a formula
 * is stored as text. PDFs use built-in fonts: characters outside Latin-1 print as "?". Nothing is signed or stored.
 */
@Component
public class AccExport {
    public record Line(String kind, List<Object> cells) {}   // kind: HEAD, ROW, TOTAL, NOTE
    public record Sheet(String title, String subtitle, List<String> columns, List<Line> lines) {}
    public record File(String filename, String contentType, byte[] bytes) {}

    private final AccReports reports;

    public AccExport(AccReports reports) { this.reports = reports; }

    public File export(AccContext.Ctx c, String report, String format, String from, String to, String asOf) {
        Sheet s = switch (report == null ? "" : report) {
            case "trial-balance" -> trialBalance(reports.trialBalance(c, asOf, false));
            case "profit-and-loss" -> profitAndLoss(reports.profitAndLoss(c, from, to));
            case "balance-sheet" -> balanceSheet(reports.balanceSheet(c, asOf));
            case "cash-flow" -> cashFlow(reports.cashFlow(c, from, to));
            default -> throw AccException.invalid("REPORT", "Choose trial-balance, profit-and-loss, balance-sheet or cash-flow.");
        };
        String base = report + "-" + (to != null && !to.isBlank() ? to : asOf != null && !asOf.isBlank() ? asOf : java.time.LocalDate.now().toString());
        if ("xlsx".equals(format)) return new File(base + ".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx(s));
        if ("pdf".equals(format)) return new File(base + ".pdf", "application/pdf", pdf(s));
        throw AccException.invalid("FORMAT", "Choose xlsx or pdf.");
    }

    // ───────── statements as sheets ─────────
    static Line head(String t, int cols) { List<Object> c = new ArrayList<>(); c.add(t); for (int i = 1; i < cols; i++) c.add(""); return new Line("HEAD", c); }
    static Line row(Object... c) { return new Line("ROW", List.of(c)); }
    static Line total(Object... c) { return new Line("TOTAL", List.of(c)); }

    Sheet trialBalance(AccReports.TrialBalance t) {
        List<Line> l = new ArrayList<>();
        for (AccReports.TbRow r : t.rows()) l.add(row(r.code(), r.name(), r.debit(), r.credit()));
        l.add(total("", "Total", t.totalDebit(), t.totalCredit()));
        l.add(new Line("NOTE", List.of(t.balanced() ? "Debits equal credits." : "Debits do not equal credits. Please report this.")));
        return new Sheet("Trial balance", "As of " + t.asOf() + " (" + t.currency() + ")", List.of("Code", "Account", "Debit", "Credit"), l);
    }

    private void section(List<Line> l, String title, AccReports.Section s) {
        l.add(head(title, 3));
        for (AccReports.StmtRow r : s.rows()) l.add(row(r.code(), r.name(), r.amount()));
        l.add(total("", "Total " + title.toLowerCase(), s.total()));
    }

    Sheet profitAndLoss(AccReports.ProfitAndLoss p) {
        List<Line> l = new ArrayList<>();
        section(l, "Income", p.income()); section(l, "Expenses", p.expense());
        l.add(total("", "Net profit", p.netProfit()));
        return new Sheet("Profit and loss", p.from() + " to " + p.to() + " (" + p.currency() + ")", List.of("Code", "Account", "Amount"), l);
    }

    Sheet balanceSheet(AccReports.BalanceSheet b) {
        List<Line> l = new ArrayList<>();
        section(l, "Assets", b.assets()); section(l, "Liabilities", b.liabilities()); section(l, "Equity", b.equity());
        l.add(row("", "Earnings to date", b.earnings()));
        l.add(total("", "Total liabilities and equity", b.totalLiabilitiesAndEquity()));
        l.add(new Line("NOTE", List.of(b.balanced() ? "Assets equal liabilities plus equity." : "Assets do not equal liabilities plus equity. Please report this.")));
        return new Sheet("Balance sheet", "As of " + b.asOf() + " (" + b.currency() + ")", List.of("Code", "Account", "Amount"), l);
    }

    Sheet cashFlow(AccReports.CashFlow f) {
        List<Line> l = new ArrayList<>();
        l.add(total("", "Opening cash", f.opening()));
        for (AccReports.CashSection s : f.sections()) {
            l.add(head(s.title(), 3));
            for (AccReports.CashRow r : s.rows()) l.add(row(r.code(), r.name(), r.amount()));
            l.add(total("", "Net cash from " + s.title().toLowerCase(), s.total()));
        }
        l.add(total("", "Net change in cash", f.netChange())); l.add(total("", "Closing cash", f.closing()));
        l.add(new Line("NOTE", List.of(f.reconciled() ? "Opening cash plus the net change equals closing cash." : "Opening cash plus the net change does not equal closing cash. Please report this.")));
        return new Sheet("Cash flow statement", f.from() + " to " + f.to() + " (" + f.currency() + ")", List.of("Code", "Account", "Amount"), l);
    }

    // ───────── Excel ─────────
    static String safe(String s) { return s != null && !s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0 ? "'" + s : s; }

    byte[] xlsx(Sheet s) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet ws = wb.createSheet(s.title());
            Font bold = wb.createFont(); bold.setBold(true);
            CellStyle b = wb.createCellStyle(); b.setFont(bold);
            CellStyle num = wb.createCellStyle(); num.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            CellStyle numBold = wb.createCellStyle(); numBold.setDataFormat(num.getDataFormat()); numBold.setFont(bold);
            int r = 0;
            Row t = ws.createRow(r++); t.createCell(0).setCellValue(s.title()); t.getCell(0).setCellStyle(b);
            ws.createRow(r++).createCell(0).setCellValue(safe(s.subtitle())); r++;
            Row h = ws.createRow(r++); for (int i = 0; i < s.columns().size(); i++) { Cell c = h.createCell(i); c.setCellValue(s.columns().get(i)); c.setCellStyle(b); }
            for (Line ln : s.lines()) {
                Row row = ws.createRow(r++); boolean strong = !"ROW".equals(ln.kind());
                for (int i = 0; i < ln.cells().size(); i++) {
                    Object v = ln.cells().get(i); Cell c = row.createCell(i);
                    if (v instanceof BigDecimal d) { c.setCellValue(d.doubleValue()); c.setCellStyle(strong ? numBold : num); }
                    else { c.setCellValue(safe(String.valueOf(v))); if (strong) c.setCellStyle(b); }
                }
            }
            for (int i = 0; i < s.columns().size(); i++) ws.autoSizeColumn(i);
            wb.write(out); return out.toByteArray();
        } catch (IOException e) { throw new IllegalStateException("Could not build the workbook", e); }
    }

    // ───────── PDF ─────────
    static String latin(String s) { StringBuilder b = new StringBuilder(); for (char ch : (s == null ? "" : s).toCharArray()) b.append(ch >= 32 && ch <= 255 ? ch : '?'); return b.toString(); }
    static String fmt(Object v) { return v instanceof BigDecimal d ? String.format("%,.2f", d) : latin(String.valueOf(v)); }

    byte[] pdf(Sheet s) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font reg = new PDType1Font(Standard14Fonts.FontName.HELVETICA), bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            float margin = 48, width = PDRectangle.A4.getWidth() - 2 * margin, top = PDRectangle.A4.getHeight() - margin, lead = 14;
            int n = s.columns().size();
            float[] x = new float[n], w = new float[n];
            float numW = 90; w[n - 1] = numW; for (int i = 1; i < n - 1; i++) w[i] = i == 1 ? 0 : numW;
            float codeW = n >= 3 && "Code".equals(s.columns().get(0)) ? 60 : 0;
            // columns: Code | Account | numbers...
            int numbers = n - 2; float acct = width - codeW - numbers * numW;
            float cur = margin; for (int i = 0; i < n; i++) { x[i] = cur; float cw = i == 0 ? codeW : i == 1 ? acct : numW; w[i] = cw; cur += cw; }
            PDPage page = new PDPage(PDRectangle.A4); doc.addPage(page);
            PDPageContentStream cs = new PDPageContentStream(doc, page);
            float y = top;
            y = text(cs, bold, 16, margin, y, latin(s.title())) - 4;
            y = text(cs, reg, 10, margin, y, latin(s.subtitle())) - 8;
            y = tableRow(cs, bold, 9, x, w, y, s.columns().stream().map(c -> (Object) c).toList()) - 2;
            for (Line ln : s.lines()) {
                if (y < margin + 2 * lead) { cs.close(); page = new PDPage(PDRectangle.A4); doc.addPage(page); cs = new PDPageContentStream(doc, page); y = top; y = tableRow(cs, bold, 9, x, w, y, s.columns().stream().map(c -> (Object) c).toList()) - 2; }
                if ("NOTE".equals(ln.kind())) { y = text(cs, reg, 9, margin, y - 4, latin(String.valueOf(ln.cells().get(0)))); continue; }
                y = tableRow(cs, "ROW".equals(ln.kind()) ? reg : bold, 9, x, w, y, ln.cells());
            }
            cs.close(); doc.save(out); return out.toByteArray();
        } catch (IOException e) { throw new IllegalStateException("Could not build the PDF", e); }
    }

    private static float text(PDPageContentStream cs, PDType1Font f, float size, float x, float y, String t) throws IOException {
        cs.beginText(); cs.setFont(f, size); cs.newLineAtOffset(x, y - size); cs.showText(t); cs.endText(); return y - size - 4;
    }

    private static float tableRow(PDPageContentStream cs, PDType1Font f, float size, float[] x, float[] w, float y, List<Object> cells) throws IOException {
        for (int i = 0; i < cells.size() && i < x.length; i++) {
            Object v = cells.get(i); String t = fmt(v);
            float tw = f.getStringWidth(t) / 1000 * size;
            while (tw > w[i] - 4 && t.length() > 1) { t = t.substring(0, t.length() - 1); tw = f.getStringWidth(t) / 1000 * size; }
            float px = v instanceof BigDecimal ? x[i] + w[i] - 4 - tw : x[i];
            cs.beginText(); cs.setFont(f, size); cs.newLineAtOffset(px, y - size); cs.showText(t); cs.endText();
        }
        return y - size - 4;
    }
}
