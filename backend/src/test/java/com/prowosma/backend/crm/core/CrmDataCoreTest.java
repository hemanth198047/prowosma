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

    // ── territories ──
    private static TerritoryRules.Territory t(String id, String name, int pr, List<String> countries, List<String> inds, List<String> owners, int cursor) { return new TerritoryRules.Territory(id, name, pr, countries, inds, owners, cursor); }
    @Test void theMostSpecificLowestPriorityTerritoryWinsAndTiesAreStable() {
        var india = t("1", "India", 10, List.of("india"), List.of(), List.of("a@x.com"), 0);
        var indiaIt = t("2", "India IT", 5, List.of("India"), List.of("IT"), List.of("b@x.com"), 0);
        var rest = t("3", "Rest of world", 999, List.of(), List.of(), List.of("c@x.com"), 0);
        assertThat(TerritoryRules.match(List.of(india, indiaIt, rest), "India", "it").get().id()).isEqualTo("2");
        assertThat(TerritoryRules.match(List.of(india, indiaIt, rest), "INDIA", "Retail").get().id()).isEqualTo("1");
        assertThat(TerritoryRules.match(List.of(india, indiaIt, rest), "Brazil", null).get().id()).isEqualTo("3");
        assertThat(TerritoryRules.match(List.of(india, indiaIt), "Brazil", null)).isEmpty();
        assertThat(TerritoryRules.match(List.of(india, indiaIt), null, null)).isEmpty();      // a country rule can't match a lead with no country
        var a = t("a", "Beta", 10, List.of(), List.of(), List.of("x@x.com"), 0); var b = t("b", "Alpha", 10, List.of(), List.of(), List.of("y@x.com"), 0);
        assertThat(TerritoryRules.match(List.of(a, b), "x", "y").get().name()).isEqualTo("Alpha");
        assertThat(TerritoryRules.match(List.of(t("e", "Empty", 1, List.of(), List.of(), List.of(), 0)), "x", "y")).isEmpty();
    }
    @Test void ownersTakeTurns() {
        var tt = t("1", "T", 1, List.of(), List.of(), List.of("a@x.com", "b@x.com", "c@x.com"), 0);
        assertThat(TerritoryRules.ownerAt(tt)).isEqualTo("a@x.com");
        assertThat(TerritoryRules.ownerAt(t("1", "T", 1, List.of(), List.of(), tt.owners(), 4))).isEqualTo("b@x.com");
        assertThat(TerritoryRules.problems("", 0, List.of())).hasSize(3);
        assertThat(TerritoryRules.problems("X", 5, List.of("a@x.com"))).isEmpty();
    }

    // ── partners ──
    @Test void commissionIsRoundedPerCurrencyAndBoundsAreChecked() {
        assertThat(PartnerMath.commission(new BigDecimal("1500000"), new BigDecimal("7.5"), "INR")).isEqualByComparingTo("112500.00");
        assertThat(PartnerMath.commission(new BigDecimal("333.33"), new BigDecimal("10"), "USD")).isEqualByComparingTo("33.33");
        assertThat(PartnerMath.commission(null, new BigDecimal("10"), "INR")).isEqualByComparingTo("0");
        assertThat(PartnerMath.validPct(new BigDecimal("100"))).isTrue(); assertThat(PartnerMath.validPct(new BigDecimal("100.01"))).isFalse(); assertThat(PartnerMath.validPct(new BigDecimal("-1"))).isFalse(); assertThat(PartnerMath.validPct(null)).isFalse();
    }

    // ── signature links ──
    @Test void tokensAreLongRandomAndOnlyTheirHashIsComparable() {
        String a = SignatureRules.newToken(), b = SignatureRules.newToken();
        assertThat(a).hasSize(64).isNotEqualTo(b); assertThat(SignatureRules.looksLikeToken(a)).isTrue();
        assertThat(SignatureRules.looksLikeToken("abc")).isFalse(); assertThat(SignatureRules.looksLikeToken(a.toUpperCase())).isFalse(); assertThat(SignatureRules.looksLikeToken(null)).isFalse();
        assertThat(SignatureRules.sha256("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        var now = java.time.Instant.parse("2027-03-01T00:00:00Z");
        assertThat(SignatureRules.expired(now.plusSeconds(1), now)).isFalse(); assertThat(SignatureRules.expired(now, now)).isTrue(); assertThat(SignatureRules.expired(null, now)).isTrue();
        assertThat(SignatureRules.validName(" A ")).isFalse(); assertThat(SignatureRules.validName("Priya Rao")).isTrue();
        assertThat(SignatureRules.tidy("a\r\nb\tc", 10)).isEqualTo("a b c"); assertThat(SignatureRules.tidy("x".repeat(300), 200)).hasSize(200);
    }

    // ── calendar file ──
    @Test void calendarTextIsEscapedFoldedAndAnchoredInUtc() {
        var now = java.time.Instant.parse("2027-03-01T10:00:00Z");
        String ics = IcsWriter.calendar("Prowosma", List.of(
                new IcsWriter.Event("a1@x", "Call; Priya, ABC", "Line one\nLine two", java.time.Instant.parse("2027-03-05T09:30:00Z"), 30, null),
                new IcsWriter.Event("c1@x", "Contract ends", null, null, 0, LocalDate.of(2027, 3, 31))), now);
        assertThat(ics).startsWith("BEGIN:VCALENDAR\r\nVERSION:2.0").endsWith("END:VCALENDAR\r\n")
                .contains("SUMMARY:Call\\; Priya\\, ABC").contains("DESCRIPTION:Line one\\nLine two")
                .contains("DTSTART:20270305T093000Z").contains("DTEND:20270305T100000Z")
                .contains("DTSTART;VALUE=DATE:20270331").contains("DTEND;VALUE=DATE:20270401").contains("DTSTAMP:20270301T100000Z");
        String long1 = IcsWriter.calendar("P", List.of(new IcsWriter.Event("u", "é".repeat(100), null, now, 5, null)), now);
        for (String line : long1.split("\r\n")) assertThat(line.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThanOrEqualTo(75);
        assertThat(long1.replace("\r\n ", "")).contains("SUMMARY:" + "é".repeat(100));
    }
}
