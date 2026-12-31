package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** I18N-010: native-language review workflow. Nothing is certified until a listed native reviewer has reviewed every string at the current wording. */
class PrefsReviewApiTest extends OpsApiTestBase {
    static final String P = "/api/prefs/i18n";

    @BeforeEach void clean() { for (String c : new String[]{"px_i18n_items", "px_i18n_reviewers", "px_i18n_glossary", "px_i18n_certs", "px_translations"}) mongoTemplate.remove(new Query(), c); }

    String items(String... kst) {
        StringBuilder sb = new StringBuilder("{\"items\":[");
        for (int i = 0; i < kst.length; i += 3) sb.append(i > 0 ? "," : "").append("{\"key\":\"").append(kst[i]).append("\",\"source\":\"").append(kst[i + 1]).append("\",\"target\":\"").append(kst[i + 2]).append("\"}");
        return sb.append("]}").toString();
    }
    void reviewer() throws Exception { owner(post(P + "/hi/reviewers"), "{\"email\":\"" + memberEmail + "\",\"qualification\":\"Native Hindi speaker, translator for 8 years\"}", 200); }
    String decision(String key, String d, String extra) { return "{\"key\":\"" + key + "\",\"decision\":\"" + d + "\"" + extra + "}"; }

    @Test void onlyListedNativeReviewersCanDecideAndTheirDecisionIsRecorded() throws Exception {
        assertThat(code(owner(post(P + "/en/submit"), items("a.b", "Save", "x"), 400))).isEqualTo("UNKNOWN_LANGUAGE");
        member(post(P + "/hi/submit"), items("common.save", "Save", "सहेजें"), 403);
        owner(post(P + "/hi/submit"), items("common.save", "Save", "सहेजें", "common.cancel", "Cancel", "रद्द करें"), 200);
        assertThat(owner(get(P + "/hi/items"), null, 200).get("canReview").asBoolean()).isFalse();
        assertThat(code(member(post(P + "/hi/decision"), decision("common.save", "APPROVE", ""), 403))).isEqualTo("FORBIDDEN");
        assertThat(code(owner(post(P + "/hi/decision"), decision("common.save", "APPROVE", ""), 403))).as("managers are not reviewers unless listed").isEqualTo("FORBIDDEN");
        owner(post(P + "/hi/reviewers"), "{\"email\":\"" + memberEmail + "\",\"qualification\":\"x\"}", 400);
        member(post(P + "/hi/reviewers"), "{\"email\":\"" + memberEmail + "\",\"qualification\":\"Native speaker\"}", 403);
        reviewer();
        assertThat(member(get(P + "/hi/items"), null, 200).get("canReview").asBoolean()).isTrue();
        assertThat(code(member(post(P + "/hi/decision"), decision("common.save", "REJECT", ""), 400))).isEqualTo("NOTE_REQUIRED");
        member(post(P + "/hi/decision"), decision("common.save", "REJECT", ",\"note\":\"Wrong verb form\""), 200);
        assertThat(member(get(P + "/hi/items?status=REJECTED"), null, 200).get("items")).hasSize(1);
        assertThat(code(member(post(P + "/hi/decision"), decision("common.save", "CORRECT", ",\"corrected\":\"सहेजें\""), 400))).as("a 'correction' that changes nothing").isEqualTo("NO_CHANGE");
        member(post(P + "/hi/decision"), decision("common.save", "CORRECT", ",\"corrected\":\"सुरक्षित करें\""), 200);
        assertThat(mongoTemplate.getCollection("px_translations").countDocuments()).as("a correction becomes the workspace wording").isEqualTo(1);
        member(post(P + "/hi/decision"), decision("common.cancel", "APPROVE", ""), 200);
        assertThat(code(member(post(P + "/hi/decision"), decision("common.cancel", "APPROVE", ""), 409))).isEqualTo("NOT_IN_REVIEW");
        JsonNode st = owner(get(P + "/status"), null, 200).get("hi");
        assertThat(st.get("counts").get("REVIEWED").asInt()).isEqualTo(2); assertThat(st.get("state").asText()).isEqualTo("NOT_CERTIFIED");
    }

    @Test void aChangeToTheEnglishOrTheTranslationPutsAReviewedStringBackInReview() throws Exception {
        reviewer();
        owner(post(P + "/hi/submit"), items("common.save", "Save", "सहेजें"), 200);
        member(post(P + "/hi/decision"), decision("common.save", "APPROVE", ""), 200);
        assertThat(owner(post(P + "/hi/submit"), items("common.save", "Save", "सहेजें"), 200).get("unchanged").asInt()).isEqualTo(1);
        JsonNode r = owner(post(P + "/hi/submit"), items("common.save", "Save changes", "सहेजें"), 200);
        assertThat(r.get("backToReview").asInt()).isEqualTo(1);
        assertThat(owner(get(P + "/hi/items?status=IN_REVIEW"), null, 200).get("items")).hasSize(1);
    }

    @Test void glossaryAndLongTextAreCheckedBeforeApproval() throws Exception {
        reviewer();
        owner(post(P + "/hi/glossary"), "{\"term\":\"Invoice\",\"preferred\":\"चालान\",\"note\":\"Finance wording\"}", 200);
        member(post(P + "/hi/glossary"), "{\"term\":\"x\",\"preferred\":\"y\"}", 403);
        assertThat(owner(get(P + "/hi/glossary"), null, 200)).hasSize(1);
        owner(post(P + "/hi/submit"), items("inv.title", "Invoice list", "बिल सूची", "inv.long", "Open", "यह एक बहुत लंबा अनुवाद है जो स्क्रीन पर कट सकता है"), 200);
        assertThat(owner(get(P + "/hi/items"), null, 200).get("items").toString()).contains("चालान");
        assertThat(code(member(post(P + "/hi/decision"), decision("inv.title", "APPROVE", ""), 409))).isEqualTo("GLOSSARY_MISMATCH");
        assertThat(code(member(post(P + "/hi/decision"), decision("inv.title", "APPROVE", ",\"overrideGlossary\":true"), 400))).isEqualTo("NOTE_REQUIRED");
        member(post(P + "/hi/decision"), decision("inv.title", "CORRECT", ",\"corrected\":\"चालान सूची\""), 200);
        assertThat(code(member(post(P + "/hi/decision"), decision("inv.long", "APPROVE", ""), 409))).isEqualTo("UI_CHECK_REQUIRED");
        member(post(P + "/hi/decision"), decision("inv.long", "APPROVE", ",\"uiChecked\":true"), 200);
        owner(delete(P + "/hi/glossary?term=invoice"), null, 200);
        assertThat(owner(get(P + "/hi/glossary"), null, 200)).isEmpty();
    }

    @Test void certificationNeedsEveryStringReviewedAtTheCurrentWordingAndLapsesWhenOneChanges() throws Exception {
        reviewer();
        owner(post(P + "/hi/submit"), items("a.one", "One", "एक", "a.two", "Two", "दो"), 200);
        String certify = "{\"name\":\"Asha Verma\",\"confirmNativeReview\":true,\"keys\":[\"a.one\",\"a.two\"]}";
        owner(post(P + "/hi/certify"), certify, 403);
        assertThat(code(member(post(P + "/hi/certify"), certify.replace("true", "false"), 400))).isEqualTo("CONFIRM_REQUIRED");
        assertThat(code(member(post(P + "/hi/certify"), certify, 409))).isEqualTo("NOT_FULLY_REVIEWED");
        member(post(P + "/hi/decision"), decision("a.one", "APPROVE", ""), 200);
        assertThat(code(member(post(P + "/hi/certify"), certify, 409))).as("one string still unreviewed").isEqualTo("NOT_FULLY_REVIEWED");
        member(post(P + "/hi/decision"), decision("a.two", "APPROVE", ""), 200);
        assertThat(code(member(post(P + "/hi/certify"), certify.replace("\"a.two\"", "\"a.two\",\"a.never\""), 409))).as("a string with no review at all").isEqualTo("NOT_FULLY_REVIEWED");
        JsonNode done = member(post(P + "/hi/certify"), certify, 200);
        assertThat(done.get("state").asText()).isEqualTo("CERTIFIED"); assertThat(done.get("certifiedBy").asText()).isEqualTo("Asha Verma"); assertThat(done.get("certifiedStrings").asInt()).isEqualTo(2);
        assertThat(owner(get(P + "/status"), null, 200).get("te").get("state").asText()).as("other languages are untouched").isEqualTo("NOT_CERTIFIED");
        owner(post(P + "/hi/submit"), items("a.two", "Two things", "दो"), 200);
        assertThat(owner(get(P + "/status"), null, 200).get("hi").get("state").asText()).as("a changed English text lapses the certificate").isEqualTo("LAPSED");
        assertThat(as(otherOwnerToken(), otherWorkspaceId, get(P + "/status"), null, 200).get("hi").get("state").asText()).as("another workspace sees nothing of it").isEqualTo("NOT_CERTIFIED");
    }

    @Test void aSuppliedTranslationCannotBeReviewedByItsOwnSupplier() throws Exception {
        reviewer();
        member(post(P + "/hi/reviewers"), "{\"email\":\"x@y.com\",\"qualification\":\"Native speaker\"}", 403);
        // the owner lists themselves and supplies a human draft: they can't review their own words
        owner(post(P + "/hi/reviewers"), "{\"email\":\"" + ownerEmail + "\",\"qualification\":\"Native Hindi speaker\"}", 200);
        owner(post(P + "/hi/submit"), items("own.key", "Own", "अपना").replace("]}", "],\"origin\":\"HUMAN_DRAFT\"}"), 200);
        assertThat(code(owner(post(P + "/hi/decision"), decision("own.key", "APPROVE", ""), 409))).isEqualTo("OWN_DRAFT");
        member(post(P + "/hi/decision"), decision("own.key", "APPROVE", ""), 200);
    }
}
