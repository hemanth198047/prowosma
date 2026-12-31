package com.prowosma.backend.board;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Live whiteboards (BRD-010, phase 1). Off until a manager switches it on for the workspace.
 *
 * What travels over the socket is deliberately small:
 * <ul>
 *   <li><b>"changed" nudges</b>: board id, new revision, who. No board content. Each browser reacts by asking the normal, permission-checked
 *       HTTP endpoint "what changed since revision N", so nobody can read content over the socket that the HTTP side would refuse.</li>
 *   <li><b>cursors and presence</b>: pointer position and "here / still here / left". The sender's identity is taken from the authenticated
 *       connection, never from what the browser says about itself.</li>
 * </ul>
 * Nothing here is stored. Presence is worked out by each browser from the heartbeats it hears, so it also works when several backend
 * instances share a message broker. If the socket is down, the existing polling keeps the board current.
 */
@Service
public class BoardLive {
    private static final Logger LOG = LoggerFactory.getLogger(BoardLive.class);
    static final String SETTINGS = "brd_settings";
    static final long CURSOR_GAP_MS = 50, PRESENCE_GAP_MS = 1000, ENABLED_CACHE_MS = 10_000;
    private final OpsStore store;
    private final ObjectProvider<SimpMessagingTemplate> messaging;
    private final Map<String, Long> lastSent = new ConcurrentHashMap<>();
    private final Map<String, long[]> enabledCache = new ConcurrentHashMap<>(); // boardId -> [expires, enabled(0/1)]
    private final Map<String, String> orgOfBoard = new ConcurrentHashMap<>();

    public BoardLive(OpsStore store, ObjectProvider<SimpMessagingTemplate> messaging) { this.store = store; this.messaging = messaging; }

    // ───────────── the workspace switch ─────────────
    public boolean enabled(String org) {
        Document d = store.mongo().findOne(Query.query(Criteria.where("_id").is(org)), Document.class, SETTINGS);
        return d != null && Boolean.TRUE.equals(d.getBoolean("live"));
    }

    public Map<String, Object> settings(OpsContext.Ctx c) {
        return Map.of("enabled", enabled(c.org()), "canChange", c.manager(), "transport", "WebSocket (STOMP) with polling as the fallback");
    }

    public Map<String, Object> setEnabled(OpsContext.Ctx c, boolean on) {
        c.requireManager();
        store.mongo().upsert(Query.query(Criteria.where("_id").is(c.org())), new Update().set("live", on).set("organizationId", c.org()).set("changedBy", c.email()).set("changedAt", new Date()), SETTINGS);
        enabledCache.clear();
        store.audit(c, "board", "board_live", c.org(), on ? "LIVE_ON" : "LIVE_OFF", on ? "Live whiteboards switched on" : "Live whiteboards switched off");
        return settings(c);
    }

    // ───────────── nudges ─────────────
    /** Tells everyone watching the board that it moved on. Called after the change is saved, never before. */
    public void changed(String org, String boardId, long rev, String by) {
        if (!enabled(org)) return;
        send(boardId, new LinkedHashMap<>(Map.of("type", "CHANGED", "rev", rev, "by", by == null ? "" : by)));
    }

    private void send(String boardId, Map<String, Object> msg) {
        SimpMessagingTemplate t = messaging.getIfAvailable();
        if (t == null) return;
        try { t.convertAndSend("/topic/board/" + boardId, (Object) msg); }
        catch (RuntimeException e) { LOG.warn("Could not push a board message for {}: {}", boardId, e.getMessage()); } // the board keeps working by polling
    }

    // ───────────── cursors and presence (called from the socket handler) ─────────────
    private boolean liveFor(String boardId) {
        long now = System.currentTimeMillis();
        long[] hit = enabledCache.get(boardId);
        if (hit != null && hit[0] > now) return hit[1] == 1;
        Document b = store.mongo().findOne(Query.query(Criteria.where("_id").is(boardId)), Document.class, BoardService.BOARDS);
        boolean on = b != null && enabled(b.getString("organizationId"));
        if (enabledCache.size() > 5000) enabledCache.clear();
        enabledCache.put(boardId, new long[]{now + ENABLED_CACHE_MS, on ? 1 : 0});
        return on;
    }

    /** Which workspace a board belongs to; empty if there is no such board. Used by the socket access rules. */
    public Optional<String> workspaceOf(String boardId) {
        String known = orgOfBoard.get(boardId);
        if (known != null) return Optional.of(known);
        Document b = store.mongo().findOne(Query.query(Criteria.where("_id").is(boardId)), Document.class, BoardService.BOARDS);
        if (b == null) return Optional.empty();
        if (orgOfBoard.size() > 5000) orgOfBoard.clear();
        orgOfBoard.put(boardId, b.getString("organizationId"));
        return Optional.of(b.getString("organizationId"));
    }

    private boolean throttled(String key, long gapMs) {
        long now = System.currentTimeMillis();
        Long last = lastSent.get(key);
        if (last != null && now - last < gapMs) return true;
        if (lastSent.size() > 20_000) lastSent.clear();
        lastSent.put(key, now);
        return false;
    }

    private static Double coord(Object o) {
        try { double d = Double.parseDouble(String.valueOf(o)); return Double.isNaN(d) || d < -100000 || d > 100000 ? null : Math.round(d * 10.0) / 10.0; }
        catch (NumberFormatException e) { return null; }
    }

    /** Returns true if the cursor was passed on. */
    public boolean cursor(String email, String boardId, Map<String, Object> p) {
        if (email == null || !liveFor(boardId) || p == null) return false;
        Double x = coord(p.get("x")), y = coord(p.get("y"));
        if (x == null || y == null || throttled("c|" + boardId + "|" + email, CURSOR_GAP_MS)) return false;
        send(boardId, new LinkedHashMap<>(Map.of("type", "CURSOR", "who", email, "x", x, "y", y)));
        return true;
    }

    /** state is JOIN, BEAT or LEAVE. Returns true if it was passed on. */
    public boolean presence(String email, String boardId, Map<String, Object> p) {
        if (email == null || !liveFor(boardId)) return false;
        String state = p == null ? "" : String.valueOf(p.get("state"));
        if (!Set.of("JOIN", "BEAT", "LEAVE").contains(state)) return false;
        if (!state.equals("LEAVE") && throttled("p|" + boardId + "|" + email, PRESENCE_GAP_MS)) return false;
        send(boardId, new LinkedHashMap<>(Map.of("type", "PRESENCE", "who", email, "state", state)));
        return true;
    }

    static OpsException off() { return OpsException.conflict("LIVE_OFF", "Live whiteboards are switched off for this workspace."); }
}
