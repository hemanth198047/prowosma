package com.prowosma.backend.chat;

import com.prowosma.backend.controller.ChannelController;
import com.prowosma.backend.model.Channel;
import com.prowosma.backend.model.ChannelMessage;
import com.prowosma.backend.model.Task;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.repository.ChannelMessageRepository;
import com.prowosma.backend.repository.ChannelRepository;
import com.prowosma.backend.service.TaskService;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Extras around channels and direct messages: pinned and saved messages, unread counts and read receipts, scheduled messages, polls, search, a chosen status,
 * and turning a message into a task. Everything checks the same channel visibility the channel list uses.
 * Not built: voice and video calls, screen sharing, live presence and typing indicators, guests, bots, message retention, moderation tools,
 * voice messages, and conversion to tickets or documents.
 */
@Service
public class ChatService {
    public static final String MODULE = "chat";
    private static final Set<String> STATES = Set.of("AVAILABLE", "BUSY", "AWAY", "DND");

    private final MongoTemplate mongo;
    private final ChannelRepository channels;
    private final ChannelMessageRepository messages;
    private final ChannelController visibility;
    private final TaskService tasks;

    public ChatService(MongoTemplate mongo, ChannelRepository channels, ChannelMessageRepository messages, ChannelController visibility, TaskService tasks) {
        this.mongo = mongo; this.channels = channels; this.messages = messages; this.visibility = visibility; this.tasks = tasks;
    }

    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static Instant at(LocalDateTime t) { return t == null ? null : t.atZone(ZoneId.systemDefault()).toInstant(); }

    private Channel channel(OpsContext.Ctx c, String id) {
        Channel ch = id == null ? null : channels.findById(id).orElse(null);
        if (ch == null || !c.org().equals(ch.getOrganizationId()) || !visibility.canSeeChannel(ch, c.email())) throw OpsException.notFound("channel");
        return ch;
    }

    private ChannelMessage message(OpsContext.Ctx c, String channelId, String messageId) {
        channel(c, channelId);
        ChannelMessage m = messageId == null ? null : messages.findById(messageId).orElse(null);
        if (m == null || !channelId.equals(m.getChannelId()) || !c.org().equals(m.getOrganizationId())) throw OpsException.notFound("message");
        return m;
    }

    private Map<String, Object> msgView(ChannelMessage m) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", m.getId()); v.put("channelId", m.getChannelId()); v.put("author", m.getAuthorName() == null ? m.getAuthorEmail() : m.getAuthorName()); v.put("authorEmail", m.getAuthorEmail()); v.put("content", m.getContent()); v.put("createdAt", m.getCreatedAt()); v.put("pollId", m.getPollId()); v.put("linkedTaskId", m.getLinkedTaskId());
        return v;
    }

    // ───────────── pins ─────────────
    public Map<String, Object> pin(OpsContext.Ctx c, String channelId, String messageId) {
        ChannelMessage m = message(c, channelId, messageId);
        if (mongo.count(Query.query(org(c).and("channelId").is(channelId)), ChatPin.class) >= 50) throw OpsException.conflict("TOO_MANY_PINS", "A channel can have 50 pinned messages. Unpin one first.");
        ChatPin p = new ChatPin(); p.setId(channelId + ":" + messageId); p.setOrganizationId(c.org()); p.setChannelId(channelId); p.setMessageId(messageId); p.setPinnedBy(c.email()); p.setAt(Instant.now());
        try { mongo.insert(p); } catch (DuplicateKeyException already) { /* already pinned */ }
        return msgView(m);
    }

    public void unpin(OpsContext.Ctx c, String channelId, String messageId) { channel(c, channelId); mongo.remove(Query.query(org(c).and("_id").is(channelId + ":" + messageId)), ChatPin.class); }

    public List<Map<String, Object>> pins(OpsContext.Ctx c, String channelId) {
        channel(c, channelId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (ChatPin p : mongo.find(Query.query(org(c).and("channelId").is(channelId)).with(Sort.by(Sort.Direction.DESC, "at")), ChatPin.class)) messages.findById(p.getMessageId()).ifPresent(m -> { Map<String, Object> v = msgView(m); v.put("pinnedBy", p.getPinnedBy()); out.add(v); });
        return out;
    }

    // ───────────── saved ─────────────
    public void save(OpsContext.Ctx c, String channelId, String messageId, String note) {
        message(c, channelId, messageId);
        String n = str(note); if (n.length() > 300) throw OpsException.invalid("INVALID_NOTE", "A note is at most 300 characters.");
        if (mongo.count(Query.query(org(c).and("email").is(c.email())), ChatSaved.class) >= 1000) throw OpsException.conflict("TOO_MANY", "You can save 1,000 messages. Remove some first.");
        ChatSaved s = new ChatSaved(); s.setId(c.email() + ":" + messageId); s.setOrganizationId(c.org()); s.setEmail(c.email()); s.setChannelId(channelId); s.setMessageId(messageId); s.setNote(n.isEmpty() ? null : n); s.setAt(Instant.now());
        mongo.save(s);
    }

    public void unsave(OpsContext.Ctx c, String messageId) { mongo.remove(Query.query(org(c).and("_id").is(c.email() + ":" + messageId)), ChatSaved.class); }

    /** Saved messages that are still there and still visible to the person. */
    public List<Map<String, Object>> saved(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>(); Map<String, Boolean> seen = new HashMap<>();
        for (ChatSaved s : mongo.find(Query.query(org(c).and("email").is(c.email())).with(Sort.by(Sort.Direction.DESC, "at")).limit(500), ChatSaved.class)) {
            boolean ok = seen.computeIfAbsent(s.getChannelId(), id -> channels.findById(id).filter(ch -> c.org().equals(ch.getOrganizationId()) && visibility.canSeeChannel(ch, c.email())).isPresent());
            if (!ok) continue;
            messages.findById(s.getMessageId()).ifPresent(m -> { Map<String, Object> v = msgView(m); v.put("note", s.getNote()); out.add(v); });
        }
        return out;
    }

    // ───────────── unread and read receipts ─────────────
    public void markRead(OpsContext.Ctx c, String channelId) {
        channel(c, channelId);
        ChatRead r = new ChatRead(); r.setId(c.email() + ":" + channelId); r.setOrganizationId(c.org()); r.setEmail(c.email()); r.setChannelId(channelId); r.setReadAt(Instant.now());
        mongo.save(r);
    }

    /** Unread messages per channel the person can see, not counting their own. A channel never opened counts only the last 30 days. */
    public Map<String, Long> unread(OpsContext.Ctx c) {
        Map<String, Instant> read = new HashMap<>();
        for (ChatRead r : mongo.find(Query.query(org(c).and("email").is(c.email())), ChatRead.class)) read.put(r.getChannelId(), r.getReadAt());
        Instant floor = Instant.now().minus(30, ChronoUnit.DAYS);
        Map<String, Long> out = new LinkedHashMap<>();
        for (Channel ch : channels.findByOrganizationId(c.org())) {
            if (ch.isArchived() || !visibility.canSeeChannel(ch, c.email())) continue;
            Instant since = read.getOrDefault(ch.getId(), floor);
            long n = mongo.count(Query.query(org(c).and("channelId").is(ch.getId()).and("createdAt").gt(LocalDateTime.ofInstant(since, ZoneId.systemDefault())).and("authorEmail").ne(c.email())), ChannelMessage.class);
            if (n > 0) out.put(ch.getId(), n);
        }
        return out;
    }

    /** Who has read up to a message. Only in private channels and direct messages, where everyone in it is already known to everyone else. */
    public List<String> readers(OpsContext.Ctx c, String channelId, String messageId) {
        Channel ch = channel(c, channelId);
        if (!ch.isPrivate()) throw OpsException.conflict("NOT_PRIVATE", "Read receipts are only shown in private channels and direct messages.");
        ChannelMessage m = message(c, channelId, messageId);
        Instant sent = at(m.getCreatedAt()); List<String> out = new ArrayList<>();
        for (ChatRead r : mongo.find(Query.query(org(c).and("channelId").is(channelId).and("readAt").gte(sent)), ChatRead.class)) if (!r.getEmail().equalsIgnoreCase(m.getAuthorEmail())) out.add(r.getEmail());
        return out;
    }

    // ───────────── scheduled messages ─────────────
    private Map<String, Object> schedView(ChatScheduled s) { Map<String, Object> m = new LinkedHashMap<>(); m.put("id", s.getId()); m.put("channelId", s.getChannelId()); m.put("content", s.getContent()); m.put("sendAt", s.getSendAt()); m.put("status", s.getStatus()); m.put("failure", s.getFailure()); return m; }

    public Map<String, Object> schedule(OpsContext.Ctx c, String channelId, String content, String sendAtIso, String authorName) {
        Channel ch = channel(c, channelId);
        if (ch.isArchived()) throw OpsException.conflict("ARCHIVED", "This channel is archived.");
        String text = str(content);
        if (text.isEmpty() || text.length() > 4000) throw OpsException.invalid("INVALID_MESSAGE", "Write a message of up to 4,000 characters.");
        Instant when;
        try { when = Instant.parse(sendAtIso); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_TIME", "Send time must be an ISO time such as 2026-12-24T09:00:00Z."); }
        if (when.isBefore(Instant.now().plusSeconds(60)) || when.isAfter(Instant.now().plus(90, ChronoUnit.DAYS))) throw OpsException.invalid("INVALID_TIME", "Pick a time between a minute and 90 days from now.");
        if (mongo.count(Query.query(org(c).and("authorEmail").is(c.email()).and("status").is("PENDING")), ChatScheduled.class) >= 100) throw OpsException.conflict("TOO_MANY", "You have 100 scheduled messages waiting.");
        ChatScheduled s = new ChatScheduled(); s.setId(UUID.randomUUID().toString()); s.setOrganizationId(c.org()); s.setChannelId(channelId); s.setAuthorEmail(c.email()); s.setAuthorName(str(authorName).isEmpty() ? c.email() : str(authorName)); s.setContent(text); s.setSendAt(when); s.setCreatedAt(Instant.now());
        mongo.insert(s);
        return schedView(s);
    }

    public List<Map<String, Object>> scheduled(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ChatScheduled s : mongo.find(Query.query(org(c).and("authorEmail").is(c.email()).and("status").in("PENDING", "FAILED")).with(Sort.by("sendAt")).limit(200), ChatScheduled.class)) out.add(schedView(s));
        return out;
    }

    public void cancelScheduled(OpsContext.Ctx c, String id) {
        ChatScheduled s = mongo.findAndModify(Query.query(org(c).and("_id").is(id).and("authorEmail").is(c.email()).and("status").in("PENDING", "FAILED")), new Update().set("status", "CANCELLED"), FindAndModifyOptions.options().returnNew(true), ChatScheduled.class);
        if (s == null) throw OpsException.conflict("NOT_CANCELLABLE", "That message has already been sent or doesn't exist.");
    }

    /** Sends what is due. Each message is claimed first, so two servers never send it twice. A private channel the author has since left is not posted to. */
    public int sendDue() {
        int sent = 0;
        for (int i = 0; i < 200; i++) {
            ChatScheduled s = mongo.findAndModify(Query.query(Criteria.where("status").is("PENDING").and("sendAt").lte(Instant.now())).with(Sort.by("sendAt")), new Update().set("status", "SENDING"), FindAndModifyOptions.options().returnNew(true), ChatScheduled.class);
            if (s == null) break;
            try {
                Channel ch = channels.findById(s.getChannelId()).orElse(null);
                if (ch == null || ch.isArchived()) { fail(s, "The channel no longer exists or is archived."); continue; }
                if (ch.isPrivate() && !isMember(ch, s.getAuthorEmail())) { fail(s, "You are no longer in this private channel."); continue; }
                ChannelMessage m = new ChannelMessage(); m.setChannelId(ch.getId()); m.setOrganizationId(s.getOrganizationId()); m.setAuthorEmail(s.getAuthorEmail()); m.setAuthorName(s.getAuthorName()); m.setContent(s.getContent()); m.setCreatedAt(LocalDateTime.now());
                ChannelMessage saved = messages.save(m);
                ch.setLastMessageAt(saved.getCreatedAt()); channels.save(ch);
                mongo.updateFirst(Query.query(Criteria.where("_id").is(s.getId())), new Update().set("status", "SENT"), ChatScheduled.class); sent++;
            } catch (RuntimeException e) { fail(s, "It could not be sent."); }
        }
        return sent;
    }

    private void fail(ChatScheduled s, String why) { mongo.updateFirst(Query.query(Criteria.where("_id").is(s.getId())), new Update().set("status", "FAILED").set("failure", why), ChatScheduled.class); }
    private static boolean isMember(Channel ch, String email) {
        if (email == null) return false;
        return email.equalsIgnoreCase(ch.getCreatedBy()) || ch.getMemberEmails() != null && ch.getMemberEmails().stream().anyMatch(email::equalsIgnoreCase);
    }

    // ───────────── polls ─────────────
    @SuppressWarnings("unchecked")
    public Map<String, Object> createPoll(OpsContext.Ctx c, String channelId, Map<String, Object> b, String authorName) {
        Channel ch = channel(c, channelId);
        if (ch.isArchived()) throw OpsException.conflict("ARCHIVED", "This channel is archived.");
        String q = str(b.get("question"));
        if (q.isEmpty() || q.length() > 300) throw OpsException.invalid("INVALID_QUESTION", "Ask a question of up to 300 characters.");
        if (!(b.get("options") instanceof List<?> raw) || raw.size() < 2 || raw.size() > 10) throw OpsException.invalid("INVALID_OPTIONS", "Give 2 to 10 options.");
        ChatPoll p = new ChatPoll(); p.setId(UUID.randomUUID().toString()); p.setOrganizationId(c.org()); p.setChannelId(channelId); p.setQuestion(q); p.setCreatedBy(c.email()); p.setCreatedAt(Instant.now());
        p.setMultiple(Boolean.TRUE.equals(b.get("multiple"))); p.setAnonymous(!Boolean.FALSE.equals(b.get("anonymous")));
        Set<String> seen = new HashSet<>(); int n = 1;
        for (Object o : raw) { String t = str(o); if (t.isEmpty() || t.length() > 100) throw OpsException.invalid("INVALID_OPTIONS", "Each option is 1 to 100 characters."); if (!seen.add(t.toLowerCase(Locale.ROOT))) throw OpsException.invalid("DUPLICATE_OPTION", "Options must differ."); ChatPoll.Option op = new ChatPoll.Option(); op.setId("o" + n++); op.setText(t); p.getOptions().add(op); }
        String closes = str(b.get("closesAt"));
        if (!closes.isEmpty()) { try { p.setClosesAt(Instant.parse(closes)); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_TIME", "Closing time must be an ISO time."); } if (p.getClosesAt().isBefore(Instant.now())) throw OpsException.invalid("INVALID_TIME", "Pick a closing time in the future."); }
        ChannelMessage m = new ChannelMessage(); m.setChannelId(channelId); m.setOrganizationId(c.org()); m.setAuthorEmail(c.email()); m.setAuthorName(str(authorName).isEmpty() ? c.email() : str(authorName)); m.setContent("📊 " + q); m.setCreatedAt(LocalDateTime.now()); m.setPollId(p.getId());
        ChannelMessage saved = messages.save(m);
        p.setMessageId(saved.getId()); mongo.insert(p);
        ch.setLastMessageAt(saved.getCreatedAt()); channels.save(ch);
        return pollView(c, p);
    }

    private boolean open(ChatPoll p) { return !p.isClosed() && (p.getClosesAt() == null || p.getClosesAt().isAfter(Instant.now())); }

    private Map<String, Object> pollView(OpsContext.Ctx c, ChatPoll p) {
        Map<String, Integer> counts = new HashMap<>(); Map<String, List<String>> who = new HashMap<>(); List<String> mine = List.of(); int voters = 0;
        for (ChatVote v : mongo.find(Query.query(org(c).and("pollId").is(p.getId())), ChatVote.class)) {
            voters++; if (v.getEmail().equalsIgnoreCase(c.email())) mine = v.getOptionIds();
            for (String o : v.getOptionIds()) { counts.merge(o, 1, Integer::sum); who.computeIfAbsent(o, k -> new ArrayList<>()).add(v.getEmail()); }
        }
        List<Map<String, Object>> opts = new ArrayList<>();
        for (ChatPoll.Option o : p.getOptions()) { Map<String, Object> m = new LinkedHashMap<>(); m.put("id", o.getId()); m.put("text", o.getText()); m.put("votes", counts.getOrDefault(o.getId(), 0)); if (!p.isAnonymous()) m.put("voters", who.getOrDefault(o.getId(), List.of())); opts.add(m); }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", p.getId()); out.put("channelId", p.getChannelId()); out.put("messageId", p.getMessageId()); out.put("question", p.getQuestion()); out.put("multiple", p.isMultiple()); out.put("anonymous", p.isAnonymous()); out.put("open", open(p)); out.put("closesAt", p.getClosesAt()); out.put("options", opts); out.put("voters", voters); out.put("mine", mine);
        return out;
    }

    public Map<String, Object> poll(OpsContext.Ctx c, String pollId) {
        ChatPoll p = mongo.findOne(Query.query(org(c).and("_id").is(pollId)), ChatPoll.class);
        if (p == null) throw OpsException.notFound("poll");
        channel(c, p.getChannelId());
        return pollView(c, p);
    }

    public Map<String, Object> vote(OpsContext.Ctx c, String pollId, List<String> optionIds) {
        ChatPoll p = mongo.findOne(Query.query(org(c).and("_id").is(pollId)), ChatPoll.class);
        if (p == null) throw OpsException.notFound("poll");
        channel(c, p.getChannelId());
        if (!open(p)) throw OpsException.conflict("POLL_CLOSED", "This poll is closed.");
        if (optionIds == null || optionIds.isEmpty() || (!p.isMultiple() && optionIds.size() > 1)) throw OpsException.invalid("INVALID_VOTE", p.isMultiple() ? "Choose at least one option." : "Choose one option.");
        Set<String> valid = new HashSet<>(); p.getOptions().forEach(o -> valid.add(o.getId()));
        List<String> clean = new ArrayList<>(new LinkedHashSet<>(optionIds));
        if (!valid.containsAll(clean)) throw OpsException.invalid("INVALID_VOTE", "That option isn't in this poll.");
        ChatVote v = new ChatVote(); v.setId(pollId + ":" + c.email()); v.setOrganizationId(c.org()); v.setPollId(pollId); v.setEmail(c.email()); v.setOptionIds(clean); v.setAt(Instant.now());
        mongo.save(v);
        return pollView(c, p);
    }

    public Map<String, Object> closePoll(OpsContext.Ctx c, String pollId) {
        ChatPoll p = mongo.findOne(Query.query(org(c).and("_id").is(pollId)), ChatPoll.class);
        if (p == null) throw OpsException.notFound("poll");
        channel(c, p.getChannelId());
        if (!c.manager() && !c.email().equalsIgnoreCase(p.getCreatedBy())) throw OpsException.forbidden("Only the person who made the poll, or a workspace admin, can close it.");
        p.setClosed(true); mongo.save(p);
        return pollView(c, p);
    }

    // ───────────── search ─────────────
    public List<Map<String, Object>> search(OpsContext.Ctx c, String q, String channelId, String from, String after, String before) {
        String s = str(q);
        if (s.length() < 2 || s.length() > 100) throw OpsException.invalid("INVALID_QUERY", "Search for 2 to 100 characters.");
        Criteria cr = org(c).and("content").regex(Pattern.quote(s), "i");
        if (!str(channelId).isEmpty()) cr = cr.and("channelId").is(channelId);
        if (!str(from).isEmpty()) cr = cr.and("authorEmail").is(from.toLowerCase(Locale.ROOT));
        try {
            if (!str(after).isEmpty() && !str(before).isEmpty()) cr = cr.and("createdAt").gte(LocalDateTime.parse(after + "T00:00:00")).lt(LocalDateTime.parse(before + "T00:00:00"));
            else if (!str(after).isEmpty()) cr = cr.and("createdAt").gte(LocalDateTime.parse(after + "T00:00:00"));
            else if (!str(before).isEmpty()) cr = cr.and("createdAt").lt(LocalDateTime.parse(before + "T00:00:00"));
        } catch (RuntimeException e) { throw OpsException.invalid("INVALID_DATE", "Dates are year-month-day."); }
        Map<String, Boolean> ok = new HashMap<>(); List<Map<String, Object>> out = new ArrayList<>();
        for (ChannelMessage m : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(1000), ChannelMessage.class)) {
            if (!ok.computeIfAbsent(m.getChannelId(), id -> channels.findById(id).filter(ch -> c.org().equals(ch.getOrganizationId()) && visibility.canSeeChannel(ch, c.email())).isPresent())) continue;
            out.add(msgView(m)); if (out.size() >= 100) break;
        }
        return out;
    }

    // ───────────── message to task ─────────────
    public Map<String, Object> toTask(OpsContext.Ctx c, String channelId, String messageId, String title, String projectId) {
        ChannelMessage m = message(c, channelId, messageId);
        if (m.getLinkedTaskId() != null) throw OpsException.conflict("ALREADY_TASK", "This message already became a task.").with("taskId", m.getLinkedTaskId());
        String t = str(title).isEmpty() ? m.getContent().strip() : str(title);
        if (t.length() > 120) t = t.substring(0, 117) + "…";
        if (t.isEmpty()) throw OpsException.invalid("INVALID_TITLE", "Give the task a title.");
        Task task = new Task(); task.setTitle(t); task.setDescription("From a chat message by " + (m.getAuthorName() == null ? m.getAuthorEmail() : m.getAuthorName()) + ":\n\n" + m.getContent()); task.setCreatedBy(c.email());
        if (!str(projectId).isEmpty()) task.setProjectId(str(projectId));
        Task saved = tasks.create(task);
        // claim the link only if nobody else did in the meantime; otherwise this was a double click and the extra task is the cost of not locking
        mongo.updateFirst(Query.query(Criteria.where("_id").is(messageId).and("linkedTaskId").is(null)), new Update().set("linkedTaskId", saved.getId()), ChannelMessage.class);
        return Map.of("taskId", saved.getId(), "title", saved.getTitle());
    }

    // ───────────── status ─────────────
    public Map<String, Object> setStatus(OpsContext.Ctx c, String state, String text, String untilIso) {
        String st = str(state).toUpperCase(Locale.ROOT);
        if (!STATES.contains(st)) throw OpsException.invalid("INVALID_STATE", "Status is AVAILABLE, BUSY, AWAY or DND.");
        String t = str(text); if (t.length() > 100) throw OpsException.invalid("INVALID_TEXT", "The status text is at most 100 characters.");
        Instant until = null;
        if (!str(untilIso).isEmpty()) { try { until = Instant.parse(untilIso); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_TIME", "Use an ISO time."); } if (until.isBefore(Instant.now())) throw OpsException.invalid("INVALID_TIME", "Pick a time in the future."); }
        ChatStatus s = new ChatStatus(); s.setId(c.org() + ":" + c.email()); s.setOrganizationId(c.org()); s.setEmail(c.email()); s.setState(st); s.setText(t.isEmpty() ? null : t); s.setUntil(until);
        mongo.save(s);
        return statusView(s);
    }

    private Map<String, Object> statusView(ChatStatus s) { Map<String, Object> m = new LinkedHashMap<>(); m.put("email", s.getEmail()); m.put("state", s.getState()); m.put("text", s.getText()); m.put("until", s.getUntil()); return m; }

    /** Chosen statuses that haven't run out. People who never set one are simply absent. */
    public List<Map<String, Object>> statuses(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ChatStatus s : mongo.find(Query.query(org(c)).limit(2000), ChatStatus.class)) if (s.getUntil() == null || s.getUntil().isAfter(Instant.now())) out.add(statusView(s));
        return out;
    }
}
