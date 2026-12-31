package com.prowosma.backend.board;

import com.prowosma.backend.model.Task;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import com.prowosma.backend.service.TaskService;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Whiteboards. Every change bumps a board revision; people's screens ask for "what changed since revision N" (every few seconds, or when a live "changed" nudge arrives, see BoardLive),
 * so several people can work at once. Live cursors and presence are in BoardLive; richer shared editing (text merging inside one note, shared selections) is not built. A change to an element is accepted only if it was made against the element's latest revision; otherwise the client is told to reload it.
 * Voting dots are capped per person with an atomic counter, and totals stay hidden until voting stops.
 */
@Service
public class BoardService {
    static final String BOARDS = "brd_boards", ELS = "brd_elements", SNAPS = "brd_snapshots", COMMENTS = "brd_comments", VOTES = "brd_votes", VOTERS = "brd_voters";
    private static final Set<String> TYPES = Set.of("STICKY", "SHAPE", "TEXT", "CONNECTOR", "FREEHAND", "IMAGE", "FRAME");
    private static final Pattern COLOR = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final int MAX_ELEMENTS = 3000;
    private final OpsStore store;
    @Autowired(required = false) @Lazy private TaskService tasks;
    @Autowired(required = false) @Lazy private BoardLive live;
    @Autowired(required = false) @Lazy private com.prowosma.backend.files.FilesService files;
    private static final Set<String> IMAGE_TYPES = Set.of("image/png", "image/jpeg", "image/gif", "image/webp");
    static final int AUTO_EVERY = 100, AUTO_KEEP = 20, OVERLAP = 100;

    public BoardService(OpsStore store) { this.store = store; }

    // ───────────── boards ─────────────
    private Document board(OpsContext.Ctx c, String id) { return store.get(c, BOARDS, id, "board"); }

    @SuppressWarnings("unchecked") private static List<String> strs(Object o) { return o == null ? List.of() : (List<String>) o; }

    private boolean canEdit(OpsContext.Ctx c, Document b) {
        if (Boolean.TRUE.equals(b.getBoolean("archived"))) return false;
        return c.manager() || c.email().equals(b.getString("owner")) || strs(b.get("editors")).contains(c.email()) || !Boolean.FALSE.equals(b.getBoolean("openEdit"));
    }
    private void requireEdit(OpsContext.Ctx c, Document b) { if (!canEdit(c, b)) throw OpsException.forbidden("You can view this board but not change it."); }

    private long bump(OpsContext.Ctx c, String boardId) {
        Document d = store.mongo().findAndModify(Query.query(Criteria.where("_id").is(boardId).and("organizationId").is(c.org())), new Update().inc("rev", 1).set("updatedAt", new Date()), FindAndModifyOptions.options().returnNew(true), Document.class, BOARDS);
        if (d == null) throw OpsException.notFound("board");
        return ((Number) d.get("rev")).longValue();
    }

    /** After a change is saved: tell live viewers, and keep an automatic saved version every AUTO_EVERY changes. Neither can fail the change itself. */
    private void done(OpsContext.Ctx c, String boardId, long rev) {
        try { autoSnapshot(c, boardId, rev); } catch (RuntimeException e) { /* the change is saved; a missed automatic version is retried at the next threshold */ }
        if (live != null) live.changed(c.org(), boardId, rev, c.email());
    }

    private void autoSnapshot(OpsContext.Ctx c, String boardId, long rev) {
        Document d = store.mongo().findOne(Query.query(Criteria.where("_id").is(boardId).and("organizationId").is(c.org())), Document.class, BOARDS);
        long last = d == null || d.get("lastAutoRev") == null ? 0 : ((Number) d.get("lastAutoRev")).longValue();
        if (rev - last < AUTO_EVERY) return;
        // claim this threshold first, so two people crossing it together make one version
        Criteria claim = Criteria.where("_id").is(boardId).and("organizationId").is(c.org());
        claim = last == 0 ? claim.and("lastAutoRev").is(null) : claim.and("lastAutoRev").is(last);
        if (store.mongo().updateFirst(Query.query(claim), new Update().set("lastAutoRev", rev), BOARDS).getModifiedCount() != 1) return;
        takeSnapshot(c, boardId, "Automatic save", true, rev);
        List<Document> autos = store.list(c, SNAPS, Criteria.where("boardId").is(boardId).and("auto").is(true), Sort.by(Sort.Direction.DESC, "createdAt"), 500);
        for (int i = AUTO_KEEP; i < autos.size(); i++) store.mongo().remove(Query.query(Criteria.where("_id").is(autos.get(i).getString("_id"))), SNAPS);
    }

    public Map<String, Object> create(OpsContext.Ctx c, Map<String, Object> b) {
        String tpl = oneOf(b, "template", BoardTemplates.LIST.stream().map(t -> t[0]).collect(java.util.stream.Collectors.toSet()), "BLANK");
        Document d = new Document("title", text(b, "title", 120, true)).append("owner", c.email()).append("rev", 0L).append("openEdit", true).append("editors", new ArrayList<String>()).append("archived", false);
        link(c, d, b);
        store.insert(c, BOARDS, d);
        if (!tpl.equals("BLANK")) {
            long rev = bump(c, d.getString("_id")); Map<String, String> ids = new HashMap<>(); List<Document> built = BoardTemplates.build(tpl);
            for (Document e : built) if (e.getString("k") != null) ids.put(e.getString("k"), UUID.randomUUID().toString());
            int layer = 0;
            for (Document e : built) {
                Document x = new Document(e); x.remove("k"); x.put("_id", e.getString("k") != null ? ids.get(e.getString("k")) : UUID.randomUUID().toString());
                if ("CONNECTOR".equals(x.getString("type"))) { x.put("from", ids.get(x.remove("fromK"))); x.put("to", ids.get(x.remove("toK"))); }
                x.put("organizationId", c.org()); x.put("boardId", d.getString("_id")); x.put("rev", rev); x.put("layer", layer++); x.put("deleted", false); x.put("createdBy", c.email());
                store.mongo().insert(x, ELS);
            }
        }
        store.audit(c, "board", "board", d.getString("_id"), "CREATED", tpl);
        return OpsStore.view(store.get(c, BOARDS, d.getString("_id"), "board"));
    }

    private void link(OpsContext.Ctx c, Document d, Map<String, Object> b) {
        if (b.containsKey("projectId")) {
            String p = text(b, "projectId", 80, false);
            if (p != null && !store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(p)), "projects")) throw OpsException.invalid("UNKNOWN_PROJECT", "That project doesn't exist in this workspace.");
            d.put("projectId", p);
        }
    }

    public List<Map<String, Object>> list(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : store.list(c, BOARDS, Criteria.where("archived").is(false), Sort.by(Sort.Direction.DESC, "updatedAt"), 500)) { Map<String, Object> v = OpsStore.view(d); v.put("canEdit", canEdit(c, d)); out.add(v); }
        return out;
    }

    public List<String[]> templates() { return BoardTemplates.LIST; }

    public Map<String, Object> settings(OpsContext.Ctx c, String id, Map<String, Object> b) {
        Document d = board(c, id);
        if (!c.manager() && !c.email().equals(d.getString("owner"))) throw OpsException.forbidden("Only the owner or a manager can change the board's settings.");
        if (b.containsKey("title")) d.put("title", text(b, "title", 120, true));
        if (b.containsKey("openEdit")) d.put("openEdit", Boolean.TRUE.equals(b.get("openEdit")));
        if (b.containsKey("editors")) { List<String> e = new ArrayList<>(); for (Object o : (b.get("editors") instanceof List<?> l ? l : List.of())) { String s = str(o).toLowerCase(Locale.ROOT); if (s.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") && e.size() < 50) e.add(s); } d.put("editors", e); }
        if (Boolean.TRUE.equals(b.get("archive"))) d.put("archived", true);
        link(c, d, b);
        store.save(BOARDS, d);
        return OpsStore.view(d);
    }

    public Map<String, Object> open(OpsContext.Ctx c, String id) {
        Document d = board(c, id);
        Map<String, Object> v = OpsStore.view(d);
        v.put("canEdit", canEdit(c, d));
        v.put("elements", OpsStore.views(store.list(c, ELS, Criteria.where("boardId").is(id).and("deleted").is(false), Sort.by("layer"), MAX_ELEMENTS + 10)));
        v.put("voting", votingView(c, d));
        v.put("live", live != null && live.enabled(c.org()));
        return v;
    }

    /** What changed since revision {@code since}. A browser that is ahead of the board (it was restored, or the browser is stale) or that missed too much is told to start again from the full list. */
    public Map<String, Object> changes(OpsContext.Ctx c, String id, long since) {
        Document d = board(c, id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rev", d.get("rev")); out.put("title", d.getString("title")); out.put("timerEndsAt", d.get("timerEndsAt") instanceof Date t ? t.toInstant().toString() : null); out.put("voting", votingView(c, d));
        long current = ((Number) d.get("rev")).longValue();
        out.put("live", live != null && live.enabled(c.org()));
        if (since > current) { // the browser claims to know a revision the board never reached
            out.put("resync", true);
            out.put("elements", OpsStore.views(store.list(c, ELS, Criteria.where("boardId").is(id).and("deleted").is(false), Sort.by("layer"), MAX_ELEMENTS + 10)));
            return out;
        }
        // A little overlap: a change takes its revision number before it is saved, so one saved a moment after a later one must still be picked up. Browsers ignore what they already have.
        List<Document> list = store.list(c, ELS, Criteria.where("boardId").is(id).and("rev").gt(Math.max(0, since - OVERLAP)), Sort.by("rev"), 2001);
        if (list.size() > 2000) { // too much to send as a patch: tell the browser to reload the whole board
            out.put("resync", true);
            out.put("elements", OpsStore.views(store.list(c, ELS, Criteria.where("boardId").is(id).and("deleted").is(false), Sort.by("layer"), MAX_ELEMENTS + 10)));
            return out;
        }
        out.put("elements", OpsStore.views(list));
        return out;
    }

    // ───────────── elements ─────────────
    private Document clean(OpsContext.Ctx c, Document base, Map<String, Object> b, boolean creating) {
        if (creating) base.put("type", oneOf(b, "type", TYPES, null));
        String type = base.getString("type");
        for (String k : new String[]{"x", "y"}) if (b.containsKey(k) || creating) { double v = toD(b.get(k), k, -100000, 100000); base.put(k, v); }
        for (String k : new String[]{"w", "h"}) if (b.containsKey(k) || (creating && !type.equals("CONNECTOR") && !type.equals("FREEHAND"))) { double v = toD(b.get(k) == null ? 160 : b.get(k), k, 10, 5000); base.put(k, v); }
        if (b.containsKey("text")) { String t = str(b.get("text")); if (t.length() > 2000) throw OpsException.invalid("TOO_LONG", "Text is at most 2,000 characters."); base.put("text", t); }
        if (b.containsKey("color")) { String col = str(b.get("color")); if (!COLOR.matcher(col).matches()) throw OpsException.invalid("INVALID_COLOR", "Use a colour like #fef08a."); base.put("color", col); }
        if (b.containsKey("layer")) base.put("layer", (int) toD(b.get("layer"), "layer", 0, 100000));
        if (b.containsKey("locked")) base.put("locked", Boolean.TRUE.equals(b.get("locked")));
        if (type.equals("SHAPE") && (b.containsKey("shape") || creating)) base.put("shape", oneOf(b, "shape", Set.of("RECT", "ELLIPSE", "DIAMOND"), "RECT"));
        if (type.equals("CONNECTOR") && (creating || b.containsKey("from") || b.containsKey("to"))) {
            for (String k : new String[]{"from", "to"}) {
                String id = str(b.get(k)); if (creating || b.containsKey(k)) { if (!store.mongo().exists(Query.query(Criteria.where("_id").is(id).and("boardId").is(base.getString("boardId")).and("deleted").is(false)), ELS)) throw OpsException.invalid("UNKNOWN_ELEMENT", "A connector must join two things on this board."); base.put(k, id); }
            }
            if (Objects.equals(base.getString("from"), base.getString("to"))) throw OpsException.invalid("SELF_CONNECTOR", "A connector must join two different things.");
        }
        if (type.equals("FREEHAND") && (creating || b.containsKey("points"))) {
            List<List<Double>> pts = new ArrayList<>();
            if (b.get("points") instanceof List<?> l) for (Object o : l) if (o instanceof List<?> p && p.size() == 2) pts.add(List.of(toD(p.get(0), "x", -100000, 100000), toD(p.get(1), "y", -100000, 100000)));
            if (pts.size() < 2 || pts.size() > 800) throw OpsException.invalid("INVALID_DRAWING", "A drawing has between 2 and 800 points.");
            base.put("points", pts);
        }
        if (type.equals("IMAGE") && (creating || b.containsKey("fileId"))) {
            String f = str(b.get("fileId"));
            if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(f)), "file_items")) throw OpsException.invalid("FILE_NOT_FOUND", "Choose an image from the file library.");
            // the person must be allowed to see the file themselves, it must not be in the bin, and it must be a picture a browser can show safely
            if (files != null) {
                Map<String, Object> fv;
                try { fv = files.file(c, f); } catch (OpsException ex) { throw OpsException.invalid("FILE_NOT_FOUND", "Choose an image from the file library."); }
                if (Boolean.TRUE.equals(fv.get("deleted"))) throw OpsException.invalid("FILE_NOT_FOUND", "That file is in the bin.");
                if (!IMAGE_TYPES.contains(String.valueOf(fv.get("contentType")))) throw OpsException.invalid("NOT_AN_IMAGE", "Pick a PNG, JPEG, GIF or WebP picture.");
            }
            base.put("fileId", f);
            base.put("picOk", files != null); // set only when the check above really ran; the board serves a picture only if this is set
        }
        return base;
    }

    private static double toD(Object v, String what, double min, double max) {
        try { double d = Double.parseDouble(str(v)); if (Double.isNaN(d) || d < min || d > max) throw new NumberFormatException(); return Math.round(d * 100.0) / 100.0; }
        catch (NumberFormatException e) { throw OpsException.invalid("INVALID_NUMBER", what + " must be a number between " + (long) min + " and " + (long) max + "."); }
    }

    public Map<String, Object> addElement(OpsContext.Ctx c, String id, Map<String, Object> b) {
        Document bd = board(c, id); requireEdit(c, bd);
        if (store.mongo().count(Query.query(Criteria.where("boardId").is(id).and("deleted").is(false)), ELS) >= MAX_ELEMENTS) throw OpsException.conflict("BOARD_FULL", "A board holds at most " + MAX_ELEMENTS + " items.");
        Document e = new Document("boardId", id).append("deleted", false).append("layer", 0);
        // A browser that was offline, or whose answer got lost, may send the same new item again. With an operation id the item gets a fixed
        // identity, so the second send finds the first instead of making a duplicate (and two sends at once cannot both be saved).
        String opId = b.get("opId") == null ? null : str(b.get("opId"));
        if (opId != null && !opId.matches("^[A-Za-z0-9_-]{8,64}$")) throw OpsException.invalid("INVALID_OPERATION", "The operation id is 8 to 64 letters, digits, - or _.");
        if (opId != null) { e.put("_id", "op:" + id + ":" + c.email() + ":" + opId); e.put("opId", opId); }
        clean(c, e, b, true);
        if (opId != null) {
            Document already = store.mongo().findOne(Query.query(Criteria.where("_id").is(e.getString("_id")).and("organizationId").is(c.org())), Document.class, ELS);
            if (already != null) { Map<String, Object> v = OpsStore.view(already); v.put("replayed", true); return v; }
        }
        long rev = bump(c, id);
        e.put("rev", rev);
        try { store.insert(c, ELS, e); }
        catch (DuplicateKeyException dup) {
            Document already = store.mongo().findOne(Query.query(Criteria.where("_id").is(e.getString("_id")).and("organizationId").is(c.org())), Document.class, ELS);
            if (already == null) throw dup;
            Map<String, Object> v = OpsStore.view(already); v.put("replayed", true); return v;
        }
        done(c, id, rev);
        return OpsStore.view(e);
    }

    public Map<String, Object> changeElement(OpsContext.Ctx c, String id, String eid, Map<String, Object> b) {
        Document bd = board(c, id); requireEdit(c, bd);
        Document e = store.get(c, ELS, eid, "item");
        if (!id.equals(e.getString("boardId")) || Boolean.TRUE.equals(e.getBoolean("deleted"))) throw OpsException.notFound("item");
        if (Boolean.TRUE.equals(e.getBoolean("locked")) && !(b.size() <= 2 && b.containsKey("locked")) ) throw OpsException.conflict("LOCKED", "That item is locked. Unlock it first.");
        long base = b.get("baseRev") == null ? -1 : (long) toD(b.get("baseRev"), "baseRev", 0, 1e15);
        if (base != ((Number) e.get("rev")).longValue()) throw OpsException.conflict("STALE", "Someone changed this item just now. Reloading it.").with("current", OpsStore.view(e));
        Document n = new Document(e); clean(c, n, b, false);
        long rev = bump(c, id); n.put("rev", rev); n.put("updatedAt", new Date());
        long hit = store.mongo().replace(Query.query(Criteria.where("_id").is(eid).and("organizationId").is(c.org()).and("rev").is(e.get("rev"))), n, ELS).getModifiedCount();
        if (hit != 1) {
            Document latest = store.find(c, ELS, eid);
            OpsException stale = OpsException.conflict("STALE", "Someone changed this item just now. Reloading it.");
            throw latest == null ? stale : stale.with("current", OpsStore.view(latest));
        }
        done(c, id, rev);
        return OpsStore.view(n);
    }

    public Map<String, Object> removeElement(OpsContext.Ctx c, String id, String eid) {
        Document bd = board(c, id); requireEdit(c, bd);
        Document e = store.get(c, ELS, eid, "item");
        if (Boolean.TRUE.equals(e.getBoolean("locked"))) throw OpsException.conflict("LOCKED", "That item is locked.");
        long rev = bump(c, id);
        store.mongo().updateMulti(Query.query(Criteria.where("boardId").is(id).and("organizationId").is(c.org()).and("deleted").is(false).orOperator(Criteria.where("_id").is(eid), Criteria.where("from").is(eid), Criteria.where("to").is(eid))), new Update().set("deleted", true).set("rev", rev), ELS);
        done(c, id, rev);
        return Map.of("rev", rev);
    }

    /** The picture of an image item. Anyone who can open the board sees it, whatever the file library says about the file, because it was checked when it was placed. */
    public com.prowosma.backend.files.FilesService.Download image(OpsContext.Ctx c, String id, String eid) {
        board(c, id);
        Document e = store.get(c, ELS, eid, "picture");
        if (!id.equals(e.getString("boardId")) || Boolean.TRUE.equals(e.getBoolean("deleted")) || !"IMAGE".equals(e.getString("type")) || !Boolean.TRUE.equals(e.getBoolean("picOk")) || files == null) throw OpsException.notFound("picture");
        return files.pictureForBoard(c, e.getString("fileId"));
    }

    // ───────────── comments ─────────────
    public Map<String, Object> comment(OpsContext.Ctx c, String id, String eid, Map<String, Object> b) {
        board(c, id);
        store.get(c, ELS, eid, "item");
        Document d = new Document("boardId", id).append("elementId", eid).append("by", c.email()).append("text", text(b, "text", 1000, true)).append("resolved", false);
        store.insert(c, COMMENTS, d);
        return OpsStore.view(d);
    }

    public List<Map<String, Object>> comments(OpsContext.Ctx c, String id) { board(c, id); return OpsStore.views(store.list(c, COMMENTS, Criteria.where("boardId").is(id), Sort.by("createdAt"), 1000)); }

    public Map<String, Object> resolveComment(OpsContext.Ctx c, String cid) {
        Document d = store.get(c, COMMENTS, cid, "comment");
        requireEdit(c, board(c, d.getString("boardId")));
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(cid).and("organizationId").is(c.org())), new Update().set("resolved", true).set("resolvedBy", c.email()), COMMENTS);
        return Map.of("ok", true);
    }

    // ───────────── voting and timer ─────────────
    private Map<String, Object> votingView(OpsContext.Ctx c, Document b) {
        Document v = b.get("voting", Document.class);
        if (v == null) return Map.of("open", false);
        Map<String, Object> out = new LinkedHashMap<>(); boolean open = Boolean.TRUE.equals(v.getBoolean("open")); out.put("open", open); out.put("dots", v.get("dots"));
        Document mine = store.mongo().findOne(Query.query(Criteria.where("_id").is(b.getString("_id") + ":" + c.email())), Document.class, VOTERS);
        out.put("used", mine == null ? 0 : mine.get("used"));
        Map<String, Integer> totals = new LinkedHashMap<>(), own = new LinkedHashMap<>();
        for (Document x : store.mongo().find(Query.query(Criteria.where("boardId").is(b.getString("_id")).and("round").is(v.get("round"))), Document.class, VOTES)) {
            int n = ((Number) x.get("count")).intValue(); totals.merge(x.getString("elementId"), n, Integer::sum);
            if (c.email().equals(x.getString("voter"))) own.merge(x.getString("elementId"), n, Integer::sum);
        }
        out.put("mine", own);
        if (!open) out.put("totals", totals); // everyone's totals are shown only once voting has stopped
        return out;
    }

    public Map<String, Object> votingControl(OpsContext.Ctx c, String id, Map<String, Object> b) {
        Document d = board(c, id); requireEdit(c, d);
        String action = oneOf(b, "action", Set.of("START", "STOP"), null);
        Document cur = d.get("voting", Document.class);
        if (action.equals("START")) {
            int dots = num(b.get("dots") == null ? "5" : b.get("dots"), "Dots", 0, false, true).intValue(); if (dots > 50) throw OpsException.invalid("INVALID_DOTS", "At most 50 dots each.");
            int round = cur == null ? 1 : cur.getInteger("round", 0) + 1;
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org())), new Update().set("voting", new Document("open", true).append("dots", dots).append("round", round)), BOARDS);
        } else {
            if (cur == null || !Boolean.TRUE.equals(cur.getBoolean("open"))) throw OpsException.conflict("NOT_OPEN", "Voting isn't open.");
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org())), new Update().set("voting.open", false), BOARDS);
        }
        nudge(c, id);
        return votingView(c, board(c, id));
    }

    /** A change that does not move the revision (votes) still tells live viewers to look again. */
    private void nudge(OpsContext.Ctx c, String id) {
        if (live == null) return;
        Document d = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org())), Document.class, BOARDS);
        if (d != null) live.changed(c.org(), id, ((Number) d.get("rev")).longValue(), c.email());
    }

    public Map<String, Object> vote(OpsContext.Ctx c, String id, String eid) {
        Document d = board(c, id);
        Document v = d.get("voting", Document.class);
        if (v == null || !Boolean.TRUE.equals(v.getBoolean("open"))) throw OpsException.conflict("NOT_OPEN", "Voting isn't open on this board.");
        if (!store.mongo().exists(Query.query(Criteria.where("_id").is(eid).and("boardId").is(id).and("deleted").is(false).and("type").in("STICKY", "SHAPE", "TEXT")), ELS)) throw OpsException.notFound("item");
        int dots = v.getInteger("dots", 0), round = v.getInteger("round", 1);
        String voterId = id + ":" + c.email();
        try {
            // one dot used, only while fewer than the allowed number are used; the upsert collides if the limit is already reached
            store.mongo().upsert(Query.query(Criteria.where("_id").is(voterId).and("used").lt(dots)), new Update().inc("used", 1).set("boardId", id).set("organizationId", c.org()), VOTERS);
        } catch (DuplicateKeyException e) { throw OpsException.conflict("OUT_OF_DOTS", "You've used all your dots."); }
        store.mongo().upsert(Query.query(Criteria.where("_id").is(id + ":" + round + ":" + eid + ":" + c.email())), new Update().inc("count", 1).set("boardId", id).set("round", round).set("elementId", eid).set("voter", c.email()).set("organizationId", c.org()), VOTES);
        nudge(c, id);
        return votingView(c, board(c, id));
    }

    public Map<String, Object> startTimer(OpsContext.Ctx c, String id, Map<String, Object> b) {
        Document d = board(c, id); requireEdit(c, d);
        Object m = b.get("minutes");
        Date ends = m == null || str(m).isEmpty() ? null : Date.from(Instant.now().plus(num(m, "Minutes", 0, false, true).intValue() > 120 ? 120 : num(m, "Minutes", 0, false, true).intValue(), ChronoUnit.MINUTES));
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org())), ends == null ? new Update().unset("timerEndsAt") : new Update().set("timerEndsAt", ends), BOARDS);
        done(c, id, bump(c, id));
        return Map.of("timerEndsAt", ends == null ? "" : ends.toInstant().toString());
    }

    // ───────────── version history ─────────────
    public Map<String, Object> snapshot(OpsContext.Ctx c, String id, String label) {
        Document d = board(c, id); requireEdit(c, d);
        return takeSnapshot(c, id, label, false, ((Number) d.get("rev")).longValue());
    }

    private Map<String, Object> takeSnapshot(OpsContext.Ctx c, String id, String label, boolean auto, long rev) {
        List<Document> els = store.list(c, ELS, Criteria.where("boardId").is(id).and("deleted").is(false), Sort.by("layer"), MAX_ELEMENTS + 10);
        Document s = new Document("boardId", id).append("label", label == null || label.isBlank() ? "Saved version" : label.trim().substring(0, Math.min(100, label.trim().length()))).append("elements", els).append("count", els.size()).append("rev", rev).append("auto", auto);
        store.insert(c, SNAPS, s);
        return Map.of("id", s.getString("_id"), "label", s.getString("label"), "count", els.size());
    }

    public List<Map<String, Object>> snapshots(OpsContext.Ctx c, String id) {
        board(c, id);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document s : store.list(c, SNAPS, Criteria.where("boardId").is(id), Sort.by(Sort.Direction.DESC, "createdAt"), 100)) out.add(Map.of("id", s.getString("_id"), "label", s.getString("label"), "count", s.get("count"), "by", s.getString("createdBy"), "auto", Boolean.TRUE.equals(s.getBoolean("auto")), "at", ((Date) s.get("createdAt")).toInstant().toString()));
        return out;
    }

    /** Puts a saved version back. The present state is saved first, so the restore can itself be undone. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> restore(OpsContext.Ctx c, String id, String sid) {
        Document d = board(c, id); requireEdit(c, d);
        Document s = store.get(c, SNAPS, sid, "saved version");
        if (!id.equals(s.getString("boardId"))) throw OpsException.notFound("saved version");
        snapshot(c, id, "Before restoring \"" + s.getString("label") + "\"");
        long rev = bump(c, id);
        store.mongo().updateMulti(Query.query(Criteria.where("boardId").is(id).and("organizationId").is(c.org()).and("deleted").is(false)), new Update().set("deleted", true).set("rev", rev), ELS);
        for (Document e : (List<Document>) s.get("elements")) { e.put("deleted", false); e.put("rev", rev); e.put("organizationId", c.org()); store.mongo().save(e, ELS); }
        store.audit(c, "board", "board", id, "RESTORED", s.getString("label"));
        done(c, id, rev);
        return open(c, id);
    }

    // ───────────── conversion and export ─────────────
    public Map<String, Object> toTask(OpsContext.Ctx c, String id, String eid) {
        Document b = board(c, id);
        if (tasks == null) throw OpsException.invalid("UNAVAILABLE", "Tasks aren't available.");
        Document e = store.get(c, ELS, eid, "item");
        String t = str(e.get("text"));
        if (t.isEmpty() || !Set.of("STICKY", "TEXT", "SHAPE").contains(e.getString("type"))) throw OpsException.invalid("NO_TEXT", "Only a note, text or shape with some text can become a task.");
        if (e.get("taskId") != null) throw OpsException.conflict("ALREADY_TASK", "This note was already turned into a task.");
        // claim the note first, so two people clicking together make only one task
        if (store.mongo().updateFirst(Query.query(Criteria.where("_id").is(eid).and("organizationId").is(c.org()).and("taskId").is(null)), new Update().set("taskId", "PENDING"), ELS).getModifiedCount() != 1) throw OpsException.conflict("ALREADY_TASK", "This note was already turned into a task.");
        try {
            Task task = new Task(); task.setTitle(t.length() > 200 ? t.substring(0, 200) : t); task.setDescription("From whiteboard \"" + b.getString("title") + "\""); if (b.getString("projectId") != null) task.setProjectId(b.getString("projectId"));
            String tid = tasks.create(task).getId();
            long rev = bump(c, id);
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(eid)), new Update().set("taskId", tid).set("rev", rev), ELS);
            done(c, id, rev);
            return Map.of("taskId", tid);
        } catch (RuntimeException ex) {
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(eid).and("taskId").is("PENDING")), new Update().unset("taskId"), ELS);
            throw ex;
        }
    }

    public Map<String, Object> export(OpsContext.Ctx c, String id) {
        Map<String, Object> o = open(c, id); o.remove("voting");
        o.put("format", "prowosma-board-v1"); o.put("exportedAt", Instant.now().toString());
        return o;
    }
}
