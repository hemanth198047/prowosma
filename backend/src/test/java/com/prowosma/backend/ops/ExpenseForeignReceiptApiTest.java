package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.files.FileText;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.mock.web.MockMultipartFile;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** EXP-010: claim lines in another currency with a dated, sourced rate; receipt reading with confidence and correction records; trip booking links. */
class ExpenseForeignReceiptApiTest extends OpsApiTestBase {
    static final String ACC = "/api/accounting", E = "/api/expense";
    @Autowired FileText fileText;
    Map<String, String> ids = new HashMap<>();
    final String today = LocalDate.now().toString();

    @BeforeEach
    void clean() throws Exception {
        for (String c : new String[]{"exp_claims", "exp_policy", "exp_advances", "exp_counters", "exp_trips", "exp_receipt_reads", "file_items", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_exchange_rates", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts", "acc_idempotency"})
            mongoTemplate.remove(new Query(), c);
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        int y = LocalDate.now().getYear();
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY " + y + "\",\"startDate\":\"" + y + "-01-01\",\"endDate\":\"" + y + "-12-31\"}", 201);
        owner(put(E + "/policy"), "{\"currency\":\"INR\",\"categories\":[{\"code\":\"TRAVEL\",\"name\":\"Travel\"}]}", 200);
        owner(post(ACC + "/exchange-rates"), "{\"currency\":\"USD\",\"date\":\"" + today + "\",\"rate\":83.5,\"source\":\"RBI reference rate\"}", 201);
    }

    String claim() throws Exception { return member(post(E + "/claims"), "{\"title\":\"Trip\"}", 201).get("id").asText(); }
    String line(String body) { return "{\"date\":\"" + today + "\",\"categoryCode\":\"TRAVEL\",\"merchant\":\"Hotel " + System.nanoTime() + "\"," + body + "}"; }
    JsonNode lastLine(JsonNode claim) { return claim.get("lines").get(claim.get("lines").size() - 1); }

    // ───────── foreign currency ─────────
    @Test void aForeignLineUsesAccountingsDatedRateAndKeepsTheOriginal() throws Exception {
        String id = claim();
        JsonNode l = lastLine(member(post(E + "/claims/" + id + "/lines"), line("\"amount\":\"100.00\",\"currency\":\"usd\""), 200));
        assertThat(l.get("amount").decimalValue()).isEqualByComparingTo("8350.00");
        assertThat(l.get("originalAmount").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(l.get("originalCurrency").asText()).isEqualTo("USD");
        assertThat(l.get("rate").decimalValue()).isEqualByComparingTo("83.5");
        assertThat(l.get("rateDate").asText()).isEqualTo(today);
        assertThat(l.get("rateSource").asText()).isEqualTo("RBI reference rate");
        assertThat(l.get("rateFrom").asText()).isEqualTo("ACCOUNTING_TABLE");
        JsonNode submitted = member(post(E + "/claims/" + id + "/submit"), null, 200);
        submitted.get("flags").forEach(f -> assertThat(f.get("code").asText()).as("only the receipt rule may fire").isEqualTo("RECEIPT_MISSING"));
        assertThat(submitted.get("total").decimalValue()).isEqualByComparingTo("8350.00");
        admin(post(E + "/claims/" + id + "/approve"), "{}", 200);
        assertThat(member(get(E + "/claims/" + id), null, 200).get("status").asText()).as("a table rate needs no extra approval").isEqualTo("APPROVED");
    }

    @Test void aTypedRateNeedsADateAndASourceAndIsCheckedAgainstTheTable() throws Exception {
        String id = claim(), url = E + "/claims/" + id + "/lines";
        assertThat(code(member(post(url), line("\"amount\":\"10\",\"currency\":\"EUR\""), 400))).as("no EUR rate in Accounting").isEqualTo("RATE_REQUIRED");
        assertThat(code(member(post(url), line("\"amount\":\"10\",\"currency\":\"EUR\",\"rate\":\"90\",\"rateDate\":\"" + today + "\""), 400))).isEqualTo("MISSING_RATESOURCE");   // the source is missing
        assertThat(code(member(post(url), line("\"amount\":\"10\",\"currency\":\"EUR\",\"rate\":\"90\",\"rateDate\":\"" + LocalDate.now().minusDays(45) + "\",\"rateSource\":\"Bank advice\""), 400))).isEqualTo("RATE_DATE_FAR");
        assertThat(code(member(post(url), line("\"amount\":\"10\",\"currency\":\"EUR\",\"rate\":\"90\",\"rateDate\":\"" + LocalDate.now().plusDays(3) + "\",\"rateSource\":\"Bank advice\""), 400))).isIn("RATE_DATE_FUTURE", "RATE_DATE_FAR");
        assertThat(code(member(post(url), line("\"amount\":\"10\",\"currency\":\"EU\""), 400))).isEqualTo("INVALID_CURRENCY");
        // typed rate, nothing in Accounting to compare with: accepted but flagged for Finance
        member(post(url), line("\"amount\":\"10.00\",\"currency\":\"EUR\",\"rate\":\"90.1234\",\"rateDate\":\"" + today + "\",\"rateSource\":\"Card statement 12 Dec\""), 200);
        // typed rate within the tolerance of the table: no flag; far from it: flagged
        member(post(url), line("\"amount\":\"100.00\",\"currency\":\"USD\",\"rate\":\"84.0\",\"rateDate\":\"" + today + "\",\"rateSource\":\"Bank advice\""), 200);
        JsonNode far = member(post(url), line("\"amount\":\"100.00\",\"currency\":\"USD\",\"rate\":\"90\",\"rateDate\":\"" + today + "\",\"rateSource\":\"Bank advice\""), 200);
        assertThat(lastLine(far).get("amount").decimalValue()).isEqualByComparingTo("9000.00");
        assertThat(lastLine(far).get("rateFrom").asText()).isEqualTo("EMPLOYEE");
        JsonNode sub = member(post(E + "/claims/" + id + "/submit"), null, 200);
        java.util.List<String> codes = new java.util.ArrayList<>();
        sub.get("flags").forEach(f -> codes.add(f.get("code").asText()));
        assertThat(codes).contains("RATE_UNCHECKED", "RATE_DIFFERS");
        // Finance exceptions need two different approvers
        assertThat(admin(post(E + "/claims/" + id + "/approve"), "{}", 200).get("status").asText()).isEqualTo("L1_APPROVED");
        admin(post(E + "/claims/" + id + "/approve"), "{}", 403);
        assertThat(owner(post(E + "/claims/" + id + "/approve"), "{}", 200).get("status").asText()).isEqualTo("APPROVED");
        // the tolerance is the workspace's to set
        owner(put(E + "/policy"), "{\"fxTolerancePct\":\"20\"}", 200);
        String id2 = claim();
        member(post(E + "/claims/" + id2 + "/lines"), line("\"amount\":\"100.00\",\"currency\":\"USD\",\"rate\":\"90\",\"rateDate\":\"" + today + "\",\"rateSource\":\"Bank advice\""), 200);
        member(post(E + "/claims/" + id2 + "/submit"), null, 200).get("flags").forEach(f -> assertThat(f.get("code").asText()).startsWith("RECEIPT"));
        owner(put(E + "/policy"), "{\"fxTolerancePct\":\"80\"}", 400);
    }

    @Test void aForeignClaimIsPostedInTheReportingCurrencyOnce() throws Exception {
        String bank = null, expense = null;
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) { if (a.get("code").asText().equals("1120")) bank = a.get("id").asText(); if (a.get("code").asText().equals("5300")) expense = a.get("id").asText(); }
        owner(put(E + "/policy"), "{\"accounts\":{\"expenseAccountId\":\"" + expense + "\",\"paymentAccountId\":\"" + bank + "\"}}", 200);
        String id = claim();
        member(post(E + "/claims/" + id + "/lines"), line("\"amount\":\"100.00\",\"currency\":\"USD\""), 200);
        member(post(E + "/claims/" + id + "/submit"), null, 200);
        admin(post(E + "/claims/" + id + "/approve"), "{}", 200);
        admin(post(E + "/claims/" + id + "/paid"), "{\"paymentRef\":\"UTR9\"}", 200);
        admin(post(E + "/claims/" + id + "/post"), null, 200);
        BigDecimal exp = BigDecimal.ZERO;
        for (JsonNode r : owner(get(ACC + "/reports/trial-balance?asOf=" + LocalDate.now().getYear() + "-12-31"), null, 200).get("rows")) if (r.get("code").asText().equals("5300")) exp = r.get("debit").decimalValue();
        assertThat(exp).isEqualByComparingTo("8350.00");
    }

    // ───────── receipts ─────────
    String upload(String name, String type, byte[] data) throws Exception {
        var r = mvc.perform(multipart("/api/files/items").file(new MockMultipartFile("file", name, type, data)).header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return om.readTree(r.getResponse().getContentAsString()).get("id").asText();
    }

    @Test void aReceiptIsReadIntoSuggestionsWithConfidenceAndTheCorrectionsAreRecorded() throws Exception {
        String d = LocalDate.now().minusDays(1).toString();
        String file = upload("cafe.txt", "text/plain", ("Cafe Central\nTax invoice\nDate: " + d + "\nCoffee 120.00\nSub total 1,100.00\nGST 134.50\nTotal 1,234.50\nINR\n").getBytes());
        JsonNode r = member(post(E + "/receipts/" + file + "/read"), null, 200);
        JsonNode s = r.get("suggestion");
        assertThat(s.get("amount").get("value").asText()).isEqualTo("1234.50");
        assertThat(s.get("amount").get("confidence").asText()).isEqualTo("HIGH");
        assertThat(s.get("currency").get("value").asText()).isEqualTo("INR");
        assertThat(s.get("date").get("value").asText()).isEqualTo(d);
        assertThat(s.get("merchant").get("value").asText()).isEqualTo("Cafe Central");
        assertThat(r.get("notice").asText()).contains("suggestions");
        assertThat(mongoTemplate.count(new Query(), "exp_claims")).as("nothing was added to any claim").isZero();
        // adding the line with a changed amount records exactly what was corrected
        String id = claim();
        JsonNode line = lastLine(member(post(E + "/claims/" + id + "/lines"), "{\"date\":\"" + d + "\",\"categoryCode\":\"TRAVEL\",\"merchant\":\"Cafe Central\",\"amount\":\"1200.00\",\"receiptRef\":\"" + file + "\",\"receiptReadId\":\"" + r.get("readId").asText() + "\"}", 200));
        assertThat(line.get("ocr").get("corrected")).extracting(JsonNode::asText).containsExactly("amount");
        // another person's reading, or one of another receipt, is refused
        String other = upload("other.txt", "text/plain", "Shop\nTotal 5.00\n".getBytes());
        assertThat(code(member(post(E + "/claims/" + id + "/lines"), "{\"date\":\"" + d + "\",\"categoryCode\":\"TRAVEL\",\"merchant\":\"Shop\",\"amount\":\"5.00\",\"receiptRef\":\"" + other + "\",\"receiptReadId\":\"" + r.get("readId").asText() + "\"}", 400))).isEqualTo("READING_NOT_FOUND");
        assertThat(code(member(post(E + "/claims/" + id + "/lines"), "{\"date\":\"" + d + "\",\"categoryCode\":\"TRAVEL\",\"merchant\":\"Shop2\",\"amount\":\"5.00\",\"receiptReadId\":\"" + r.get("readId").asText() + "\"}", 400))).isEqualTo("RECEIPT_REQUIRED");
        assertThat(code(member(post(E + "/receipts/nope/read"), null, 400))).isEqualTo("RECEIPT_NOT_FOUND");
    }

    @Test void anUncertainReceiptIsMarkedForReviewAndAnUnreadableOneSaysSo() throws Exception {
        String file = upload("blurry.txt", "text/plain", "Corner Shop\n03/04/2026\nMilk 4.50\nBread 3.20\n$ 7.70\nTotal 7.70\nTotal 8.00\n".getBytes());
        JsonNode r = member(post(E + "/receipts/" + file + "/read"), null, 200);
        assertThat(r.get("needsReview").asBoolean()).isTrue();
        assertThat(r.get("suggestion").get("amount").get("confidence").asText()).isEqualTo("LOW");
        assertThat(r.get("suggestion").get("currency").get("confidence").asText()).isEqualTo("LOW");
        assertThat(r.get("suggestion").get("date").get("confidence").asText()).isEqualTo("LOW");
        String bin = upload("scan.bin", "application/octet-stream", new byte[]{1, 2, 3, 4});
        assertThat(code(member(post(E + "/receipts/" + bin + "/read"), null, 409))).isEqualTo("NOT_READABLE");
        String empty = upload("blank.txt", "text/plain", "   \n".getBytes());
        assertThat(code(member(post(E + "/receipts/" + empty + "/read"), null, 409))).isEqualTo("NOT_READABLE");
    }

    @Test void aPhotographedReceiptIsReadByTheLocalTesseractWhenItIsInstalled() throws Exception {
        Assumptions.assumeTrue(fileText.ocrAvailable(), "Tesseract is not installed here");
        var img = new java.awt.image.BufferedImage(1200, 500, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(java.awt.Color.WHITE); g.fillRect(0, 0, 1200, 500); g.setColor(java.awt.Color.BLACK);
        g.setFont(new java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 60));
        g.drawString("GREEN CAFE", 60, 100); g.drawString("Date " + LocalDate.now().minusDays(2), 60, 220); g.drawString("Total 482.75 INR", 60, 340);
        g.dispose();
        var out = new java.io.ByteArrayOutputStream(); javax.imageio.ImageIO.write(img, "png", out);
        String file = upload("photo.png", "image/png", out.toByteArray());
        JsonNode r = member(post(E + "/receipts/" + file + "/read"), null, 200);
        assertThat(r.get("method").asText()).isEqualTo("OCR");
        assertThat(r.get("suggestion").get("amount").get("value").asText()).isEqualTo("482.75");
        assertThat(r.get("suggestion").get("date").get("value").asText()).isEqualTo(LocalDate.now().minusDays(2).toString());
    }

    // ───────── travel links ─────────
    @Test void aTripCarriesBookingLinksButNothingIsBoughtAndBookingsAreRecordedAfterApproval() throws Exception {
        String base = "\"purpose\":\"Client\",\"destination\":\"Pune\",\"from\":\"" + today + "\",\"to\":\"" + today + "\",\"estimates\":[{\"type\":\"TRANSPORT\",\"amount\":\"5000\"}]";
        assertThat(code(member(post(E + "/trips"), "{" + base + ",\"links\":[{\"label\":\"Fare\",\"url\":\"http://airline.test/f\"}]}", 400))).isEqualTo("INVALID_LINK");
        assertThat(code(member(post(E + "/trips"), "{" + base + ",\"links\":[{\"label\":\"Fare\",\"url\":\"javascript:alert(1)\"}]}", 400))).isEqualTo("INVALID_LINK");
        assertThat(code(member(post(E + "/trips"), "{" + base + ",\"links\":[{\"label\":\"Fare\",\"url\":\"https://user:pw@airline.test/f\"}]}", 400))).isEqualTo("INVALID_LINK");
        String id = member(post(E + "/trips"), "{" + base + ",\"links\":[{\"label\":\"Fare\",\"url\":\"https://airline.test/fare/123\"},{\"label\":\"Hotel\",\"url\":\"https://hotel.test/room\"}]}", 201).get("id").asText();
        assertThat(code(member(post(E + "/trips/" + id + "/booking"), "{\"reference\":\"PNR123\"}", 409))).as("not approved yet").isEqualTo("WRONG_STATE");
        admin(post(E + "/trips/" + id + "/approve"), "{}", 200);
        JsonNode t = member(post(E + "/trips/" + id + "/booking"), "{\"reference\":\"PNR123\",\"note\":\"Flight booked on the airline's site\"}", 200);
        assertThat(t.get("bookings")).hasSize(1);
        assertThat(t.get("bookings").get(0).get("by").asText()).isEqualTo(memberEmail);
        assertThat(t.get("links")).hasSize(2);
        assertThat(code(member(post(E + "/trips/" + id + "/booking"), "{}", 400))).isEqualTo("MISSING_REFERENCE");
    }
}
