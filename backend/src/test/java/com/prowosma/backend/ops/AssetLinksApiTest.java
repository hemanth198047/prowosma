package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.math.BigDecimal;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** AST-010: QR labels, relationships between assets, the discovery inbox, the disposal journal and purchase-order links. */
class AssetLinksApiTest extends OpsApiTestBase {
    static final String ACC = "/api/accounting", A = "/api/assets";
    Map<String, String> ids = new HashMap<>();

    @BeforeEach
    void clean() throws Exception {
        for (String c : new String[]{"ast_assets", "ast_assignments", "ast_depreciation", "ast_settings", "ast_class_accounts", "ast_relations", "ast_discovered", "prc_orders", "prc_suppliers", "inv_items", "inv_warehouses", "inv_stock", "inv_movements", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts"})
            mongoTemplate.remove(new Query(), c);
        ids.clear();
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2025\",\"startDate\":\"2025-01-01\",\"endDate\":\"2025-12-31\"}", 201);
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2026\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-12-31\"}", 201);
    }

    String asset(String tag, String extra) throws Exception {
        return owner(post(A + "/items"), "{\"type\":\"HARDWARE\",\"name\":\"" + tag + " device\",\"tag\":\"" + tag + "\"" + extra + "}", 201).get("id").asText();
    }
    BigDecimal bal(String code) throws Exception {
        for (JsonNode r : owner(get(ACC + "/reports/trial-balance?asOf=2026-12-31"), null, 200).get("rows"))
            if (r.get("code").asText().equals(code)) return r.get("debit").decimalValue().subtract(r.get("credit").decimalValue());
        return BigDecimal.ZERO;
    }

    // ───────── QR ─────────
    @Test void theLabelCarriesAQrCodeThatReadsBackAsTheTag() throws Exception {
        String id = asset("QR-100", "");
        String svg = owner(get(A + "/items/" + id + "/label"), null, 200).get("qrSvg").asText();
        Matcher vb = Pattern.compile("viewBox=\"0 0 (\\d+) (\\d+)\"").matcher(svg);
        assertThat(vb.find()).isTrue();
        int size = Integer.parseInt(vb.group(1)), scale = 6, px = size * scale;
        int[] pixels = new int[px * px]; java.util.Arrays.fill(pixels, 0xFFFFFFFF);
        Matcher m = Pattern.compile("M(\\d+),(\\d+)h(\\d+)v1h-\\d+z").matcher(svg);
        while (m.find()) {
            int x = Integer.parseInt(m.group(1)), y = Integer.parseInt(m.group(2)), w = Integer.parseInt(m.group(3));
            for (int dy = 0; dy < scale; dy++) for (int dx = 0; dx < w * scale; dx++) pixels[(y * scale + dy) * px + x * scale + dx] = 0xFF000000;
        }
        var bitmap = new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(new com.google.zxing.RGBLuminanceSource(px, px, pixels)));
        assertThat(new com.google.zxing.qrcode.QRCodeReader().decode(bitmap).getText()).isEqualTo("QR-100");
    }

    // ───────── relationships ─────────
    @Test void relationshipsStayOnePerPairHaveNoLoopsAndShowWhatAFailureReaches() throws Exception {
        String db = asset("DB-1", ""), app = asset("APP-1", ""), web = asset("WEB-1", ""), sw = asset("SW-1", ""), rack = asset("RACK-1", "");
        owner(post(A + "/items/" + app + "/relations"), "{\"to\":\"" + db + "\",\"type\":\"DEPENDS_ON\"}", 200);
        owner(post(A + "/items/" + web + "/relations"), "{\"to\":\"" + app + "\",\"type\":\"DEPENDS_ON\"}", 200);
        owner(post(A + "/items/" + db + "/relations"), "{\"to\":\"" + rack + "\",\"type\":\"INSTALLED_ON\"}", 200);
        owner(post(A + "/items/" + sw + "/relations"), "{\"to\":\"" + rack + "\",\"type\":\"CONNECTED_TO\"}", 200);
        assertThat(code(owner(post(A + "/items/" + app + "/relations"), "{\"to\":\"" + db + "\",\"type\":\"DEPENDS_ON\"}", 409))).isEqualTo("RELATION_EXISTS");
        assertThat(code(owner(post(A + "/items/" + db + "/relations"), "{\"to\":\"" + web + "\",\"type\":\"DEPENDS_ON\"}", 409))).as("web depends on db through app").isEqualTo("RELATION_LOOP");
        assertThat(code(owner(post(A + "/items/" + db + "/relations"), "{\"to\":\"" + db + "\",\"type\":\"DEPENDS_ON\"}", 400))).isEqualTo("SELF_RELATION");
        owner(post(A + "/items/" + rack + "/relations"), "{\"to\":\"" + sw + "\",\"type\":\"CONNECTED_TO\"}", 409);          // the same link the other way round
        owner(post(A + "/items/" + db + "/relations"), "{\"to\":\"" + web + "\",\"type\":\"POWERS\"}", 400);
        // the rack failing reaches the database, the app and the website, in that order; the switch is only connected, so it is not followed
        JsonNode hit = owner(get(A + "/items/" + rack + "/impact"), null, 200).get("affected");
        assertThat(hit).hasSize(3);
        assertThat(hit.get(0).get("tag").asText()).isEqualTo("DB-1"); assertThat(hit.get(0).get("steps").asInt()).isEqualTo(1);
        assertThat(hit.get(2).get("tag").asText()).isEqualTo("WEB-1"); assertThat(hit.get(2).get("steps").asInt()).isEqualTo(3);
        JsonNode rel = owner(get(A + "/items/" + db + "/relations"), null, 200);
        assertThat(rel.get("incoming")).hasSize(1); assertThat(rel.get("outgoing")).hasSize(1);
        member(get(A + "/items/" + db + "/relations"), null, 200);
        member(post(A + "/items/" + db + "/relations"), "{\"to\":\"" + sw + "\",\"type\":\"CONNECTED_TO\"}", 403);
        outsider(get(A + "/items/" + db + "/relations"), null, 404);
        String rid = rel.get("incoming").get(0).get("id").asText();
        member(delete(A + "/relations/" + rid), null, 403);
        owner(delete(A + "/relations/" + rid), null, 204);
        assertThat(owner(get(A + "/items/" + rack + "/impact"), null, 200).get("affected")).hasSize(1);
    }

    // ───────── discovery ─────────
    @Test void aDiscoveryExportRefreshesKnownDevicesAndFillsAnInboxOnceForTheRest() throws Exception {
        asset("LAP-1", ",\"serial\":\"SN-111\"");
        String body = "{\"source\":\"Endpoint tool\",\"devices\":[{\"serial\":\"sn-111\",\"ip\":\"10.0.0.5\",\"hostname\":\"lap1\"},{\"serial\":\"SN-222\",\"name\":\"Build server\",\"ip\":\"10.0.0.9\"},{\"mac\":\"AA-BB-CC-00-11-22\",\"hostname\":\"printer\"},{\"hostname\":\"mystery\"}]}";
        JsonNode r = owner(post(A + "/discovery/import"), body, 200);
        assertThat(r.get("matchedRegister").asInt()).isEqualTo(1); assertThat(r.get("newInInbox").asInt()).isEqualTo(2); assertThat(r.get("rejected").asInt()).isEqualTo(1);
        JsonNode again = owner(post(A + "/discovery/import"), body, 200);
        assertThat(again.get("newInInbox").asInt()).as("the same devices do not pile up").isZero(); assertThat(again.get("refreshedInInbox").asInt()).isEqualTo(2);
        JsonNode inbox = owner(get(A + "/discovery"), null, 200);
        assertThat(inbox).hasSize(2);
        assertThat(owner(get(A + "/items?q=LAP-1"), null, 200).get(0).get("discovery").get("ip").asText()).isEqualTo("10.0.0.5");
        member(post(A + "/discovery/import"), body, 403);
        outsider(get(A + "/discovery"), null, 200);
        assertThat(outsider(get(A + "/discovery"), null, 200)).isEmpty();
        String server = null, printer = null;
        for (JsonNode n : inbox) { if (n.get("name").asText().equals("Build server")) server = n.get("id").asText(); else printer = n.get("id").asText(); }
        JsonNode reg = owner(post(A + "/discovery/" + server + "/register"), "{\"location\":\"Rack 2\"}", 200);
        assertThat(reg.get("tag").asText()).startsWith("AST-");
        JsonNode created = owner(get(A + "/items/" + reg.get("assetId").asText()), null, 200);
        assertThat(created.get("serial").asText()).isEqualTo("SN-222"); assertThat(created.get("location").asText()).isEqualTo("Rack 2");
        assertThat(code(owner(post(A + "/discovery/" + server + "/register"), "{}", 409))).isEqualTo("NOT_NEW");
        owner(post(A + "/discovery/" + printer + "/dismiss"), null, 204);
        assertThat(owner(get(A + "/discovery"), null, 200)).isEmpty();
        assertThat(owner(get(A + "/discovery?status=DISMISSED"), null, 200)).hasSize(1);
        // a MAC-only device that was registered is matched again on the next import instead of piling up or looking missing
        JsonNode printerAsset = owner(post(A + "/discovery/" + printer + "/register"), "{}", 409);   // dismissed above
        String mac2 = "{\"devices\":[{\"mac\":\"11:22:33:44:55:66\",\"hostname\":\"cam\",\"ip\":\"10.0.0.50\"}]}";
        owner(post(A + "/discovery/import"), mac2, 200);
        String camId = owner(get(A + "/discovery"), null, 200).get(0).get("id").asText();
        String camAsset = owner(post(A + "/discovery/" + camId + "/register"), "{}", 200).get("assetId").asText();
        JsonNode third = owner(post(A + "/discovery/import"), mac2.replace("10.0.0.50", "10.0.0.51"), 200);
        assertThat(third.get("matchedRegister").asInt()).isEqualTo(1); assertThat(third.get("newInInbox").asInt()).isZero();
        assertThat(owner(get(A + "/items/" + camAsset), null, 200).get("discovery").get("ip").asText()).isEqualTo("10.0.0.51");
        // an asset a scan saw long ago but not lately is flagged
        mongoTemplate.getCollection("ast_assets").updateOne(new Document("tag", "LAP-1"), new Document("$set", new Document("discovery.seenAt", new Date(System.currentTimeMillis() - 90L * 86400000))));
        assertThat(owner(get(A + "/discovery/not-seen?days=30"), null, 200)).hasSize(1);
        assertThat(owner(get(A + "/discovery/not-seen?days=120"), null, 200)).isEmpty();
    }

    // ───────── disposal journal ─────────
    void disposalAccounts(boolean all) throws Exception {
        owner(put(A + "/depreciation/accounts"), "{\"expenseAccountId\":\"" + ids.get("5800") + "\",\"accumulatedAccountId\":\"" + ids.get("1300") + "\"" + (all ? ",\"costAccountId\":\"" + ids.get("1500") + "\",\"proceedsAccountId\":\"" + ids.get("1120") + "\",\"gainLossAccountId\":\"" + ids.get("4900") + "\"" : "") + "}", 200);
    }
    /** Bought 2025-01-15 for 1200 over 12 months; February to May posted (4 x 100); disposed of on 2025-05-20, so book value is 800. */
    String disposed(String tag, String proceeds, boolean postMay) throws Exception {
        String id = asset(tag, ",\"purchaseCost\":\"1200.00\",\"usefulLifeMonths\":12,\"purchaseDate\":\"2025-01-15\"");
        for (String m : postMay ? new String[]{"2025-02", "2025-03", "2025-04", "2025-05"} : new String[]{"2025-02", "2025-03", "2025-04"}) owner(post(A + "/depreciation/run"), "{\"month\":\"" + m + "\"}", 200);
        owner(post(A + "/items/" + id + "/dispose"), "{\"method\":\"SOLD\",\"reason\":\"Replaced\",\"proceeds\":\"" + proceeds + "\",\"buyer\":\"Reseller Ltd\",\"reference\":\"INV-9\"}", 200);
        admin(post(A + "/items/" + id + "/dispose/approve"), "{}", 200);
        mongoTemplate.getCollection("ast_assets").updateOne(new Document("_id", id), new Document("$set", new Document("disposedAt", java.sql.Timestamp.valueOf("2025-05-20 10:00:00"))));
        return id;
    }

    @Test void aSaleBelowBookValueIsPostedAsABalancedLossOnceOnly() throws Exception {
        disposalAccounts(false);
        String id = disposed("D-1", "600.00", true);                             // cost 1200, accumulated 400, book 800, proceeds 600: loss 200
        assertThat(code(owner(post(A + "/items/" + id + "/dispose/post"), null, 409))).isEqualTo("ACCOUNTS_MISSING");
        disposalAccounts(true);
        JsonNode r = owner(post(A + "/items/" + id + "/dispose/post"), null, 200);
        assertThat(r.get("bookValue").decimalValue()).isEqualByComparingTo("800.00"); assertThat(r.get("gainLoss").decimalValue()).isEqualByComparingTo("-200.00");
        assertThat(bal("1120")).isEqualByComparingTo("600.00");
        assertThat(bal("1500")).isEqualByComparingTo("-1200.00");
        assertThat(bal("1300")).as("the 400 credited by four months of depreciation is cleared").isEqualByComparingTo("0.00");
        assertThat(bal("5800")).isEqualByComparingTo("400.00");
        assertThat(bal("4900")).isEqualByComparingTo("200.00");                 // the loss is a debit
        assertThat(code(owner(post(A + "/items/" + id + "/dispose/post"), null, 409))).isEqualTo("ALREADY_POSTED");
        member(post(A + "/items/" + id + "/dispose/post"), null, 403);
        JsonNode shown = owner(get(A + "/items/" + id), null, 200).get("disposal");
        assertThat(shown.get("entryId").asText()).isNotBlank(); assertThat(shown.get("buyer").asText()).isEqualTo("Reseller Ltd");
        // a later month-end run does not charge an asset that has left the books
        JsonNode later = owner(post(A + "/depreciation/run"), "{\"month\":\"2025-06\"}", 200);
        assertThat(later.get("posted").asInt()).isZero();
        // and the entry can't be reversed from Accounting
        String entry = shown.get("entryId").asText();
        assertThat(code(owner(post(ACC + "/journals/" + entry + "/reverse"), "{\"date\":\"2025-06-30\",\"memo\":\"undo\"}", 409))).isEqualTo("DISPOSAL_ENTRY");
    }

    @Test void aDisposalWaitsUntilEveryChargeableMonthIsPostedAndTheDisposalMonthIsOver() throws Exception {
        disposalAccounts(true);
        String id = disposed("D-4", "800.00", false);                            // May 2025 not posted yet
        assertThat(code(owner(post(A + "/items/" + id + "/dispose/post"), null, 409))).isEqualTo("DEPRECIATION_UNPOSTED");
        owner(post(A + "/depreciation/run"), "{\"month\":\"2025-05\"}", 200);
        JsonNode r = owner(post(A + "/items/" + id + "/dispose/post"), null, 200);
        assertThat(r.get("gainLoss").decimalValue()).isEqualByComparingTo("0.00");
        // disposal in the current month cannot be posted yet
        String now = asset("D-5", ",\"purchaseCost\":\"100.00\"");
        owner(post(A + "/items/" + now + "/dispose"), "{\"method\":\"SCRAPPED\",\"reason\":\"Broken\"}", 200);
        admin(post(A + "/items/" + now + "/dispose/approve"), "{}", 200);
        assertThat(code(owner(post(A + "/items/" + now + "/dispose/post"), null, 409))).isEqualTo("MONTH_NOT_OVER");
    }

    @Test void anAssetOlderThanTheBooksCarriesAnOpeningFigureThatTheDisposalRemoves() throws Exception {
        disposalAccounts(true);
        String id = asset("OLD-1", ",\"purchaseCost\":\"1200.00\",\"usefulLifeMonths\":120,\"purchaseDate\":\"2020-01-15\",\"openingAccumulated\":\"1000.00\",\"openingThrough\":\"2024-12\"");
        owner(post(A + "/items/" + id + "/dispose"), "{\"method\":\"SCRAPPED\",\"reason\":\"Old\"}", 200);
        admin(post(A + "/items/" + id + "/dispose/approve"), "{}", 200);
        mongoTemplate.getCollection("ast_assets").updateOne(new Document("_id", id), new Document("$set", new Document("disposedAt", java.sql.Timestamp.valueOf("2025-03-10 10:00:00"))));
        owner(post(A + "/depreciation/run"), "{\"month\":\"2025-01\"}", 200);   // months to the end of 2024 are covered by the opening figure
        owner(post(A + "/depreciation/run"), "{\"month\":\"2025-02\"}", 200); owner(post(A + "/depreciation/run"), "{\"month\":\"2025-03\"}", 200);
        JsonNode r = owner(post(A + "/items/" + id + "/dispose/post"), null, 200);
        assertThat(r.get("bookValue").decimalValue()).isEqualByComparingTo("170.00");    // 1200 - 1000 opening - 3 x 10
        assertThat(r.get("gainLoss").decimalValue()).isEqualByComparingTo("-170.00");
    }

    @Test void depreciationNeverGoesBeyondCostLessTheOpeningFigure() throws Exception {
        disposalAccounts(true);
        String id = asset("OLD-2", ",\"purchaseCost\":\"1200.00\",\"usefulLifeMonths\":120,\"purchaseDate\":\"2020-01-15\",\"openingAccumulated\":\"1000.00\",\"openingThrough\":\"2024-12\"");
        for (int m = 1; m <= 12; m++) owner(post(A + "/depreciation/run"), "{\"month\":\"2025-" + String.format("%02d", m) + "\"}", 200);
        for (int m = 1; m <= 10; m++) owner(post(A + "/depreciation/run"), "{\"month\":\"2026-" + String.format("%02d", m) + "\"}", 200);
        BigDecimal total = BigDecimal.ZERO;
        for (Document d : mongoTemplate.getCollection("ast_depreciation").find(new Document("assetId", id))) total = total.add(new BigDecimal(d.get("amount").toString()));
        assertThat(total).as("only the 200 that was left, never more").isEqualByComparingTo("200.00");
        // used up, so a disposal can be posted: no month is "missing" that could never be posted
        owner(post(A + "/items/" + id + "/dispose"), "{\"method\":\"SCRAPPED\",\"reason\":\"Worn out\"}", 200);
        admin(post(A + "/items/" + id + "/dispose/approve"), "{}", 200);
        mongoTemplate.getCollection("ast_assets").updateOne(new Document("_id", id), new Document("$set", new Document("disposedAt", java.sql.Timestamp.valueOf("2026-10-20 10:00:00"))));
        JsonNode r = owner(post(A + "/items/" + id + "/dispose/post"), null, 200);
        assertThat(r.get("bookValue").decimalValue()).isEqualByComparingTo("0.00");
    }

    @Test void aSaleAboveBookValueIsAGain() throws Exception {
        disposalAccounts(true);
        String id = disposed("D-3", "1000.00", true);                            // book 800: gain 200
        JsonNode r = owner(post(A + "/items/" + id + "/dispose/post"), null, 200);
        assertThat(r.get("gainLoss").decimalValue()).isEqualByComparingTo("200.00");
        assertThat(bal("4900")).isEqualByComparingTo("-200.00");
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isEqualTo(5);   // four depreciation months and the disposal
    }

    // ───────── purchase orders ─────────
    String item, warehouse;
    void order(String status, String received, String currency) throws Exception {
        item = owner(post("/api/inventory/items"), "{\"sku\":\"L-14\",\"name\":\"Laptop 14\",\"uom\":\"pcs\"}", 201).get("id").asText();
        warehouse = owner(post("/api/inventory/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        int units = Integer.parseInt(received);
        if (units > 0) owner(post("/api/inventory/receive"), "{\"itemId\":\"" + item + "\",\"warehouseId\":\"" + warehouse + "\",\"quantity\":\"" + units + "\",\"unitCost\":\"1000.00\"}", 200);
        mongoTemplate.getCollection("prc_suppliers").insertOne(new Document("_id", "sup1").append("organizationId", workspaceId).append("name", "Dell Direct"));
        mongoTemplate.getCollection("prc_orders").insertOne(new Document("_id", "po1").append("organizationId", workspaceId).append("number", "PO-0001").append("supplierId", "sup1").append("warehouseId", warehouse).append("currency", currency).append("status", status)
                .append("total", new org.bson.types.Decimal128(new BigDecimal("3000.00"))).append("receivedAt", new Date())
                .append("lines", List.of(new Document("itemId", item).append("quantity", new org.bson.types.Decimal128(new BigDecimal("3"))).append("unitPrice", new org.bson.types.Decimal128(new BigDecimal("1000.00"))).append("received", new org.bson.types.Decimal128(new BigDecimal(received))))));
    }
    BigDecimal onHand() throws Exception { JsonNode r = owner(get("/api/inventory/stock?itemId=" + item), null, 200); return r.size() == 0 ? BigDecimal.ZERO : r.get(0).get("onHand").decimalValue(); }

    @Test void goodsReceivedOnAnOrderBecomeAssetsAndLeaveStock() throws Exception {
        order("PARTIALLY_RECEIVED", "2", "INR");
        JsonNode summary = owner(get(A + "/purchase-orders/PO-0001"), null, 200);
        assertThat(summary.get("supplier").asText()).isEqualTo("Dell Direct"); assertThat(summary.get("lines").get(0).get("item").asText()).isEqualTo("Laptop 14");
        assertThat(code(owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":3}", 409))).isEqualTo("MORE_THAN_RECEIVED");
        JsonNode made = owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":2,\"usefulLifeMonths\":36}", 201);
        assertThat(made.get("created").asInt()).isEqualTo(2);
        assertThat(onHand()).as("registered units are no longer counted as stock").isEqualByComparingTo("0");
        JsonNode after = owner(get(A + "/purchase-orders/PO-0001"), null, 200);
        assertThat(after.get("lines").get(0).get("registered").asInt()).isEqualTo(2); assertThat(after.get("assets")).hasSize(2);
        JsonNode first = after.get("assets").get(0);
        assertThat(first.get("vendor").asText()).isEqualTo("Dell Direct"); assertThat(first.get("purchaseCost").decimalValue()).isEqualByComparingTo("1000.00"); assertThat(first.get("name").asText()).isEqualTo("Laptop 14");
        assertThat(first.get("usefulLifeMonths").asInt()).isEqualTo(36);
        assertThat(code(owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":1}", 409))).isEqualTo("MORE_THAN_RECEIVED");
        member(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":1}", 403);
        outsider(get(A + "/purchase-orders/PO-0001"), null, 404);
        owner(get(A + "/purchase-orders/PO-9999"), null, 404);
    }

    @Test void unitsAlreadyUsedFromStockCannotAlsoBeRegisteredAndStockBackedUnitsTakeTheStockCost() throws Exception {
        order("RECEIVED", "2", "INR");
        // the units sit in stock at the books' own cost, so a typed-in cost is refused and the stock cost is used
        assertThat(code(owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":1,\"costPerUnit\":\"83000.00\"}", 409))).isEqualTo("COST_FROM_STOCK");
        owner(post("/api/inventory/issue"), "{\"itemId\":\"" + item + "\",\"warehouseId\":\"" + warehouse + "\",\"quantity\":\"2\"}", 200);   // sold or used already
        assertThat(code(owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":1}", 409))).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(owner(get(A + "/items?q=Laptop"), null, 200)).as("nothing was registered").isEmpty();
    }

    @Test void stockReceivedInAnotherCurrencyIsNotCapitalisedAsIfItWereInTheBooksCurrency() throws Exception {
        order("RECEIVED", "2", "USD");
        assertThat(code(owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":1}", 409))).isEqualTo("CURRENCY_DIFFERS");
        assertThat(onHand()).isEqualByComparingTo("2");
    }

    @Test void registeringOneUnitAtATimeAtAnAwkwardCostStaysInStepWithTheStockPosting() throws Exception {
        order("RECEIVED", "3", "INR");
        mongoTemplate.getCollection("inv_stock").updateMany(new Document(), new Document("$set", new Document("avgCost", new org.bson.types.Decimal128(new BigDecimal("333.3333")))));
        mongoTemplate.getCollection("inv_movements").updateMany(new Document(), new Document("$set", new Document("at", java.sql.Timestamp.valueOf("2025-03-05 10:00:00"))));
        owner(put("/api/inventory/posting/accounts"), "{\"stockAccountId\":\"" + ids.get("1300") + "\",\"clearingAccountId\":\"" + ids.get("2300") + "\",\"cogsAccountId\":\"" + ids.get("5100") + "\",\"adjustmentAccountId\":\"" + ids.get("5900") + "\"}", 200);
        disposalAccounts(true);
        for (int i = 0; i < 3; i++) owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":1}", 201);
        BigDecimal sum = BigDecimal.ZERO;
        for (JsonNode a : owner(get(A + "/items?q=Laptop"), null, 200)) sum = sum.add(a.get("purchaseCost").decimalValue());
        mongoTemplate.getCollection("inv_movements").updateMany(new Document("type", "ISSUE"), new Document("$set", new Document("at", java.sql.Timestamp.valueOf("2025-03-06 10:00:00"))));
        owner(post("/api/inventory/posting/run"), "{\"month\":\"2025-03\"}", 200);
        assertThat(bal("1500")).as("each registration is rounded the same way in the assets and in the posting").isEqualByComparingTo(sum);
    }

    @Test void anAverageCostWithManyDecimalsStillRegistersAndTheBatchAddsUpToWhatLeftStock() throws Exception {
        order("RECEIVED", "3", "INR");
        mongoTemplate.getCollection("inv_stock").updateMany(new Document(), new Document("$set", new Document("avgCost", new org.bson.types.Decimal128(new BigDecimal("333.3333")))));
        mongoTemplate.getCollection("inv_movements").updateMany(new Document(), new Document("$set", new Document("at", java.sql.Timestamp.valueOf("2025-03-05 10:00:00"))));
        owner(put("/api/inventory/posting/accounts"), "{\"stockAccountId\":\"" + ids.get("1300") + "\",\"clearingAccountId\":\"" + ids.get("2300") + "\",\"cogsAccountId\":\"" + ids.get("5100") + "\",\"adjustmentAccountId\":\"" + ids.get("5900") + "\"}", 200);
        disposalAccounts(true);
        assertThat(owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":3}", 201).get("created").asInt()).isEqualTo(3);
        BigDecimal sum = BigDecimal.ZERO;
        for (JsonNode a : owner(get(A + "/items?q=Laptop"), null, 200)) sum = sum.add(a.get("purchaseCost").decimalValue());
        assertThat(sum).as("3 x 333.3333 left stock").isEqualByComparingTo("1000.00");
        mongoTemplate.getCollection("inv_movements").updateMany(new Document("type", "ISSUE"), new Document("$set", new Document("at", java.sql.Timestamp.valueOf("2025-03-06 10:00:00"))));
        owner(post("/api/inventory/posting/run"), "{\"month\":\"2025-03\"}", 200);
        assertThat(bal("1500")).as("the asset cost account holds exactly what the assets cost").isEqualByComparingTo(sum);
    }

    @Test void anOrderWithoutStockInAnotherCurrencyNeedsAConvertedCost() throws Exception {
        order("RECEIVED", "2", "USD");
        mongoTemplate.getCollection("prc_orders").updateOne(new Document("_id", "po1"), new Document("$unset", new Document("warehouseId", "")));
        assertThat(owner(get(A + "/purchase-orders/PO-0001"), null, 200).get("baseCurrency").asText()).isEqualTo("INR");
        assertThat(code(owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":1}", 409))).isEqualTo("CURRENCY_DIFFERS");
        JsonNode made = owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":1,\"costPerUnit\":\"83000.00\"}", 201);
        assertThat(made.get("created").asInt()).isEqualTo(1);
        assertThat(owner(get(A + "/items?q=Laptop"), null, 200).get(0).get("purchaseCost").decimalValue()).isEqualByComparingTo("83000.00");
    }

    @Test void registeredGoodsAreCapitalisedByTheStockPostingNotExpensed() throws Exception {
        order("RECEIVED", "2", "INR");
        mongoTemplate.getCollection("inv_movements").updateMany(new Document(), new Document("$set", new Document("at", java.sql.Timestamp.valueOf("2025-03-05 10:00:00"))));
        owner(put("/api/inventory/posting/accounts"), "{\"stockAccountId\":\"" + ids.get("1300") + "\",\"clearingAccountId\":\"" + ids.get("2300") + "\",\"cogsAccountId\":\"" + ids.get("5100") + "\",\"adjustmentAccountId\":\"" + ids.get("5900") + "\"}", 200);
        owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":2}", 201);
        mongoTemplate.getCollection("inv_movements").updateMany(new Document("type", "ISSUE"), new Document("$set", new Document("at", java.sql.Timestamp.valueOf("2025-03-06 10:00:00"))));
        // without the asset cost account the month cannot be posted
        assertThat(code(owner(post("/api/inventory/posting/run"), "{\"month\":\"2025-03\"}", 409))).isEqualTo("ASSET_COST_ACCOUNT_MISSING");
        disposalAccounts(true);
        owner(post("/api/inventory/posting/run"), "{\"month\":\"2025-03\"}", 200);
        assertThat(bal("1500")).as("fixed-asset cost is debited with what left stock").isEqualByComparingTo("2000.00");
        assertThat(bal("5100")).as("nothing was expensed as cost of goods").isEqualByComparingTo("0");
        assertThat(bal("1300")).as("stock is back to nil").isEqualByComparingTo("0");
    }

    @Test void anOrderNotYetReceivedCannotBeRegistered() throws Exception {
        order("APPROVED", "0", "INR");
        assertThat(code(owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":1}", 409))).isEqualTo("NOT_RECEIVED");
    }

    // ───────── accounts per asset class and the acquisition journal ─────────
    void vehicleAccounts() throws Exception {
        for (String[] a : new String[][]{{"1510", "Vehicles cost", "ASSET"}, {"1511", "Vehicles accumulated", "ASSET"}, {"5810", "Vehicle depreciation", "EXPENSE"}, {"4910", "Vehicle disposals", "INCOME"}})
            ids.put(a[0], owner(post(ACC + "/accounts"), "{\"code\":\"" + a[0] + "\",\"name\":\"" + a[1] + "\",\"rootType\":\"" + a[2] + "\",\"postable\":true}", 201).get("id").asText());
    }
    String vehicleClass() { return "{\"category\":\"Vehicles\",\"costAccountId\":\"" + ids.get("1510") + "\",\"accumulatedAccountId\":\"" + ids.get("1511") + "\",\"expenseAccountId\":\"" + ids.get("5810") + "\",\"gainLossAccountId\":\"" + ids.get("4910") + "\"}"; }

    @Test void eachAssetClassPostsToItsOwnAccountsAndOthersKeepTheCompanyOnes() throws Exception {
        vehicleAccounts();
        // validation: manager only, accounts must be this workspace's, the two must differ, something must be chosen
        member(put(A + "/depreciation/class-accounts"), vehicleClass(), 403);
        assertThat(code(owner(put(A + "/depreciation/class-accounts"), "{\"category\":\"Vehicles\",\"expenseAccountId\":\"nope\"}", 400))).isEqualTo("UNKNOWN_ACCOUNT");
        mongoTemplate.getCollection("acc_accounts").insertOne(new Document("_id", "other-ws-acc").append("organizationId", otherWorkspaceId).append("code", "9999"));
        assertThat(code(owner(put(A + "/depreciation/class-accounts"), "{\"category\":\"Vehicles\",\"expenseAccountId\":\"other-ws-acc\"}", 400))).as("another workspace's account").isEqualTo("UNKNOWN_ACCOUNT");
        assertThat(code(owner(put(A + "/depreciation/class-accounts"), "{\"category\":\"Vehicles\",\"expenseAccountId\":\"" + ids.get("5810") + "\",\"accumulatedAccountId\":\"" + ids.get("5810") + "\"}", 400))).isEqualTo("SAME_ACCOUNT");
        assertThat(code(owner(put(A + "/depreciation/class-accounts"), "{\"category\":\"Vehicles\"}", 400))).isEqualTo("NOTHING_CHOSEN");
        owner(put(A + "/depreciation/class-accounts"), vehicleClass(), 200);
        assertThat(owner(get(A + "/depreciation/class-accounts"), null, 200)).hasSize(1);
        // an asset without a class and no company accounts: refused by name; the Vehicles asset alone would post
        String car = asset("CAR-1", ",\"category\":\"Vehicles\",\"purchaseCost\":\"1200.00\",\"usefulLifeMonths\":12,\"purchaseDate\":\"2025-01-15\"");
        String pc = asset("PC-1", ",\"category\":\"Laptops\",\"purchaseCost\":\"600.00\",\"usefulLifeMonths\":12,\"purchaseDate\":\"2025-01-15\"");
        String refused = owner(post(A + "/depreciation/run"), "{\"month\":\"2025-02\"}", 409).toString();
        assertThat(refused).contains("ACCOUNTS_MISSING").contains("Laptops");
        owner(put(A + "/depreciation/accounts"), "{\"expenseAccountId\":\"" + ids.get("5800") + "\",\"accumulatedAccountId\":\"" + ids.get("1300") + "\",\"costAccountId\":\"" + ids.get("1500") + "\",\"proceedsAccountId\":\"" + ids.get("1120") + "\",\"gainLossAccountId\":\"" + ids.get("4900") + "\"}", 200);
        owner(post(A + "/depreciation/run"), "{\"month\":\"2025-02\"}", 200);
        assertThat(bal("5810")).as("the vehicle's own expense account").isEqualByComparingTo("100.00");
        assertThat(bal("1511")).isEqualByComparingTo("-100.00");
        assertThat(bal("5800")).as("the laptop uses the company's accounts").isEqualByComparingTo("50.00");
        assertThat(bal("1300")).isEqualByComparingTo("-50.00");
        // a disposal removes the vehicle from its own accounts
        mongoTemplate.getCollection("ast_assets").updateOne(new Document("_id", car), new Document("$set", new Document("category", "Vehicles")));
        owner(post(A + "/items/" + car + "/dispose"), "{\"method\":\"SOLD\",\"reason\":\"Replaced\",\"proceeds\":\"1000.00\"}", 200);
        admin(post(A + "/items/" + car + "/dispose/approve"), "{}", 200);
        mongoTemplate.getCollection("ast_assets").updateOne(new Document("_id", car), new Document("$set", new Document("disposedAt", java.sql.Timestamp.valueOf("2025-02-20 10:00:00"))));
        owner(post(A + "/items/" + car + "/dispose/post"), null, 200);
        assertThat(bal("1511")).as("the vehicle's accumulated depreciation is cleared").isEqualByComparingTo("0.00");
        assertThat(bal("1510")).isEqualByComparingTo("-1200.00");
        assertThat(bal("4910")).as("book value 1100, proceeds 1000: loss of 100 in the vehicle's own gain/loss account").isEqualByComparingTo("100.00");
        assertThat(bal("1300")).as("the laptop's accumulated depreciation is untouched").isEqualByComparingTo("-50.00");
        owner(delete(A + "/depreciation/class-accounts?category=Vehicles"), null, 204);
        assertThat(owner(get(A + "/depreciation/class-accounts"), null, 200)).isEmpty();
        assertThat(pc).isNotBlank();
    }

    @Test void anAssetBoughtWithoutAnOrderIsPostedOnceAfterApprovalKeepingTheOriginalCurrencyAndRate() throws Exception {
        vehicleAccounts();
        owner(put(A + "/depreciation/class-accounts"), vehicleClass(), 200);
        String id = asset("VAN-1", ",\"category\":\"Vehicles\",\"purchaseCost\":\"1000.00\",\"usefulLifeMonths\":24,\"purchaseDate\":\"2025-03-01\"");
        String bank = ids.get("1120");
        assertThat(code(owner(post(A + "/items/" + id + "/acquisition/post"), "{\"creditAccountId\":\"" + bank + "\"}", 409))).isEqualTo("NOT_APPROVED");
        member(post(A + "/items/" + id + "/acquisition/approve"), "{}", 403);
        // the original amount times the rate must give the cost to the cent
        assertThat(code(owner(post(A + "/items/" + id + "/acquisition/approve"), "{\"sourceCurrency\":\"USD\",\"sourceAmount\":\"12.00\",\"rate\":\"80\"}", 409))).isEqualTo("RATE_MISMATCH");
        assertThat(code(owner(post(A + "/items/" + id + "/acquisition/approve"), "{\"sourceCurrency\":\"INR\",\"sourceAmount\":\"1000\",\"rate\":\"1\"}", 400))).isEqualTo("SAME_CURRENCY");
        owner(post(A + "/items/" + id + "/acquisition/approve"), "{\"sourceCurrency\":\"USD\",\"sourceAmount\":\"12.50\",\"rate\":\"80\"}", 200);
        assertThat(code(owner(post(A + "/items/" + id + "/acquisition/post"), "{}", 400))).isEqualTo("CREDIT_ACCOUNT");
        assertThat(code(owner(post(A + "/items/" + id + "/acquisition/post"), "{\"creditAccountId\":\"other-ws-acc\"}", 400))).isEqualTo("CREDIT_ACCOUNT");
        assertThat(code(owner(post(A + "/items/" + id + "/acquisition/post"), "{\"creditAccountId\":\"" + ids.get("1510") + "\"}", 400))).isEqualTo("SAME_ACCOUNT");
        member(post(A + "/items/" + id + "/acquisition/post"), "{\"creditAccountId\":\"" + bank + "\"}", 403);
        owner(post(A + "/items/" + id + "/acquisition/post"), "{\"creditAccountId\":\"" + bank + "\"}", 200);
        assertThat(bal("1510")).as("posted in the books' currency to the vehicle class's cost account").isEqualByComparingTo("1000.00");
        assertThat(bal("1120")).isEqualByComparingTo("-1000.00");
        assertThat(code(owner(post(A + "/items/" + id + "/acquisition/post"), "{\"creditAccountId\":\"" + bank + "\"}", 409))).isEqualTo("ALREADY_POSTED");
        assertThat(code(owner(post(A + "/items/" + id + "/acquisition/approve"), "{}", 409))).isEqualTo("ALREADY_POSTED");
        assertThat(bal("1510")).as("not posted twice").isEqualByComparingTo("1000.00");
        Document stored = mongoTemplate.findOne(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), Document.class, "ast_assets");
        Document acq = stored.get("acquisition", Document.class);
        assertThat(acq.getString("sourceCurrency")).isEqualTo("USD");
        assertThat(acq.getString("entryId")).isNotBlank();
        assertThat(acq.getString("approvedBy")).isEqualTo(ownerEmail);
        // an asset that came in on a purchase order, or with an opening figure, is already in the books
        String po = asset("PO-1", ",\"purchaseCost\":\"500.00\",\"purchaseDate\":\"2025-03-01\"");
        mongoTemplate.getCollection("ast_assets").updateOne(new Document("_id", po), new Document("$set", new Document("poNumber", "PO-7")));
        assertThat(code(owner(post(A + "/items/" + po + "/acquisition/approve"), "{}", 409))).isEqualTo("BOUGHT_ON_ORDER");
        String old = asset("OLD-1", ",\"purchaseCost\":\"500.00\",\"purchaseDate\":\"2020-03-01\"");
        mongoTemplate.getCollection("ast_assets").updateOne(new Document("_id", old), new Document("$set", new Document("openingThrough", "2024-12")));
        assertThat(code(owner(post(A + "/items/" + old + "/acquisition/approve"), "{}", 409))).isEqualTo("HAS_OPENING_FIGURE");
        String nocost = asset("NC-1", "");
        assertThat(code(owner(post(A + "/items/" + nocost + "/acquisition/approve"), "{}", 409))).isEqualTo("NO_COST");
    }
}
