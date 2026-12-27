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
        for (String c : new String[]{"ast_assets", "ast_assignments", "ast_depreciation", "ast_settings", "ast_relations", "ast_discovered", "prc_orders", "prc_suppliers", "inv_items", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts"})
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
        // an asset a scan saw long ago but not lately is flagged
        mongoTemplate.getCollection("ast_assets").updateOne(new Document("tag", "LAP-1"), new Document("$set", new Document("discovery.seenAt", new Date(System.currentTimeMillis() - 90L * 86400000))));
        assertThat(owner(get(A + "/discovery/not-seen?days=30"), null, 200)).hasSize(1);
        assertThat(owner(get(A + "/discovery/not-seen?days=120"), null, 200)).isEmpty();
    }

    // ───────── disposal journal ─────────
    void disposalAccounts(boolean all) throws Exception {
        owner(put(A + "/depreciation/accounts"), "{\"expenseAccountId\":\"" + ids.get("5800") + "\",\"accumulatedAccountId\":\"" + ids.get("1300") + "\"" + (all ? ",\"costAccountId\":\"" + ids.get("1500") + "\",\"proceedsAccountId\":\"" + ids.get("1120") + "\",\"gainLossAccountId\":\"" + ids.get("4900") + "\"" : "") + "}", 200);
    }
    String disposed(String tag, String proceeds) throws Exception {
        String id = asset(tag, ",\"purchaseCost\":\"1200.00\",\"usefulLifeMonths\":12,\"purchaseDate\":\"2025-01-15\"");
        for (String m : new String[]{"2025-02", "2025-03", "2025-04"}) owner(post(A + "/depreciation/run"), "{\"month\":\"" + m + "\"}", 200);   // 3 x 100.00 posted
        owner(post(A + "/items/" + id + "/dispose"), "{\"method\":\"SOLD\",\"reason\":\"Replaced\",\"proceeds\":\"" + proceeds + "\",\"buyer\":\"Reseller Ltd\",\"reference\":\"INV-9\"}", 200);
        admin(post(A + "/items/" + id + "/dispose/approve"), "{}", 200);
        return id;
    }

    @Test void aSaleBelowBookValueIsPostedAsABalancedLossOnceOnly() throws Exception {
        disposalAccounts(false);
        String id = disposed("D-1", "600.00");                                   // cost 1200, accumulated 300, book 900, proceeds 600: loss 300
        assertThat(code(owner(post(A + "/items/" + id + "/dispose/post"), null, 409))).isEqualTo("ACCOUNTS_MISSING");
        disposalAccounts(true);
        JsonNode r = owner(post(A + "/items/" + id + "/dispose/post"), null, 200);
        assertThat(r.get("bookValue").decimalValue()).isEqualByComparingTo("900.00"); assertThat(r.get("gainLoss").decimalValue()).isEqualByComparingTo("-300.00");
        assertThat(bal("1120")).isEqualByComparingTo("600.00");
        assertThat(bal("1500")).isEqualByComparingTo("-1200.00");
        assertThat(bal("1300")).as("the 300 credited by three months of depreciation is cleared").isEqualByComparingTo("0.00");
        assertThat(bal("5800")).isEqualByComparingTo("300.00");
        assertThat(bal("4900")).isEqualByComparingTo("300.00");                 // the loss is a debit
        assertThat(code(owner(post(A + "/items/" + id + "/dispose/post"), null, 409))).isEqualTo("ALREADY_POSTED");
        member(post(A + "/items/" + id + "/dispose/post"), null, 403);
        JsonNode shown = owner(get(A + "/items/" + id), null, 200).get("disposal");
        assertThat(shown.get("entryId").asText()).isNotBlank(); assertThat(shown.get("buyer").asText()).isEqualTo("Reseller Ltd");
    }

    @Test void aSaleAboveBookValueIsAGainAndAnUnapprovedDisposalCannotBePosted() throws Exception {
        disposalAccounts(true);
        String pending = asset("D-2", ",\"purchaseCost\":\"500.00\"");
        owner(post(A + "/items/" + pending + "/dispose"), "{\"method\":\"SCRAPPED\",\"reason\":\"Old\"}", 200);
        assertThat(code(owner(post(A + "/items/" + pending + "/dispose/post"), null, 409))).isEqualTo("NOT_DISPOSED");
        String id = disposed("D-3", "1000.00");                                  // book 900: gain 100
        JsonNode r = owner(post(A + "/items/" + id + "/dispose/post"), null, 200);
        assertThat(r.get("gainLoss").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(bal("4900")).isEqualByComparingTo("-100.00");
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isEqualTo(4);   // three depreciation months and the disposal
    }

    // ───────── purchase orders ─────────
    void order(String status, String received) {
        mongoTemplate.getCollection("prc_suppliers").insertOne(new Document("_id", "sup1").append("organizationId", workspaceId).append("name", "Dell Direct"));
        mongoTemplate.getCollection("inv_items").insertOne(new Document("_id", "item1").append("organizationId", workspaceId).append("name", "Laptop 14"));
        mongoTemplate.getCollection("prc_orders").insertOne(new Document("_id", "po1").append("organizationId", workspaceId).append("number", "PO-0001").append("supplierId", "sup1").append("currency", "USD").append("status", status)
                .append("total", new org.bson.types.Decimal128(new BigDecimal("3000.00"))).append("receivedAt", new Date())
                .append("lines", List.of(new Document("itemId", "item1").append("quantity", new org.bson.types.Decimal128(new BigDecimal("3"))).append("unitPrice", new org.bson.types.Decimal128(new BigDecimal("1000.00"))).append("received", new org.bson.types.Decimal128(new BigDecimal(received))))));
    }

    @Test void goodsReceivedOnAnOrderBecomeAssetsUpToTheReceivedQuantity() throws Exception {
        order("PARTIALLY_RECEIVED", "2");
        JsonNode summary = owner(get(A + "/purchase-orders/PO-0001"), null, 200);
        assertThat(summary.get("supplier").asText()).isEqualTo("Dell Direct"); assertThat(summary.get("lines").get(0).get("item").asText()).isEqualTo("Laptop 14");
        assertThat(code(owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":3}", 409))).isEqualTo("MORE_THAN_RECEIVED");
        JsonNode made = owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":2,\"usefulLifeMonths\":36}", 201);
        assertThat(made.get("created").asInt()).isEqualTo(2);
        JsonNode after = owner(get(A + "/purchase-orders/PO-0001"), null, 200);
        assertThat(after.get("lines").get(0).get("registered").asInt()).isEqualTo(2); assertThat(after.get("assets")).hasSize(2);
        JsonNode first = after.get("assets").get(0);
        assertThat(first.get("vendor").asText()).isEqualTo("Dell Direct"); assertThat(first.get("purchaseCost").decimalValue()).isEqualByComparingTo("1000.00"); assertThat(first.get("name").asText()).isEqualTo("Laptop 14");
        assertThat(code(owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":1}", 409))).isEqualTo("MORE_THAN_RECEIVED");
        member(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":1}", 403);
        outsider(get(A + "/purchase-orders/PO-0001"), null, 404);
        owner(get(A + "/purchase-orders/PO-9999"), null, 404);
    }

    @Test void anOrderNotYetReceivedCannotBeRegistered() throws Exception {
        order("APPROVED", "0");
        assertThat(code(owner(post(A + "/purchase-orders/register"), "{\"number\":\"PO-0001\",\"line\":0,\"count\":1}", 409))).isEqualTo("NOT_RECEIVED");
    }
}
