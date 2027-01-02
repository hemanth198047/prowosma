package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.support.SupportAdmin;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.stereotype.Service;
import lombok.Data;

import java.time.Duration;
import java.util.*;

/**
 * Company starter settings. Everything here can be changed later on its own screen. "Apply starter settings" only fills fields that are still empty,
 * so it never overwrites something an admin already chose. The provider choices are recorded only: none of them is connected, and nothing is charged or sent through them.
 */
@Service
public class CompanyDefaults {
    public static final int DEFAULT_GAP_HOURS = 72, MAX_GAP_HOURS = 720;
    static final Map<String, Set<String>> ALLOWED = Map.of(
            "payments", Set.of("TEST", "STRIPE"), "esign", Set.of("BUILT_IN", "TEST"),
            "messaging", Set.of("WHATSAPP", "SMS", "EMAIL"), "cardMachine", Set.of("TEST"));

    @Data @Document("crm_company_defaults")
    public static class Doc { @Id private String id; private int reminderGapHours = DEFAULT_GAP_HOURS; private Map<String, String> providers = new LinkedHashMap<>(); }

    private final CrmStore store; private final CrmAudit audit; private final CrmEmailing emailing; private final SupportAdmin support; private final com.prowosma.backend.subs.StripeTestGateway stripe; private final WhatsAppCloudChannel whatsapp;
    @Value("${app.company-defaults.footer:}") private String footer;
    @Value("${app.company-defaults.chat-zone:Asia/Kolkata}") private String chatZone;
    @Value("${app.company-defaults.chat-from:09:00}") private String chatFrom;
    @Value("${app.company-defaults.chat-to:18:00}") private String chatTo;
    @Value("${app.company-defaults.payments:STRIPE}") private String payments;
    @Value("${app.company-defaults.esign:BUILT_IN}") private String esign;
    @Value("${app.company-defaults.messaging:WHATSAPP}") private String messaging;
    @Value("${app.company-defaults.card-machine:TEST}") private String cardMachine;

    public CompanyDefaults(CrmStore store, CrmAudit audit, CrmEmailing emailing, SupportAdmin support, com.prowosma.backend.subs.StripeTestGateway stripe, WhatsAppCloudChannel whatsapp) { this.whatsapp = whatsapp; this.store = store; this.audit = audit; this.emailing = emailing; this.support = support; this.stripe = stripe; }

    private Doc doc(String org) { Doc d = store.mongo().findById(org, Doc.class); if (d == null) { d = new Doc(); d.setId(org); } return d; }
    /** How long a contract's signers are left alone between e-mailed reminders. */
    public Duration reminderGap(String org) { return Duration.ofHours(doc(org).getReminderGapHours()); }

    public Map<String, Object> view(CrmContext.Ctx ctx) {
        Doc d = doc(ctx.org());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("reminderGapHours", d.getReminderGapHours());
        m.put("providers", d.getProviders());
        m.put("stripeDestinationId", stripe.destinationId(ctx.org())); m.put("stripeDestinations", stripe.candidates(ctx.org()));
        m.put("whatsapp", whatsapp.view(ctx.org()));
        m.put("providerNote", "These choices are only recorded. Stripe works in TEST mode only (an approved api.stripe.com destination with an sk_test_ key), and you switch it on where the payment gateway is chosen. WhatsApp sends only once you connect and switch it on below (until then messages are recorded, not sent). E-signature and card-machine choices are recorded only.");
        m.put("starter", Map.of("footer", footer, "chatHours", chatFrom + "-" + chatTo + " Mon-Fri " + chatZone, "reminderGapHours", DEFAULT_GAP_HOURS,
                "providers", starterProviders()));
        return m;
    }

    private Map<String, String> starterProviders() { Map<String, String> p = new LinkedHashMap<>(); p.put("payments", payments); p.put("esign", esign); p.put("messaging", messaging); p.put("cardMachine", cardMachine); return p; }

    public Map<String, Object> save(CrmContext.Ctx ctx, Map<String, Object> b) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can change the company settings.");
        Doc d = doc(ctx.org());
        if (b.get("reminderGapHours") instanceof Number n) {
            if (n.intValue() < 1 || n.intValue() > MAX_GAP_HOURS) throw CrmException.invalid("The reminder gap is 1 to " + MAX_GAP_HOURS + " hours.");
            d.setReminderGapHours(n.intValue());
        }
        if (b.containsKey("stripeDestinationId")) {
            String why = stripe.setDestination(ctx.org(), b.get("stripeDestinationId") == null ? null : String.valueOf(b.get("stripeDestinationId")).trim());
            if (why != null) throw CrmException.invalid(why);
        }
        if (b.get("whatsapp") instanceof Map<?, ?> wm) {
            @SuppressWarnings("unchecked") Map<String, Object> w = (Map<String, Object>) wm;
            whatsapp.save(ctx.org(), ctx.email(), w);
        }
        if (b.get("providers") instanceof Map<?, ?> pm) {
            for (Map.Entry<?, ?> e : pm.entrySet()) {
                String k = String.valueOf(e.getKey()), v = String.valueOf(e.getValue()).trim().toUpperCase(Locale.ROOT);
                Set<String> ok = ALLOWED.get(k);
                if (ok == null) throw CrmException.invalid("Unknown provider kind \"" + k + "\".");
                if (!v.isEmpty() && !ok.contains(v)) throw CrmException.invalid("Choose one of " + new TreeSet<>(ok) + " for " + k + ".");
                if (v.isEmpty()) d.getProviders().remove(k); else d.getProviders().put(k, v);
            }
        }
        store.mongo().save(d);
        audit.record(ctx, "UPDATE", "COMPANY_DEFAULTS", ctx.org(), Map.of("reminderGapHours", Arrays.asList(null, d.getReminderGapHours())), null);
        return view(ctx);
    }

    /** Fills only what is empty: the e-mail footer, the support chat hours, the reminder gap (if never set) and the provider choices. */
    public Map<String, Object> applyStarter(CrmContext.Ctx ctx) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can apply the starter settings.");
        List<String> applied = new ArrayList<>(), kept = new ArrayList<>();
        if (footer != null && !footer.isBlank()) {
            if (emailing.settings(ctx.org()).getPostalAddress() == null) { emailing.saveSettings(ctx, Map.of("postalAddress", footer.trim())); applied.add("E-mail footer"); } else kept.add("E-mail footer");
        }
        if (support.config(ctx.org()).getChatHours() == null) {
            Map<String, Object> h = new LinkedHashMap<>(); h.put("days", List.of(1, 2, 3, 4, 5)); h.put("from", chatFrom); h.put("to", chatTo); h.put("zone", chatZone);
            support.saveConfig(ctx, Map.of("chatHours", h)); applied.add("Support chat hours");
        } else kept.add("Support chat hours");
        Doc d = doc(ctx.org());
        if (store.mongo().findById(ctx.org(), Doc.class) == null) { d.setReminderGapHours(DEFAULT_GAP_HOURS); applied.add("Reminder gap"); } else kept.add("Reminder gap");
        if (d.getProviders().isEmpty()) { starterProviders().forEach((k, v) -> { if (ALLOWED.get(k).contains(v)) d.getProviders().put(k, v); }); applied.add("Provider choices (recorded only)"); } else kept.add("Provider choices");
        store.mongo().save(d);
        audit.record(ctx, "UPDATE", "COMPANY_DEFAULTS", ctx.org(), Map.of("applied", Arrays.asList(null, String.join(", ", applied))), null);
        Map<String, Object> out = new LinkedHashMap<>(view(ctx)); out.put("applied", applied); out.put("kept", kept);
        return out;
    }
}
