package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.CrmActivity;
import com.prowosma.backend.uma.core.UmaCalendar;
import com.prowosma.backend.uma.core.UmaException;
import com.prowosma.backend.uma.core.UmaGoogleAuth;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Adds a person's planned CRM follow-ups to their own Google Calendar, through the Google connection they already made for the AI Meeting
 * Assistant. One-way and one-time per follow-up: later edits or completion in the CRM are not mirrored, and nothing is read back. No invitations
 * are sent. Only the owner's own follow-ups are ever added, and only to the owner's own calendar.
 */
@Service
public class CrmGoogleCalendar {
    static final int SYNC_LIMIT = 25;
    private final CrmStore store;
    private final CrmAudit audit;
    private final UmaCalendar calendar;
    private final UmaGoogleAuth auth;

    public CrmGoogleCalendar(CrmStore store, CrmAudit audit, UmaCalendar calendar, UmaGoogleAuth auth) { this.store = store; this.audit = audit; this.calendar = calendar; this.auth = auth; }

    public Map<String, Object> status(CrmContext.Ctx ctx) {
        boolean connected = auth.active(ctx.org(), ctx.email());
        boolean scope = connected && auth.hasScope(ctx.org(), ctx.email(), UmaGoogleAuth.CALENDAR_SCOPE);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("providerConfigured", auth.configured()); m.put("connected", connected); m.put("calendarAllowed", scope);
        m.put("ready", scope);
        if (!auth.configured()) m.put("message", "Google isn't set up for this workspace. An admin sets it up for the AI Meeting Assistant.");
        else if (!connected) m.put("message", "Connect your Google account under Connections on the AI Meeting Assistant page.");
        else if (!scope) m.put("message", "Calendar access wasn't granted. Disconnect and connect Google again, and allow Calendar.");
        return m;
    }

    private CrmException problem(UmaException e) {
        CrmException c = new CrmException(e.getStatus(), e.getCode(), e.getMessage());
        if (e.getRecovery() != null) c.with("hint", e.getRecovery());
        return c;
    }

    static boolean eligible(CrmActivity a, String email) {
        return a != null && "PLANNED".equals(a.getStatus()) && a.getDueAt() != null && a.getGoogleEventId() == null && email != null && email.equalsIgnoreCase(a.getOwnerEmail());
    }

    private String title(CrmActivity a) {
        String type = a.getType() == null ? "Follow-up" : a.getType().replace('_', ' ').toLowerCase(Locale.ROOT);
        return (type + ": " + (a.getSubject() == null ? "" : a.getSubject())).trim();
    }

    /** Adds one follow-up. */
    public Map<String, Object> add(CrmContext.Ctx ctx, String activityId, String timezone) {
        ctx.require(CrmObject.ACTIVITY, CrmAction.READ);
        CrmActivity a = store.load(CrmActivity.class, ctx, CrmObject.ACTIVITY, CrmAction.READ, activityId, "activity");
        if (a.getOwnerEmail() == null || !a.getOwnerEmail().equalsIgnoreCase(ctx.email())) throw CrmException.forbidden("You can add only your own follow-ups to your calendar.");
        if (a.getGoogleEventId() != null) throw CrmException.conflict("ALREADY_ON_CALENDAR", "This follow-up is already on your Google Calendar.");
        if (!"PLANNED".equals(a.getStatus()) || a.getDueAt() == null) throw CrmException.conflict("NOT_PLANNED", "Only a planned follow-up with a due time can be added.");
        try {
            UmaCalendar.Event e = calendar.createPlainEvent(ctx.org(), ctx.email(), title(a), a.getDueAt(), a.getDueAt().plusSeconds(1800), timezone, a.getDescription());
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(a.getId()).and("organizationId").is(ctx.org())), new Update().set("googleEventId", e.id()), CrmActivity.class);
            audit.record(ctx, "ADD_TO_GOOGLE_CALENDAR", "ACTIVITY", a.getId(), Map.of(), null);
            Map<String, Object> out = new LinkedHashMap<>(); out.put("added", true); out.put("link", e.htmlLink()); return out;
        } catch (UmaException e) { throw problem(e); }
    }

    /** Adds every planned follow-up of the caller that isn't on the calendar yet (up to {@value #SYNC_LIMIT} per run). Stops at the first Google problem. */
    public Map<String, Object> addAll(CrmContext.Ctx ctx, String timezone) {
        ctx.require(CrmObject.ACTIVITY, CrmAction.READ);
        Criteria c = Criteria.where("organizationId").is(ctx.org()).and("archived").is(false).and("status").is("PLANNED").and("ownerEmail").is(ctx.email()).and("dueAt").gte(Instant.now()).and("googleEventId").is(null);
        List<CrmActivity> todo = store.mongo().find(new Query(c).with(org.springframework.data.domain.Sort.by("dueAt")).limit(SYNC_LIMIT + 1), CrmActivity.class);
        boolean more = todo.size() > SYNC_LIMIT;
        int added = 0;
        String stopped = null;
        for (CrmActivity a : todo.subList(0, Math.min(todo.size(), SYNC_LIMIT))) {
            try { add(ctx, a.getId(), timezone); added++; }
            catch (CrmException e) { stopped = e.getMessage(); break; }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("added", added); out.put("more", more && stopped == null);
        if (stopped != null) out.put("stoppedBecause", stopped);
        out.put("note", "Only upcoming planned follow-ups you own are added, once each. Later changes in the CRM aren't copied to Google.");
        return out;
    }
}
