package com.prowosma.backend.crm.core;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

class CrmDataCoreTest {
    // ── custom fields ──
    private static final CustomFieldRules.Def TIER = new CustomFieldRules.Def("tier", "Tier", "SELECT", true, List.of("Gold", "Silver"));
    private static final CustomFieldRules.Def SEATS = new CustomFieldRules.Def("seats", "Seats", "NUMBER", false, null);
    @Test void definitionsAreChecked() {
        assertThat(CustomFieldRules.validateDefs(List.of(TIER, SEATS))).isEmpty();
        assertThat(CustomFieldRules.validateDefs(List.of(new CustomFieldRules.Def("Bad Key", "x", "TEXT", false, null)))).anyMatch(s -> s.contains("valid field key"));
        assertThat(CustomFieldRules.validateDefs(List.of(TIER, TIER))).anyMatch(s -> s.contains("used twice"));
        assertThat(CustomFieldRules.validateDefs(List.of(new CustomFieldRules.Def("pick", "Pick", "SELECT", false, List.of("only"))))).anyMatch(s -> s.contains("two options"));
        assertThat(CustomFieldRules.validateDefs(List.of(new CustomFieldRules.Def("a", "", "WEIRD", false, null)))).hasSize(2);
    }
    @Test void valuesAreChecked() {
        assertThat(CustomFieldRules.validateValues(List.of(TIER, SEATS), Map.of("tier", "Gold", "seats", 5))).isEmpty();
        assertThat(CustomFieldRules.validateValues(List.of(TIER, SEATS), Map.of("tier", "Bronze"))).anyMatch(s -> s.contains("must be one of"));
        assertThat(CustomFieldRules.validateValues(List.of(TIER, SEATS), Map.of("seats", "lots"))).anyMatch(s -> s.contains("must be a number"));
        assertThat(CustomFieldRules.validateValues(List.of(TIER), Map.of())).containsExactly("Tier is required.");
        assertThat(CustomFieldRules.validateValues(List.of(TIER), Map.of("tier", "Gold", "ghost", 1))).anyMatch(s -> s.contains("isn't a custom field"));
        assertThat(CustomFieldRules.validateValues(List.of(new CustomFieldRules.Def("d", "Renewal", "DATE", false, null)), Map.of("d", "31/03/2027"))).anyMatch(s -> s.contains("YYYY-MM-DD"));
    }

    // ── CSV ──
    @Test void csvParsesQuotesNewlinesAndBom() {
        var rows = CsvCodec.parse("\uFEFFname,notes\r\n\"Acme, Inc\",\"said \"\"hi\"\"\nthen left\"\r\nBeta,\r\n");
        assertThat(rows).hasSize(3);
        assertThat(rows.get(1)).containsExactly("Acme, Inc", "said \"hi\"\nthen left");
        assertThat(rows.get(2)).containsExactly("Beta", "");
    }
    @Test void csvRefusesUnclosedQuotesAndHugeFiles() {
        assertThatThrownBy(() -> CsvCodec.parse("a,b\n\"oops,1")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("never closed");
        assertThatThrownBy(() -> CsvCodec.parse("a\n".repeat(CsvCodec.MAX_ROWS + 5))).hasMessageContaining("rows");
        assertThatThrownBy(() -> CsvCodec.parse(String.join(",", Collections.nCopies(70, "x")))).hasMessageContaining("columns");
    }
    @Test void csvExportEscapesAndNeutralisesFormulas() {
        String out = CsvCodec.toCsv(List.of(List.of("name", "note"), List.of("=HYPERLINK(\"http://evil\")", "a,b"), List.of("+91 98765 43210", "@x")));
        assertThat(out).contains("\"'=HYPERLINK(\"\"http://evil\"\")\",\"a,b\"").contains("'+91 98765 43210,'@x");
        assertThat(CsvCodec.parse(out)).hasSize(3);
    }

    // ── import ──
    @Test void headersMapByAliasOnce() {
        var m = ImportPlan.map("contacts", List.of("First Name", "Surname", "E-mail Address", "Email", "Mobile", "Favourite colour"));
        assertThat(m.columnToField()).containsEntry(0, "firstName").containsEntry(1, "lastName").containsEntry(2, "emails").containsEntry(4, "phones");
        assertThat(m.unmappedHeaders()).containsExactly("Email", "Favourite colour");
    }
    @Test void rowsBecomeBodiesAndProblemsAreExplained() {
        var m = ImportPlan.map("leads", List.of("Name", "First name", "Email", "Phone", "Company"));
        var body = ImportPlan.body(m, List.of("x", "Priya", "priya@abc.com", "", "ABC"));
        assertThat(body).containsEntry("firstName", "Priya").containsEntry("email", "priya@abc.com").containsEntry("companyName", "ABC").doesNotContainKey("phone");
        assertThat(ImportPlan.rowProblems("leads", body)).isEmpty();
        assertThat(ImportPlan.rowProblems("leads", Map.of("firstName", "A", "email", "nope"))).anyMatch(s -> s.contains("valid email"));
        assertThat(ImportPlan.rowProblems("leads", Map.of("firstName", "A"))).anyMatch(s -> s.contains("email or a phone"));
        assertThat(ImportPlan.rowProblems("companies", Map.of())).containsExactly("name is empty");
        assertThat(ImportPlan.rowProblems("contacts", Map.of("lastName", "Rao", "phones", List.of("12")))).anyMatch(s -> s.contains("phone"));
        assertThat(ImportPlan.supports("deals")).isFalse();
    }

    // ── duplicates ──
    @Test void duplicatesGroupTransitively() {
        var g = DuplicateFinder.groups(List.of(
                new DuplicateFinder.Item("1", "ABC Technologies", List.of("abc", "abc.com")),
                new DuplicateFinder.Item("2", "A.B.C. Tech", List.of("abctech", "abc.com")),
                new DuplicateFinder.Item("3", "ABC Tech Pvt", List.of("abctech")),
                new DuplicateFinder.Item("4", "Other", List.of("other", "")),
                new DuplicateFinder.Item("5", "Lonely", List.of())));
        assertThat(g).hasSize(1);
        assertThat(g.get(0)).extracting(DuplicateFinder.Item::id).containsExactlyInAnyOrder("1", "2", "3");
    }

    // ── quotas ──
    @Test void periodsAndAttainment() {
        assertThat(QuotaMath.range("2027-03").get()).isEqualTo(new QuotaMath.Range(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31)));
        assertThat(QuotaMath.range("2027-Q2").get()).isEqualTo(new QuotaMath.Range(LocalDate.of(2027, 4, 1), LocalDate.of(2027, 6, 30)));
        assertThat(QuotaMath.range("2027-13")).isEmpty();
        assertThat(QuotaMath.range("March")).isEmpty();
        assertThat(QuotaMath.attainmentPct(new BigDecimal("1500000"), new BigDecimal("2000000"))).isEqualByComparingTo("75.0");
        assertThat(QuotaMath.attainmentPct(null, new BigDecimal("100"))).isEqualByComparingTo("0.0");
        assertThat(QuotaMath.attainmentPct(new BigDecimal("5"), BigDecimal.ZERO)).isNull();
        var r = QuotaMath.range("2027-03").get();
        assertThat(QuotaMath.elapsedPct(r, LocalDate.of(2027, 2, 1))).isZero();
        assertThat(QuotaMath.elapsedPct(r, LocalDate.of(2027, 4, 5))).isEqualTo(100);
        assertThat(QuotaMath.elapsedPct(r, LocalDate.of(2027, 3, 16))).isBetween(45, 55);
    }

    // ── webhooks ──
    @Test void signatureIsStableAndDependsOnEverything() {
        String s = WebhookSigner.sign("secret", 1700000000L, "{\"a\":1}");
        assertThat(s).hasSize(64).isEqualTo(WebhookSigner.sign("secret", 1700000000L, "{\"a\":1}"));
        assertThat(s).isNotEqualTo(WebhookSigner.sign("other", 1700000000L, "{\"a\":1}"));
        assertThat(s).isNotEqualTo(WebhookSigner.sign("secret", 1700000001L, "{\"a\":1}"));
        assertThat(s).isNotEqualTo(WebhookSigner.sign("secret", 1700000000L, "{\"a\":2}"));
    }
    @Test void knownHmacVector() {
        // HMAC-SHA256(key="key", msg="1.x") computed independently
        assertThat(WebhookSigner.sign("key", 1, "x")).isEqualTo(javaHmac("key", "1.x"));
    }
    private static String javaHmac(String k, String m) {
        try { var mac = javax.crypto.Mac.getInstance("HmacSHA256"); mac.init(new javax.crypto.spec.SecretKeySpec(k.getBytes(), "HmacSHA256")); return java.util.HexFormat.of().formatHex(mac.doFinal(m.getBytes())); } catch (Exception e) { throw new RuntimeException(e); }
    }
    @Test void urlsMustBePublicHttps() {
        assertThat(WebhookSigner.urlProblem("https://hooks.example.com/crm")).isNull();
        assertThat(WebhookSigner.urlProblem("http://hooks.example.com")).contains("https");
        assertThat(WebhookSigner.urlProblem("https://user:pw@hooks.example.com")).contains("user name");
        assertThat(WebhookSigner.urlProblem("https://localhost/x")).contains("this server");
        assertThat(WebhookSigner.urlProblem("https://intranet/x")).contains("internal");
        assertThat(WebhookSigner.urlProblem("https://127.0.0.1/x")).contains("private");
        assertThat(WebhookSigner.urlProblem("https://10.1.2.3/x")).contains("private");
        assertThat(WebhookSigner.urlProblem("https://169.254.169.254/latest/meta-data")).contains("private");
        assertThat(WebhookSigner.urlProblem("https://192.168.1.5")).contains("private");
        assertThat(WebhookSigner.urlProblem("https://[::1]/x")).contains("private");
        assertThat(WebhookSigner.urlProblem("https://100.64.0.1/x")).contains("private");
        assertThat(WebhookSigner.urlProblem("")).isNotNull();
        assertThat(WebhookSigner.urlProblem("ftp://x.example.com")).contains("https");
    }
}
