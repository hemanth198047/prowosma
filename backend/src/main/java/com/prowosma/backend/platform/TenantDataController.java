package com.prowosma.backend.platform;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.Workspace;
import com.prowosma.backend.repository.WorkspaceRepository;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Date;
import java.util.Map;
import java.util.UUID;

/** A workspace owner's own copy of their data. Only the workspace owner may take it, and each export is recorded. */
@RestController
@RequestMapping("/api/workspace-data")
public class TenantDataController {
    private final TenantData data; private final WorkspaceContext ctx; private final WorkspaceRepository workspaces; private final MongoTemplate mongo;
    public TenantDataController(TenantData data, WorkspaceContext ctx, WorkspaceRepository workspaces, MongoTemplate mongo) { this.data = data; this.ctx = ctx; this.workspaces = workspaces; this.mongo = mongo; }

    private String ownedWorkspace(Authentication a) {
        String org = ctx.getWorkspaceId();
        Workspace w = org == null ? null : workspaces.findById(org).orElse(null);
        if (w == null || a == null || w.getOwnerEmail() == null || !w.getOwnerEmail().equalsIgnoreCase(a.getName())) throw new ResponseStatusException(org_forbidden(), "Only the workspace owner can export the workspace's data.");
        return org;
    }
    private static org.springframework.http.HttpStatus org_forbidden() { return org.springframework.http.HttpStatus.FORBIDDEN; }

    /** What an export would contain, without producing it. */
    @GetMapping("/export/preview") public Map<String, Object> preview(Authentication a) { String org = ownedWorkspace(a); return Map.of("records", data.counts(org)); }

    /** Written straight to the response (no asynchronous hand-over), so sign-in checks apply exactly as for every other request. */
    @GetMapping("/export")
    public void export(Authentication a, jakarta.servlet.http.HttpServletResponse res) throws java.io.IOException {
        String org = ownedWorkspace(a);
        mongo.insert(new Document("_id", UUID.randomUUID().toString()).append("organizationId", org).append("by", a.getName()).append("at", new Date()), "workspace_exports");
        res.setContentType("application/zip"); res.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"workspace-export.zip\"");
        data.export(org, res.getOutputStream());
    }
}
