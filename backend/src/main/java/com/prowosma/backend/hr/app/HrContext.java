package com.prowosma.backend.hr.app;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrMemberRole;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Who is calling, in which workspace, and whether they administer HR. The workspace always comes from the signed-in session, never from a request body. */
@Component
public class HrContext {
    private final WorkspaceContext workspace;
    private final HrFeature feature;
    private final WorkspaceRepository workspaces;
    private final TeamMemberRepository members;
    private final VisibilityService visibility;
    private final MongoTemplate mongo;

    public HrContext(WorkspaceContext workspace, HrFeature feature, WorkspaceRepository workspaces, TeamMemberRepository members, VisibilityService visibility, MongoTemplate mongo) {
        this.workspace = workspace; this.feature = feature; this.workspaces = workspaces; this.members = members; this.visibility = visibility; this.mongo = mongo;
    }

    /** {@code employeeId} is the caller's own employee record, or null when they have none. */
    public record Ctx(String org, String email, boolean admin, String employeeId, boolean workspaceAdmin) {
        public void requireAdmin() { if (!admin) throw HrException.forbidden("Only HR administrators can do that."); }
    }

    public Ctx of(String email) {
        String org = workspace.getWorkspaceId();
        if (org == null || org.isBlank()) throw HrException.forbidden("No workspace is selected.");
        feature.require(org);
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (e.isEmpty()) throw HrException.forbidden("Sign in to use HR.");
        boolean restricted;
        try { restricted = visibility.isRestricted(); } catch (RuntimeException outsideRequest) { restricted = false; }
        if (restricted) throw HrException.forbidden("Your access profile doesn't include HR.");

        Optional<Workspace> ws = workspaces.findById(org);
        String role;
        if (ws.isPresent() && e.equalsIgnoreCase(ws.get().getOwnerEmail())) role = "OWNER";
        else role = members.findAllByEmailAndOrganizationId(email, org).stream().findFirst().map(TeamMember::getRole).orElse("NONE");
        if ("NONE".equals(role)) throw HrException.forbidden("You aren't a member of this workspace.");

        boolean admin = "OWNER".equals(role) || "ADMIN".equals(role)
                || mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("email").is(e).and("role").is("HR_ADMIN")), HrMemberRole.class);
        HrEmployee own = mongo.findOne(Query.query(Criteria.where("organizationId").is(org).and("workEmail").is(e)), HrEmployee.class);
        return new Ctx(org, e, admin, own == null ? null : own.getId(), "OWNER".equals(role) || "ADMIN".equals(role));
    }

    /** Whether this email belongs to a current member of the workspace who is an owner, admin or HR administrator: someone who may be handed an HR task. */
    public boolean isAdminEmail(String org, String email) {
        if (email == null || email.isBlank()) return false;
        String e = email.trim().toLowerCase(java.util.Locale.ROOT);
        Optional<Workspace> ws = workspaces.findById(org);
        if (ws.isPresent() && e.equalsIgnoreCase(ws.get().getOwnerEmail())) return true;
        List<TeamMember> mine = members.findAllByEmailAndOrganizationId(e, org);
        if (mine.isEmpty()) return false;   // a removed member keeps no HR role in practice
        if (mine.stream().anyMatch((m) -> "ADMIN".equals(m.getRole()))) return true;
        return mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("email").is(e).and("role").is("HR_ADMIN")), HrMemberRole.class);
    }

    /** Who to tell when HR has work waiting: the HR administrators who are still members, or the workspace owner when there are none. */
    public List<String> hrContacts(String org) {
        List<String> out = new ArrayList<>();
        for (HrMemberRole r : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("role").is("HR_ADMIN")), HrMemberRole.class))
            if (r.getEmail() != null && !members.findAllByEmailAndOrganizationId(r.getEmail(), org).isEmpty() && !out.contains(r.getEmail())) out.add(r.getEmail());
        if (out.isEmpty()) workspaces.findById(org).map(Workspace::getOwnerEmail).filter(x -> x != null && !x.isBlank()).ifPresent(x -> out.add(x.toLowerCase(java.util.Locale.ROOT)));
        return out;
    }
}
