package com.prowosma.backend.ops;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.model.Workspace;
import com.prowosma.backend.repository.TeamMemberRepository;
import com.prowosma.backend.repository.WorkspaceConfigRepository;
import com.prowosma.backend.repository.WorkspaceRepository;
import com.prowosma.backend.service.VisibilityService;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;

/**
 * Who is calling, in which workspace, and whether they manage the module. The workspace always comes from the signed-in session, never from a request body.
 * Any member of the workspace can read; changes need a workspace owner or admin, or a manager role for that module. Each module has its own feature switch (on unless an admin turns it off).
 */
@Component
public class OpsContext {
    public static final String INVENTORY = "inventory", PROCUREMENT = "procurement", EXPENSE = "expense", ASSETS = "assets", FORMS = "forms", BOARD = "board", COMMERCE = "commerce", MFG = "manufacturing", FIELD = "fieldservice", PLANNING = "planning", DEVQA = "devqa", SUBS = "subscriptions", LOWCODE = "lowcode", SECGOV = "secgov", COMMAND = "command", FLOWS = "flows", HUB = "hub", PREFS = "prefs";

    private final WorkspaceContext workspace;
    private final WorkspaceConfigRepository configs;
    private final WorkspaceRepository workspaces;
    private final TeamMemberRepository members;
    private final VisibilityService visibility;
    private final MongoTemplate mongo;

    @Value("${app.ops.enabled:true}")
    private boolean serverEnabled = true;

    public OpsContext(WorkspaceContext workspace, WorkspaceConfigRepository configs, WorkspaceRepository workspaces, TeamMemberRepository members, VisibilityService visibility, MongoTemplate mongo) {
        this.workspace = workspace; this.configs = configs; this.workspaces = workspaces; this.members = members; this.visibility = visibility; this.mongo = mongo;
    }

    public record Ctx(String org, String email, String module, boolean manager) {
        public void requireManager() { if (!manager) throw OpsException.forbidden("Only managers of this module can do that."); }
    }

    public boolean isOn(String org, String module) {
        if (!serverEnabled || org == null || com.prowosma.backend.config.TenantGate.isSuspended(org) || !com.prowosma.backend.config.TenantGate.inRollout(org, module)) return false;
        try { Document t = mongo.findOne(Query.query(Criteria.where("_id").is(org)), Document.class, "platform_tenants"); if (t != null && t.get("entitledModules") instanceof java.util.List<?> em && !em.contains(module)) return false; } catch (RuntimeException ignored) { /* no plan records: no limit */ }
        return configs.findByWorkspaceId(org).map(c -> c.getFeatureFlags() == null || !Boolean.FALSE.equals(c.getFeatureFlags().get(module))).orElse(true);
    }

    /** Whether this person manages the module in this workspace, worked out from stored roles only (no signed-in request needed): for background jobs acting on someone's behalf. */
    public boolean isManager(String org, String email, String module) {
        if (org == null || email == null || email.isBlank() || !isOn(org, module)) return false;
        String e = email.trim().toLowerCase(Locale.ROOT);
        Optional<Workspace> ws = workspaces.findById(org);
        String role = ws.isPresent() && e.equalsIgnoreCase(ws.get().getOwnerEmail()) ? "OWNER" : members.findAllByEmailAndOrganizationId(email, org).stream().findFirst().map(TeamMember::getRole).orElse("NONE");
        if ("NONE".equals(role)) return false;
        return "OWNER".equals(role) || "ADMIN".equals(role)
                || mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("module").is(module).and("email").is(e)), OpsRole.class)
                || mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("module").is(module).and("email").is(e).and("status").is("ACTIVE").and("expiresOn").gte(java.time.LocalDate.now().toString())), "sg_grants");
    }

    public Ctx of(String email, String module) {
        String org = workspace.getWorkspaceId();
        if (org == null || org.isBlank()) throw OpsException.forbidden("No workspace is selected.");
        if (!isOn(org, module)) throw new OpsException(HttpStatus.NOT_FOUND, "FEATURE_DISABLED", "This isn't turned on for this workspace. An admin can turn it on under Admin Centre → Feature flags (" + module + ").");
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (e.isEmpty()) throw OpsException.forbidden("Sign in first.");
        boolean restricted;
        try { restricted = visibility.isRestricted(); } catch (RuntimeException outsideRequest) { restricted = false; }
        if (restricted) throw OpsException.forbidden("Your access profile doesn't include this.");
        Optional<Workspace> ws = workspaces.findById(org);
        String role;
        if (ws.isPresent() && e.equalsIgnoreCase(ws.get().getOwnerEmail())) role = "OWNER";
        else role = members.findAllByEmailAndOrganizationId(email, org).stream().findFirst().map(TeamMember::getRole).orElse("NONE");
        if ("NONE".equals(role)) throw OpsException.forbidden("You aren't a member of this workspace.");
        boolean manager = "OWNER".equals(role) || "ADMIN".equals(role)
                || mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("module").is(module).and("email").is(e)), OpsRole.class)
                || mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("module").is(module).and("email").is(e).and("status").is("ACTIVE").and("expiresOn").gte(java.time.LocalDate.now().toString())), "sg_grants");
        return new Ctx(org, e, module, manager);
    }
}
