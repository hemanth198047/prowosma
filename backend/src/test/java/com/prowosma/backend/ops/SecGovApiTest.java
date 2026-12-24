package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** SEC-010: policies and acknowledgements, data register, privacy deadlines, security incidents, risks, backup records, compliance frameworks that need an official source, sensitive-operation approvals, and tamper-evident audit seals. */
class SecGovApiTest extends OpsApiTestBase {
    static final String G = "/api/secgov";

    @BeforeEach void clean() {
        for (var n : mongoTemplate.getDb().listCollectionNames()) if (n.startsWith("sg_")) mongoTemplate.remove(new Query(), n);
    }

    @Test void aPolicyIsPublishedPerVersionAndEveryoneAcknowledgesEachVersionOnce() throws Exception {
        member(post(G + "/policies"), "{\"title\":\"x\",\"body\":\"y\"}", 403);
        String id = owner(post(G + "/policies"), "{\"title\":\"Acceptable use\",\"body\":\"Be careful with data.\"}", 201).get("id").asText();
        assertThat(member(post(G + "/policies/" + id + "/acknowledge"), null, 409).get("code").asText()).isEqualTo("NOT_PUBLISHED");
        owner(post(G + "/policies/" + id + "/publish"), null, 200);
        assertThat(member(get(G + "/policies"), null, 200)).as("members see published policies").hasSize(1);
        member(post(G + "/policies/" + id + "/acknowledge"), null, 200);
        assertThat(owner(get(G + "/policies/" + id + "/pending"), null, 200).toString()).doesNotContain("member@test.com");
        member(post(G + "/policies/" + id + "/acknowledge"), null, 200);
        owner(put(G + "/policies/" + id), "{\"title\":\"Acceptable use\",\"body\":\"Be careful with data and devices.\"}", 200);
        assertThat(member(get(G + "/policies"), null, 200)).as("an edited policy is a draft again, hidden from members").isEmpty();
        owner(post(G + "/policies/" + id + "/publish"), null, 200);
        assertThat(owner(get(G + "/policies/" + id + "/pending"), null, 200).toString()).as("version 2 needs a new acknowledgement").contains("member@test.com");
    }

    @Test void personalDataNeedsARetentionPeriodAndPrivacyRequestsKeepTheirDeadlineAndSteps() throws Exception {
        assertThat(owner(post(G + "/data-register"), "{\"name\":\"Customers\",\"classification\":\"CONFIDENTIAL\",\"personalData\":true,\"owner\":\"DPO\"}", 400).get("code").asText()).isIn("RETENTION_REQUIRED", "MISSING_NUMBER");
        owner(post(G + "/data-register"), "{\"name\":\"Customers\",\"classification\":\"CONFIDENTIAL\",\"personalData\":true,\"owner\":\"DPO\",\"retentionDays\":365,\"afterRetention\":\"DELETE\"}", 201);
        member(get(G + "/data-register"), null, 403);
        assertThat(owner(post(G + "/privacy"), "{\"type\":\"ACCESS\",\"subjectName\":\"Asha\",\"subjectEmail\":\"A@X.test\",\"receivedOn\":\"2026-03-01\"}", 409).get("code").asText()).as("deadline must be configured, never guessed").isEqualTo("DEADLINE_NOT_SET");
        owner(put(G + "/privacy-days"), "{\"days\":0}", 400);
        owner(put(G + "/privacy-days"), "{\"days\":30}", 200);
        JsonNode pr = owner(post(G + "/privacy"), "{\"type\":\"ACCESS\",\"subjectName\":\"Asha\",\"subjectEmail\":\"A@X.test\",\"receivedOn\":\"2026-03-01\"}", 201);
        assertThat(pr.get("dueOn").asText()).isEqualTo("2026-03-31");
        assertThat(pr.get("number").asText()).isEqualTo("PR-0001");
        assertThat(pr.get("subjectEmail").asText()).isEqualTo("a@x.test");
        String id = pr.get("id").asText();
        assertThat(owner(post(G + "/privacy/" + id + "/step"), "{\"to\":\"COMPLETED\",\"note\":\"all done now\"}", 409).get("code").asText()).isEqualTo("WRONG_STEP");
        owner(post(G + "/privacy/" + id + "/step"), "{\"to\":\"VERIFYING_IDENTITY\"}", 200);
        owner(post(G + "/privacy/" + id + "/step"), "{\"to\":\"IN_PROGRESS\"}", 200);
        assertThat(owner(post(G + "/privacy/" + id + "/step"), "{\"to\":\"COMPLETED\",\"note\":\"x\"}", 400).get("code").asText()).isEqualTo("NOTE_REQUIRED");
        assertThat(owner(post(G + "/privacy/" + id + "/step"), "{\"to\":\"COMPLETED\",\"note\":\"Copy of data sent\"}", 200).get("status").asText()).isEqualTo("COMPLETED");
    }

    @Test void aSecurityIncidentCannotCloseWithoutRootCauseAndANotificationDecisionWhenPersonalDataWasInvolved() throws Exception {
        JsonNode i = member(post(G + "/incidents"), "{\"title\":\"Lost laptop\",\"category\":\"LOST_DEVICE\",\"severity\":\"HIGH\",\"personalDataInvolved\":true}", 201);
        String id = i.get("id").asText();
        assertThat(member(get(G + "/incidents"), null, 200)).as("a reporter sees their own").hasSize(1);
        member(post(G + "/incidents/" + id + "/step"), "{\"to\":\"TRIAGED\",\"note\":\"x\"}", 403);
        owner(post(G + "/incidents/" + id + "/step"), "{\"to\":\"CONTAINED\",\"note\":\"skip\"}", 409);
        for (String to : new String[]{"TRIAGED", "CONTAINED", "RESOLVED"}) owner(post(G + "/incidents/" + id + "/step"), "{\"to\":\"" + to + "\",\"note\":\"handled\"}", 200);
        assertThat(owner(post(G + "/incidents/" + id + "/step"), "{\"to\":\"CLOSED\",\"note\":\"done\"}", 409).get("code").asText()).isEqualTo("ROOT_CAUSE_REQUIRED");
        owner(put(G + "/incidents/" + id + "/facts"), "{\"rootCause\":\"Unencrypted disk\"}", 200);
        assertThat(owner(post(G + "/incidents/" + id + "/step"), "{\"to\":\"CLOSED\",\"note\":\"done\"}", 409).get("code").asText()).isEqualTo("NOTIFICATION_DECISION_REQUIRED");
        owner(put(G + "/incidents/" + id + "/facts"), "{\"notificationDecision\":\"Regulator informed; no customers affected\"}", 200);
        assertThat(owner(post(G + "/incidents/" + id + "/step"), "{\"to\":\"CLOSED\",\"note\":\"done\"}", 200).get("status").asText()).isEqualTo("CLOSED");
    }

    @Test void riskScoresBackupRecordsAndFrameworksNeedTheirEvidenceAndSources() throws Exception {
        owner(post(G + "/risks"), "{\"title\":\"Vendor outage\",\"likelihood\":3,\"impact\":3,\"owner\":\"CTO\",\"treatment\":\"ACCEPT\"}", 201);
        assertThat(owner(post(G + "/risks"), "{\"title\":\"Data loss\",\"likelihood\":5,\"impact\":4,\"owner\":\"CTO\",\"treatment\":\"MITIGATE\"}", 400).get("code").asText()).as("5 x 4 = 20 needs a plan").isEqualTo("PLAN_REQUIRED");
        assertThat(owner(get(G + "/risks"), null, 200).get(0).get("score").asInt()).isEqualTo(9);
        assertThat(owner(post(G + "/backups"), "{\"kind\":\"RESTORE_TEST\",\"system\":\"Main DB\",\"performedBy\":\"ops@t.test\",\"performedOn\":\"2026-01-10\",\"result\":\"FAIL\"}", 400).get("code").asText()).isEqualTo("NOTES_REQUIRED");
        owner(post(G + "/backups"), "{\"kind\":\"BACKUP\",\"system\":\"Main DB\",\"performedBy\":\"ops@t.test\",\"performedOn\":\"2026-01-10\",\"result\":\"PASS\"}", 201);
        assertThat(owner(get(G + "/backups?restoreTestEveryDays=90"), null, 200).get("restoreTestOverdue")).as("never restore-tested").hasSize(1);
        owner(post(G + "/backups"), "{\"kind\":\"RESTORE_TEST\",\"system\":\"Main DB\",\"performedBy\":\"ops@t.test\",\"performedOn\":\"" + java.time.LocalDate.now() + "\",\"result\":\"PASS\"}", 201);
        assertThat(owner(get(G + "/backups?restoreTestEveryDays=90"), null, 200).get("restoreTestOverdue")).isEmpty();

        assertThat(owner(post(G + "/frameworks"), "{\"name\":\"ISO 27001\",\"verifiedOn\":\"2026-01-01\"}", 400).get("code").asText()).as("no requirements without an official source").isEqualTo("SOURCE_REQUIRED");
        owner(post(G + "/frameworks"), "{\"name\":\"ISO 27001\",\"sourceUrl\":\"http://insecure\",\"verifiedOn\":\"2026-01-01\"}", 400);
        String fid = owner(post(G + "/frameworks"), "{\"name\":\"Internal baseline\",\"sourceUrl\":\"https://example.org/standard\",\"verifiedOn\":\"2026-01-01\"}", 201).get("id").asText();
        assertThat(owner(post(G + "/frameworks/" + fid + "/controls"), "{\"code\":\"A.1\",\"title\":\"Access control\",\"status\":\"NOT_APPLICABLE\"}", 400).get("code").asText()).isEqualTo("JUSTIFICATION_REQUIRED");
        owner(post(G + "/frameworks/" + fid + "/controls"), "{\"code\":\"A.2\",\"title\":\"Backups\",\"status\":\"IMPLEMENTED\"}", 200);
        JsonNode fw = owner(get(G + "/frameworks"), null, 200).get(0);
        assertThat(fw.get("implemented").asInt()).isEqualTo(1);
        assertThat(fw.get("implementedWithCurrentEvidence").asInt()).as("implemented but no evidence yet").isZero();
        owner(post(G + "/frameworks/" + fid + "/controls/A.2/evidence"), "{\"title\":\"Restore test report\",\"ref\":\"https://example.org/report\"}", 200);
        assertThat(owner(get(G + "/frameworks"), null, 200).get(0).get("implementedWithCurrentEvidence").asInt()).isEqualTo(1);
        assertThat(owner(get(G + "/frameworks"), null, 200).get(0).get("note").asText()).contains("not an audit result or a certification");
    }

    @Test void sensitiveOperationsNeedAnotherManagerAndTheAuditTrailCanBeSealedAndTamperIsDetected() throws Exception {
        String a = owner(post(G + "/approvals"), "{\"action\":\"EXPORT_ALL_DATA\",\"description\":\"Quarterly export for auditors\"}", 201).get("id").asText();
        assertThat(owner(post(G + "/approvals/" + a + "/approve"), null, 409).get("code").asText()).isEqualTo("OWN_REQUEST");
        assertThat(admin(post(G + "/approvals/" + a + "/reject"), "{}", 400).get("code").asText()).isEqualTo("REASON_REQUIRED");
        assertThat(admin(post(G + "/approvals/" + a + "/approve"), null, 200).get("status").asText()).isEqualTo("APPROVED");
        admin(post(G + "/approvals/" + a + "/approve"), null, 409);
        owner(post(G + "/approvals"), "{\"action\":\"DO_ANYTHING\",\"description\":\"x\"}", 400);

        assertThat(owner(post(G + "/audit/seal"), null, 409).get("code").asText()).as("nothing to seal on a fresh trail").isNotBlank();
        mongoTemplate.getCollection("ops_audit").insertOne(new org.bson.Document("_id", "a1").append("organizationId", workspaceId).append("module", "x").append("action", "CREATED").append("refId", "r1").append("by", "o@t.test").append("at", new java.util.Date(System.currentTimeMillis() - 5000)));
        assertThat(owner(post(G + "/audit/seal"), null, 200).get("entries").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(owner(get(G + "/audit/verify"), null, 200).get("intact").asBoolean()).isTrue();
        mongoTemplate.updateFirst(new Query(Criteria.where("_id").is("a1")), new Update().set("action", "DELETED"), "ops_audit");
        JsonNode bad = owner(get(G + "/audit/verify"), null, 200);
        assertThat(bad.get("intact").asBoolean()).as("an entry was changed after sealing").isFalse();
        assertThat(bad.get("problems").toString()).contains("changed after sealing");
        member(post(G + "/audit/seal"), null, 403);
        assertThat(as(otherOwnerToken(), otherWorkspaceId, get(G + "/audit/verify"), null, 200).get("sealsChecked").asInt()).as("another workspace's seals are separate").isZero();
    }
}
