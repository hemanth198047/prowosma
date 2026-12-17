package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.AccMemberRole;
import com.prowosma.backend.config.WorkspaceContext;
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

/** Who is calling, in which workspace, with which accounting role. The workspace always comes from the signed-in session, never from a request body. */
@Component
public class AccContext {
    private final WorkspaceContext workspace;
    private final AccFeature feature;
    private final WorkspaceRepository workspaces;
    private final TeamMemberRepository members;
    private final VisibilityService visibility;
    private final MongoTemplate mongo;

    public AccContext(WorkspaceContext workspace, AccFeature feature, WorkspaceRepository workspaces, TeamMemberRepository members, VisibilityService visibility, MongoTemplate mongo) {
        this.workspace = workspace; this.feature = feature; this.workspaces = workspaces; this.members = members; this.visibility = visibility; this.mongo = mongo;
    }

    public record Ctx(String org, String email, AccRole role) {
        public boolean can(AccAction a) { return role.can(a); }
        public void require(AccAction a) {
            if (!role.can(a)) throw AccException.forbidden("Your accounting role doesn't allow you to " + a.name().toLowerCase(Locale.ROOT).replace('_', ' ') + ".");
        }
    }

    public Ctx of(String email) {
        String org = workspace.getWorkspaceId();
        if (org == null || org.isBlank()) throw AccException.forbidden("No workspace is selected.");
        feature.require(org);
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (e.isEmpty()) throw AccException.forbidden("Sign in to use accounting.");
        boolean restricted;
        try { restricted = visibility.isRestricted(); } catch (RuntimeException outsideRequest) { restricted = false; }
        if (restricted) throw AccException.forbidden("Your access profile doesn't include accounting.");

        Optional<Workspace> ws = workspaces.findById(org);
        String workspaceRole;
        if (ws.isPresent() && e.equalsIgnoreCase(ws.get().getOwnerEmail())) workspaceRole = "OWNER";
        else workspaceRole = members.findAllByEmailAndOrganizationId(email, org).stream().findFirst().map(TeamMember::getRole).orElse("NONE");
        if ("NONE".equals(workspaceRole)) throw AccException.forbidden("You aren't a member of this workspace.");

        AccRole role;
        if ("OWNER".equals(workspaceRole) || "ADMIN".equals(workspaceRole)) role = AccRole.ACC_ADMIN;
        else {
            AccMemberRole set = mongo.findOne(Query.query(Criteria.where("organizationId").is(org).and("email").is(e)), AccMemberRole.class);
            role = set == null ? null : AccRole.parse(set.getRole());
            if (role == null) throw AccException.forbidden("You don't have access to accounting yet. A workspace admin can give you a role.");
        }
        return new Ctx(org, e, role);
    }
}
