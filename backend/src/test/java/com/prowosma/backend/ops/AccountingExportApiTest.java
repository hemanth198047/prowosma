package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** ACC-012: the statements as Excel and PDF files that match the reports. */
class AccountingExportApiTest extends OpsApiTestBase {
    static final String ACC = "/api/accounting";
    Map<String, String> ids = new HashMap<>();

    @BeforeEach void setup() throws Exception {
        for (String c : new String[]{"acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts"}) mongoTemplate.remove(new Query(), c);
        ids.clear();
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2025\",\"startDate\":\"2025-01-01\",\"endDate\":\"2025-12-31\"}", 201);
        owner(post(ACC + "/journals"), "{\"date\":\"2025-01-10\",\"memo\":\"t\",\"idempotencyKey\":\"e1\",\"lines\":[{\"accountId\":\"" + ids.get("1120") + "\",\"debit\":1234.50},{\"accountId\":\"" + ids.get("4100") + "\",\"credit\":1234.50}]}", 201);
        owner(post(ACC + "/journals"), "{\"date\":\"2025-01-12\",\"memo\":\"t\",\"idempotencyKey\":\"e2\",\"lines\":[{\"accountId\":\"" + ids.get("5300") + "\",\"debit\":200.25},{\"accountId\":\"" + ids.get("1120") + "\",\"credit\":200.25}]}", 201);
    }

    MvcResult file(String q, String token) throws Exception {
        return mvc.perform(get(ACC + "/reports/export?" + q).header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId)).andReturn();
    }

    @Test void profitAndLossComesOutAsAWorkbookWithRealNumbers() throws Exception {
        MvcResult r = file("report=profit-and-loss&format=xlsx&from=2025-01-01&to=2025-01-31", ownerToken());
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(r.getResponse().getHeader("Content-Disposition")).contains("profit-and-loss-2025-01-31.xlsx");
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(r.getResponse().getContentAsByteArray()))) {
            var ws = wb.getSheetAt(0);
            double net = Double.NaN, income = Double.NaN;
            for (var row : ws) {
                if (row.getCell(1) != null && row.getCell(1).getCellType() == CellType.STRING && row.getCell(2) != null && row.getCell(2).getCellType() == CellType.NUMERIC) {
                    if (row.getCell(1).getStringCellValue().equals("Net profit")) net = row.getCell(2).getNumericCellValue();
                    if (row.getCell(1).getStringCellValue().equals("Total income")) income = row.getCell(2).getNumericCellValue();
                }
            }
            assertThat(income).isEqualTo(1234.50); assertThat(net).isEqualTo(1034.25);
        }
    }

    @Test void trialBalanceAndBalanceSheetAndCashFlowAllExportAndAPdfCarriesTheFigures() throws Exception {
        for (String rep : new String[]{"trial-balance", "balance-sheet"}) assertThat(file("report=" + rep + "&format=xlsx&asOf=2025-01-31", ownerToken()).getResponse().getStatus()).isEqualTo(200);
        MvcResult pdf = file("report=trial-balance&format=pdf&asOf=2025-01-31", ownerToken());
        assertThat(pdf.getResponse().getContentType()).isEqualTo("application/pdf");
        try (var doc = Loader.loadPDF(pdf.getResponse().getContentAsByteArray())) {
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("Trial balance").contains("1,234.50").contains("200.25").contains("Debits equal credits");
        }
        // cash flow needs cash accounts chosen in Setup; without them the report itself refuses and so does the export
        assertThat(file("report=cash-flow&format=pdf&from=2025-01-01&to=2025-01-31", ownerToken()).getResponse().getStatus()).isEqualTo(409);
    }

    @Test void textThatLooksLikeAFormulaIsStoredAsText() throws Exception {
        ids.put("6999", owner(post(ACC + "/accounts"), "{\"code\":\"6999\",\"name\":\"=HYPERLINK(\\\"http://x\\\")\",\"rootType\":\"EXPENSE\",\"postable\":true}", 201).get("id").asText());
        owner(post(ACC + "/journals"), "{\"date\":\"2025-01-15\",\"memo\":\"t\",\"idempotencyKey\":\"e3\",\"lines\":[{\"accountId\":\"" + ids.get("1120") + "\",\"credit\":10},{\"accountId\":\"" + ids.get("6999") + "\",\"debit\":10}]}", 201);
        MvcResult r = file("report=profit-and-loss&format=xlsx&from=2025-01-01&to=2025-01-31", ownerToken());
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(r.getResponse().getContentAsByteArray()))) {
            boolean found = false;
            for (var row : wb.getSheetAt(0)) for (var c : row) if (c.getCellType() == CellType.STRING && c.getStringCellValue().contains("HYPERLINK")) { found = true; assertThat(c.getStringCellValue()).startsWith("'="); }
            assertThat(found).isTrue();
        }
    }

    @Test void badRequestsAndOutsidersAreRefused() throws Exception {
        assertThat(file("report=nope&format=pdf", ownerToken()).getResponse().getStatus()).isEqualTo(400);
        assertThat(file("report=trial-balance&format=docx", ownerToken()).getResponse().getStatus()).isEqualTo(400);
        assertThat(file("report=trial-balance&format=pdf", otherOwnerToken()).getResponse().getStatus()).isGreaterThanOrEqualTo(403);
    }
}
