package com.prowosma.backend.ops;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** PERF-010: exports that used to stop silently at 5,000 rows now return every row, once, and stay tenant-scoped and manager-only. */
class ExportStreamingApiTest extends OpsApiTestBase {
    private String text(String url, String token, String ws, int expect) throws Exception {
        var r = call(get(url), token, ws, null).getResponse();
        assertThat(r.getStatus()).isEqualTo(expect);
        return r.getContentAsString();
    }

    @Test void theAssetRegisterExportReturnsEveryAssetNotJustTheFirstFiveThousand() throws Exception {
        mongoTemplate.remove(new Query(), "ast_assets");
        List<Document> docs = new ArrayList<>();
        for (int i = 0; i < 5230; i++) docs.add(new Document("organizationId", workspaceId).append("tag", String.format("A-%05d", i)).append("name", "Laptop " + i).append("type", "LAPTOP").append("status", "IN_STOCK"));
        docs.add(new Document("organizationId", otherWorkspaceId).append("tag", "FOREIGN-1").append("name", "Not ours").append("type", "LAPTOP").append("status", "IN_STOCK"));
        mongoTemplate.getCollection("ast_assets").insertMany(docs);
        String csv = text("/api/assets/register.csv", ownerToken(), workspaceId, 200);
        assertThat(csv).startsWith("tag,name,type,status");
        assertThat(csv.lines().filter(l -> l.startsWith("\"A-") || l.startsWith("A-")).count()).isEqualTo(5230);
        assertThat(csv.lines().filter(l -> l.contains("A-")).distinct().count()).isEqualTo(5230);
        assertThat(csv).doesNotContain("FOREIGN-1");
        text("/api/assets/register.csv", memberToken(), workspaceId, 403);
    }

    @Test void thePayableClaimsExportListsEveryApprovedClaimSoNobodyIsLeftUnpaid() throws Exception {
        mongoTemplate.remove(new Query(), "exp_claims");
        List<Document> docs = new ArrayList<>();
        for (int i = 0; i < 5100; i++) docs.add(new Document("organizationId", workspaceId).append("number", "EXP-" + i).append("employee", "p" + i + "@x.test").append("title", "Trip " + i)
                .append("status", "APPROVED").append("currency", "INR").append("total", new org.bson.types.Decimal128(new java.math.BigDecimal("100.00"))).append("createdAt", new Date(1_700_000_000_000L + i)));
        docs.add(new Document("organizationId", workspaceId).append("number", "EXP-PAID").append("status", "PAID").append("total", new org.bson.types.Decimal128(new java.math.BigDecimal("5.00"))).append("createdAt", new Date()));
        mongoTemplate.getCollection("exp_claims").insertMany(docs);
        String csv = text("/api/expense/payable.csv", ownerToken(), workspaceId, 200);
        assertThat(csv).startsWith("number,employee,title,total,advance_applied,payable,currency");
        assertThat(csv.lines().filter(l -> l.contains("EXP-")).count()).isEqualTo(5100);
        assertThat(csv.lines().filter(l -> l.contains("EXP-")).distinct().count()).isEqualTo(5100);
        assertThat(csv).doesNotContain("EXP-PAID");
        text("/api/expense/payable.csv", memberToken(), workspaceId, 403);
    }
}
