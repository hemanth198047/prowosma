package com.prowosma.backend.crm.app;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.CrmMemberRole;
import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.model.Workspace;
import com.prowosma.backend.repository.TeamMemberRepository;
import com.prowosma.backend.repository.WorkspaceRepository;
import com.prowosma.backend.service.VisibilityService;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;

/**
 * Who is calling, in which workspace, with which CRM role. The workspace always comes from the signed-in session ({@link WorkspaceContext}),
 * never from the request. Every service starts here, so the feature switch and the permission matrix cannot be skipped.
 */
@Component
public class CrmContext {
    private final WorkspaceContext workspace;
    private final CrmFeature feature;
    private final WorkspaceRepository workspaces;
    private final TeamMemberRepository members;
    private final VisibilityService visibility;
    private final MongoTemplate mongo;

    public CrmContext(WorkspaceContext workspace, CrmFeature feature, WorkspaceRepository workspaces, TeamMemberRepository members, VisibilityService visibility, MongoTemplate mongo) {
        this.workspace = workspace; this.feature = feature; this.workspaces = workspaces; this.members = members; this.visibility = visibility; this.mongo = mongo;
    }

    public record Ctx(String org, String email, CrmRole role) {
        public boolean admin() { return role == CrmRole.CRM_ADMIN; }
        public boolean can(CrmObject o, CrmAction a) { return role.can(o, a); }
        public CrmScope scope(CrmObject o, CrmAction a) { return role.scope(o, a); }

        /** Throws unless the role may take this action on this kind of record at all. */
        public void require(CrmObject o, CrmAction a) {
            if (!role.can(o, a)) throw CrmException.forbidden("Your CRM role doesn't allow you to " + a.name().toLowerCase(Locale.ROOT).replace('_', ' ') + " " + o.name().toLowerCase(Locale.ROOT).replace('_', ' ') + " records.");
        }

        /** The narrowing a query needs for this action: nothing for ALL, "owned by me" for OWN; throws for NONE. */
        public Criteria scopeCriteria(CrmObject o, CrmAction a) {
            CrmScope s = role.scope(o, a);
            if (s == CrmScope.NONE) require(o, a);
            if (s == CrmScope.NONE) throw CrmException.forbidden("Your CRM role doesn't reach these records.");
            return s == CrmScope.ALL ? new Criteria() : Criteria.where("ownerEmail").is(email);
        }

        public boolean reaches(CrmObject o, CrmAction a, String ownerEmail) {
            CrmScope s = role.scope(o, a);
            return s == CrmScope.ALL || (s == CrmScope.OWN && email.equalsIgnoreCase(ownerEmail));
        }
    }

    /** Whether this person is in the workspace right now: its owner, or someone with a member row. The same test forOrg uses to let someone in. */
    public boolean isMember(String org, String email) {
        if (org == null || email == null || email.isBlank()) return false;
        String e = email.trim();
        Optional<Workspace> ws = workspaces.findById(org);
        if (ws.isPresent() && e.equalsIgnoreCase(ws.get().getOwnerEmail())) return true;
        return !members.findAllByEmailAndOrganizationId(e, org).isEmpty() || !members.findAllByEmailAndOrganizationId(e.toLowerCase(Locale.ROOT), org).isEmpty();
    }

    public Ctx of(String email) {
        return forOrg(workspace.getWorkspaceId(), email);
    }

    /** Same checks for a named workspace, for jobs that run outside a request. (An access profile that hides the CRM can only be judged inside a request, so a job does not apply it.) */
    public Ctx forOrg(String org, String email) { return forOrg(org, email, true); }

    /** The CRM rights this person has now, judged on their own membership and role only: the person making the current request (for example an approver with no CRM access) is not the one being checked. */
    public Ctx forSubject(String org, String email) { return forOrg(org, email, false); }

    private Ctx forOrg(String org, String email, boolean applyCallerProfile) {
        if (org == null || org.isBlank()) throw CrmException.forbidden("No workspace is selected.");
        feature.require(org);
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (e.isEmpty()) throw CrmException.forbidden("Sign in to use the CRM.");
        boolean restricted;
        try { restricted = applyCallerProfile && visibility.isRestricted(); } catch (RuntimeException outsideRequest) { restricted = false; }
        if (restricted) throw CrmException.forbidden("Your access profile doesn't include the CRM.");

        Optional<Workspace> ws = workspaces.findById(org);
        String workspaceRole;
        if (ws.isPresent() && e.equalsIgnoreCase(ws.get().getOwnerEmail())) workspaceRole = "OWNER";
        else workspaceRole = members.findAllByEmailAndOrganizationId(email, org).stream().findFirst().map(TeamMember::getRole).orElse("NONE");
        if ("NONE".equals(workspaceRole)) throw CrmException.forbidden("You aren't a member of this workspace.");

        CrmRole role;
        if ("OWNER".equals(workspaceRole) || "ADMIN".equals(workspaceRole)) role = CrmRole.CRM_ADMIN;
        else {
            CrmMemberRole set = mongo.findOne(Query.query(Criteria.where("organizationId").is(org).and("email").is(e)), CrmMemberRole.class);
            role = set != null ? CrmRole.parse(set.getRole(), CrmRole.READ_ONLY) : "VIEWER".equals(workspaceRole) ? CrmRole.READ_ONLY : CrmRole.SALES_REP;
        }
        return new Ctx(org, e, role);
    }
}
