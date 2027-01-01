package com.prowosma.backend.crm.support;

import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.crm.support.SupportModels.*;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

import static com.prowosma.backend.crm.support.SupportAdmin.s;

/**
 * Live chat between a signed-in portal customer and agents. The chatbot is opt-in twice (the workspace switches it on and the customer chooses it),
 * answers only from published portal articles (no outside model, nothing invented), and hands over to an agent whenever it has no answer or the customer asks.
 */
@Service
public class SupportChat {
    static final int MAX_MESSAGES = 300;
    private static final Set<String> STOP = Set.of("the", "and", "for", "how", "can", "you", "with", "that", "this", "what", "have", "are", "not", "but", "was", "from", "your", "does", "need", "want", "please", "help", "get");
    private final CrmStore store; private final SupportPortal portal; private final SupportAdmin admin; private final CrmServiceDesk desk; private final CrmAudit audit;

    public SupportChat(CrmStore store, SupportPortal portal, SupportAdmin admin, CrmServiceDesk desk, CrmAudit audit) { this.store = store; this.portal = portal; this.admin = admin; this.desk = desk; this.audit = audit; }

    private Msg msg(Chat c, String from, String author, String body) {
        Msg m = new Msg(); m.setN(c.getMessages().size() + 1); m.setFrom(from); m.setAuthor(author); m.setBody(body); m.setAt(Instant.now()); c.getMessages().add(m); c.setUpdatedAt(m.getAt()); return m;
    }

    private Map<String, Object> view(Chat c, int after) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId()); m.put("status", c.getStatus()); m.put("botOptIn", c.isBotOptIn()); m.put("name", c.getName());
        List<Map<String, Object>> ms = new ArrayList<>();
        for (Msg x : c.getMessages()) if (x.getN() > after) ms.add(Map.of("n", x.getN(), "from", x.getFrom(), "author", "AGENT".equals(x.getFrom()) ? "Support" : s(x.getAuthor()), "body", x.getBody(), "at", x.getAt()));
        m.put("messages", ms);
        return m;
    }

    private Chat mine(SupportPortal.Who w, String id) {
        Chat c = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(w.org()).and("portalUserId").is(w.user().getId())), Chat.class);
        if (c == null) throw CrmException.notFound("chat");
        return c;
    }

    /** True when no hours are set, or when {@code now} falls on a chosen day between opening and closing in the configured zone. */
    static boolean open(SupportModels.ChatHours h, Instant now) {
        if (h == null || h.getDays().isEmpty()) return true;
        java.time.ZonedDateTime z = now.atZone(java.time.ZoneId.of(h.getZone()));
        if (!h.getDays().contains(z.getDayOfWeek().getValue())) return false;
        java.time.LocalTime t = z.toLocalTime();
        return !t.isBefore(java.time.LocalTime.parse(h.getFrom())) && t.isBefore(java.time.LocalTime.parse(h.getTo()));
    }

    // ── customer side ────────────────────────────────────────────────────────
    public Map<String, Object> start(SupportPortal.Who w, boolean botOptIn, String first) {
        if (!w.config().isChatEnabled()) throw CrmException.conflict("CHAT_OFF", "Live chat isn't available right now.");
        Chat open = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(w.org()).and("portalUserId").is(w.user().getId()).and("status").ne("CLOSED")), Chat.class);
        if (open != null) return view(open, 0);
        CrmContact contact = store.mongo().findById(w.user().getContactId(), CrmContact.class);
        Chat c = new Chat(); c.setOrganizationId(w.org()); c.setPortalUserId(w.user().getId()); c.setContactId(w.user().getContactId()); c.setEmail(w.user().getEmail()); c.setName(contact == null ? w.user().getEmail() : s(contact.getDisplayName()));
        c.setCreatedAt(Instant.now());
        boolean bot = botOptIn && w.config().isChatbotEnabled();
        c.setBotOptIn(bot); c.setStatus(bot ? "BOT" : "WAITING");
        boolean closed = !open(w.config().getChatHours(), Instant.now());
        if (closed && !bot) msg(c, "SYSTEM", "System", w.config().getChatHours().getClosedMessage() != null ? w.config().getChatHours().getClosedMessage() : "We're outside chat hours (" + w.config().getChatHours().getFrom() + " to " + w.config().getChatHours().getTo() + ", " + w.config().getChatHours().getZone() + "). Leave your message and we'll reply by e-mail, or raise a request from the portal.");
        else msg(c, "SYSTEM", "System", bot ? "You're chatting with an automated helper that answers from our help articles. Type \"agent\" at any time to talk to a person." : "An agent will join shortly.");
        store.mongo().save(c);
        if (!s(first).isEmpty()) return send(w, c.getId(), first);
        return view(c, 0);
    }

    public Map<String, Object> poll(SupportPortal.Who w, String id, int after) { return view(mine(w, id), after); }

    public Map<String, Object> send(SupportPortal.Who w, String id, String body) {
        Chat c = mine(w, id);
        String b = s(body);
        if (b.isEmpty() || b.length() > 2000) throw CrmException.invalid("Write a message of up to 2,000 characters.");
        if ("CLOSED".equals(c.getStatus())) throw CrmException.conflict("CLOSED", "This chat has ended. Start a new one.");
        if (c.getMessages().size() >= MAX_MESSAGES) throw CrmException.conflict("TOO_LONG", "This chat is very long. Please start a new one or raise a request.");
        msg(c, "VISITOR", c.getName(), b);
        if ("BOT".equals(c.getStatus())) {
            if (b.toLowerCase(Locale.ROOT).matches(".*\\b(agent|human|person|someone)\\b.*")) handoff(c, "Connecting you to an agent. Please wait.");
            else {
                CrmArticle a = best(w.org(), b);
                if (a == null) handoff(c, "I couldn't find an answer in our help articles, so I'm passing you to an agent.");
                else { String t = s(a.getBody()); msg(c, "BOT", "Helper", "From the article \"" + a.getTitle() + "\": " + (t.length() > 600 ? t.substring(0, 600) + "…" : t) + "\n\nType \"agent\" if this doesn't help."); }
            }
        }
        store.mongo().save(c);
        return view(c, 0);
    }

    private void handoff(Chat c, String say) { c.setStatus("WAITING"); msg(c, "SYSTEM", "System", say); }

    public Map<String, Object> askAgent(SupportPortal.Who w, String id) {
        Chat c = mine(w, id);
        if ("BOT".equals(c.getStatus())) { handoff(c, "Connecting you to an agent. Please wait."); store.mongo().save(c); }
        return view(c, 0);
    }

    public Map<String, Object> close(SupportPortal.Who w, String id) {
        Chat c = mine(w, id);
        if (!"CLOSED".equals(c.getStatus())) { c.setStatus("CLOSED"); msg(c, "SYSTEM", "System", "The customer ended the chat."); store.mongo().save(c); }
        return view(c, 0);
    }

    /** The published portal article that best matches the words of the question; nothing is returned unless at least two meaningful words match. */
    CrmArticle best(String org, String question) {
        Set<String> words = new LinkedHashSet<>();
        for (String x : question.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) if (x.length() >= 3 && !STOP.contains(x)) words.add(x);
        CrmArticle best = null; int top = 0;
        for (CrmArticle a : portal.publishedArticles(org)) {
            String title = s(a.getTitle()).toLowerCase(Locale.ROOT), body = s(a.getBody()).toLowerCase(Locale.ROOT);
            int score = 0;
            for (String x : words) { if (title.contains(x)) score += 3; if (body.contains(x)) score += 1; }
            if (score > top) { top = score; best = a; }
        }
        return top >= 4 ? best : null;
    }

    // ── agent side ───────────────────────────────────────────────────────────
    public List<Map<String, Object>> list(CrmContext.Ctx ctx, String status) {
        ctx.require(CrmObject.TICKET, CrmAction.UPDATE);
        Criteria cr = Criteria.where("organizationId").is(ctx.org());
        cr = s(status).isEmpty() ? cr.and("status").ne("CLOSED") : cr.and("status").is(status.toUpperCase(Locale.ROOT));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Chat c : store.mongo().find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "updatedAt")).limit(200), Chat.class)) {
            Map<String, Object> m = view(c, c.getMessages().size() - 1 < 0 ? 0 : c.getMessages().size() - 1);
            m.put("agentEmail", c.getAgentEmail()); m.put("email", c.getEmail()); m.put("ticketId", c.getTicketId()); m.put("updatedAt", c.getUpdatedAt());
            out.add(m);
        }
        return out;
    }

    private Chat agentChat(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.TICKET, CrmAction.UPDATE);
        Chat c = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), Chat.class);
        if (c == null) throw CrmException.notFound("chat");
        return c;
    }

    public Map<String, Object> read(CrmContext.Ctx ctx, String id) {
        Chat c = agentChat(ctx, id);
        Map<String, Object> m = view(c, 0); m.put("agentEmail", c.getAgentEmail()); m.put("email", c.getEmail()); m.put("ticketId", c.getTicketId());
        return m;
    }

    /** Taking a waiting chat is one atomic step, so two agents can't both pick it up. */
    public Map<String, Object> claim(CrmContext.Ctx ctx, String id) {
        agentChat(ctx, id);
        var r = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org()).and("status").is("WAITING")), new Update().set("status", "ACTIVE").set("agentEmail", ctx.email()).set("updatedAt", Instant.now()), Chat.class);
        if (r.getModifiedCount() == 0) throw CrmException.conflict("NOT_WAITING", "Someone else already took this chat, or it isn't waiting.");
        Chat c = agentChat(ctx, id); msg(c, "SYSTEM", "System", "An agent has joined."); store.mongo().save(c);
        return read(ctx, id);
    }

    public Map<String, Object> reply(CrmContext.Ctx ctx, String id, String body) {
        Chat c = agentChat(ctx, id);
        if (!"ACTIVE".equals(c.getStatus()) || !ctx.email().equalsIgnoreCase(s(c.getAgentEmail()))) throw CrmException.conflict("NOT_YOURS", "Take the chat first. Only the agent who took it can reply.");
        String b = s(body);
        if (b.isEmpty() || b.length() > 2000) throw CrmException.invalid("Write a message of up to 2,000 characters.");
        if (c.getMessages().size() >= MAX_MESSAGES) throw CrmException.conflict("TOO_LONG", "This chat is very long. Turn it into a ticket.");
        msg(c, "AGENT", ctx.email(), b); store.mongo().save(c);
        return read(ctx, id);
    }

    public Map<String, Object> end(CrmContext.Ctx ctx, String id) {
        Chat c = agentChat(ctx, id);
        if (!"CLOSED".equals(c.getStatus())) { c.setStatus("CLOSED"); msg(c, "SYSTEM", "System", "The agent ended the chat."); store.mongo().save(c); }
        return read(ctx, id);
    }

    /** Copies the conversation into a new ticket for the customer, so nothing said in chat is lost. */
    public Map<String, Object> toTicket(CrmContext.Ctx ctx, String id) {
        Chat c = agentChat(ctx, id);
        if (c.getTicketId() != null) throw CrmException.conflict("HAS_TICKET", "This chat already has a ticket.");
        StringBuilder d = new StringBuilder();
        for (Msg m : c.getMessages()) if (!"SYSTEM".equals(m.getFrom())) d.append("AGENT".equals(m.getFrom()) ? "Support" : "BOT".equals(m.getFrom()) ? "Helper" : s(c.getName())).append(": ").append(m.getBody()).append("\n");
        String first = c.getMessages().stream().filter(m -> "VISITOR".equals(m.getFrom())).map(Msg::getBody).findFirst().orElse("Chat");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("subject", "Chat: " + (first.length() > 80 ? first.substring(0, 80) : first)); body.put("description", d.length() == 0 ? "Chat with " + c.getName() : d.toString().trim()); body.put("channel", "CHAT"); body.put("contactId", c.getContactId());
        body.put("customFields", new LinkedHashMap<>(Map.of("requesterEmail", s(c.getEmail()), "requesterName", s(c.getName()))));
        CrmTicket t = desk.create(ctx, body);
        c.setTicketId(t.getId()); store.mongo().save(c);
        audit.record(ctx, "CREATE", "CHAT_TICKET", id, Map.of("ticket", Arrays.asList(null, t.getNumber())), null);
        return Map.of("ticketId", t.getId(), "number", s(t.getNumber()));
    }
}
