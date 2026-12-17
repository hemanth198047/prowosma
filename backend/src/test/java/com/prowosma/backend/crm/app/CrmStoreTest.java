package com.prowosma.backend.crm.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Tenant isolation, ownership scope and safe-patch rules of the CRM store, with Mongo mocked (the queries it sends are what is checked). */
class CrmStoreTest {
    MongoTemplate mongo;
    CrmStore store;
    final CrmContext.Ctx rep = new CrmContext.Ctx("orgA", "rep@a.com", CrmRole.SALES_REP);
    final CrmContext.Ctx admin = new CrmContext.Ctx("orgA", "admin@a.com", CrmRole.CRM_ADMIN);
    final CrmContext.Ctx readOnly = new CrmContext.Ctx("orgA", "ro@a.com", CrmRole.READ_ONLY);

    @BeforeEach
    void setUp() {
        mongo = mock(MongoTemplate.class);
        store = new CrmStore(mongo, new ObjectMapper());
    }

    private CrmDeal deal(String owner) { CrmDeal d = new CrmDeal(); d.setId("d1"); d.setOwnerEmail(owner); d.setOrganizationId("orgA"); return d; }

    @Test
    void loadAlwaysFiltersByTheCallersWorkspace() {
        when(mongo.findOne(any(Query.class), eq(CrmDeal.class))).thenReturn(deal("rep@a.com"));
        store.load(CrmDeal.class, rep, CrmObject.DEAL, CrmAction.READ, "d1", "deal");
        ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
        verify(mongo).findOne(q.capture(), eq(CrmDeal.class));
        assertThat(q.getValue().getQueryObject().get("organizationId")).isEqualTo("orgA");
        assertThat(q.getValue().getQueryObject().get("_id")).isEqualTo("d1");
    }

    @Test
    void aRecordThatDoesNotExistInThisWorkspaceIsNotFound() {
        when(mongo.findOne(any(Query.class), eq(CrmDeal.class))).thenReturn(null);
        assertThatThrownBy(() -> store.load(CrmDeal.class, rep, CrmObject.DEAL, CrmAction.READ, "other-tenant-id", "deal"))
                .isInstanceOf(CrmException.class).extracting("code").isEqualTo("NOT_FOUND");
    }

    @Test
    void aRepCannotOpenOrEditAnotherRepsDeal_andItLooksLikeNotFound() {
        when(mongo.findOne(any(Query.class), eq(CrmDeal.class))).thenReturn(deal("someone.else@a.com"));
        assertThatThrownBy(() -> store.load(CrmDeal.class, rep, CrmObject.DEAL, CrmAction.READ, "d1", "deal"))
                .isInstanceOf(CrmException.class).extracting("code").isEqualTo("NOT_FOUND");
    }

    @Test
    void anAdminReachesEveryonesDeals() {
        when(mongo.findOne(any(Query.class), eq(CrmDeal.class))).thenReturn(deal("someone.else@a.com"));
        assertThat(store.load(CrmDeal.class, admin, CrmObject.DEAL, CrmAction.UPDATE, "d1", "deal")).isNotNull();
    }

    @Test
    void readOnlyCannotUpdate_andLeadsAreOffLimits() {
        assertThatThrownBy(() -> store.load(CrmDeal.class, readOnly, CrmObject.DEAL, CrmAction.UPDATE, "d1", "deal")).isInstanceOf(CrmException.class).extracting("code").isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> store.load(CrmLead.class, readOnly, CrmObject.LEAD, CrmAction.READ, "l1", "lead")).isInstanceOf(CrmException.class);
        verifyNoInteractions(mongo);
    }

    @Test
    void listQueriesAreScopedToWorkspaceAndToOwnerForReps() {
        when(mongo.count(any(Query.class), eq(CrmDeal.class))).thenReturn(0L);
        when(mongo.find(any(Query.class), eq(CrmDeal.class))).thenReturn(List.of());
        store.page(CrmDeal.class, rep, CrmObject.DEAL, null, null, List.of(), false, null, true, 0, 25);
        ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
        verify(mongo).count(q.capture(), eq(CrmDeal.class));
        String json = q.getValue().getQueryObject().toJson();
        assertThat(json).contains("orgA").contains("rep@a.com").contains("archived");
    }

    @Test
    void adminListIsNotNarrowedByOwner() {
        when(mongo.count(any(Query.class), eq(CrmDeal.class))).thenReturn(0L);
        when(mongo.find(any(Query.class), eq(CrmDeal.class))).thenReturn(List.of());
        store.page(CrmDeal.class, admin, CrmObject.DEAL, null, null, List.of(), false, null, true, 0, 25);
        ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
        verify(mongo).count(q.capture(), eq(CrmDeal.class));
        assertThat(q.getValue().getQueryObject().toJson()).contains("orgA").doesNotContain("ownerEmail");
    }

    @Test
    void pageSizeIsCapped() {
        when(mongo.count(any(Query.class), eq(CrmDeal.class))).thenReturn(0L);
        when(mongo.find(any(Query.class), eq(CrmDeal.class))).thenReturn(List.of());
        assertThat(store.page(CrmDeal.class, admin, CrmObject.DEAL, null, null, List.of(), false, null, true, 0, 100000).size()).isEqualTo(CrmStore.MAX_PAGE);
    }

    @Test
    void searchTextIsEscapedSoItCannotBeARegexInjection() {
        when(mongo.count(any(Query.class), eq(CrmDeal.class))).thenReturn(0L);
        when(mongo.find(any(Query.class), eq(CrmDeal.class))).thenReturn(List.of());
        assertThatCode(() -> store.page(CrmDeal.class, admin, CrmObject.DEAL, null, ".*(", List.of("name"), false, null, true, 0, 25)).doesNotThrowAnyException();
    }

    @Test
    void insertSetsWorkspaceAndCreatorFromTheSession_notFromTheBody() {
        when(mongo.insert(any(CrmCompany.class))).thenAnswer(i -> i.getArgument(0));
        CrmCompany c = store.create(CrmCompany.class, Map.of("name", "Acme", "organizationId", "orgB", "id", "evil", "createdBy", "x@y.z", "version", 9), Set.of("name"));
        CrmCompany saved = store.insert(c, rep, CrmObject.COMPANY);
        assertThat(saved.getOrganizationId()).isEqualTo("orgA");
        assertThat(saved.getCreatedBy()).isEqualTo("rep@a.com");
        assertThat(saved.getOwnerEmail()).isEqualTo("rep@a.com");
        assertThat(saved.getId()).isNull();
        assertThat(saved.getVersion()).isNull();
    }

    @Test
    void patchIgnoresFieldsThatAreNotWhitelisted_andReportsChanges() {
        CrmCompany c = new CrmCompany(); c.setName("Old"); c.setOrganizationId("orgA"); c.setOwnerEmail("rep@a.com");
        Map<String, Object> changes = store.patch(c, Map.of("name", "New", "organizationId", "orgB", "ownerEmail", "x@y.z"), Set.of("name"));
        assertThat(c.getName()).isEqualTo("New");
        assertThat(c.getOrganizationId()).isEqualTo("orgA");
        assertThat(c.getOwnerEmail()).isEqualTo("rep@a.com");
        assertThat(changes).containsOnlyKeys("name");
    }

    @Test
    void aStaleVersionIsRefusedWith409() {
        CrmCompany c = new CrmCompany(); c.setVersion(3L);
        assertThatThrownBy(() -> store.save(c, rep, 2L)).isInstanceOf(CrmException.class).extracting("code").isEqualTo("STALE_VERSION");
        verify(mongo, never()).save(any(CrmCompany.class));
    }

    @Test
    void anUnreadableBodyGivesAPlainError() {
        CrmDeal d = new CrmDeal();
        assertThatThrownBy(() -> store.patch(d, Map.of("amount", "not a number"), Set.of("amount"))).isInstanceOf(CrmException.class).extracting("code").isEqualTo("INVALID");
    }

    @Test
    void auditDropsSecretLookingFields() {
        CrmAudit audit = new CrmAudit(mongo);
        audit.record(admin, "UPDATE", "COMPANY", "c1", Map.of("name", "x", "apiKey", "S3CRET", "authToken", "T"), null);
        ArgumentCaptor<CrmAuditEvent> e = ArgumentCaptor.forClass(CrmAuditEvent.class);
        verify(mongo).insert(e.capture());
        assertThat(e.getValue().getChanges()).containsOnlyKeys("name");
        assertThat(e.getValue().getOrganizationId()).isEqualTo("orgA");
    }
}
