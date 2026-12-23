package com.prowosma.backend.hub;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Integration hub: a catalogue of the providers in the requirements, each with an honest adapter status, plus per-workspace configuration
 * (direction, field mapping, non-secret settings). Secrets are never stored in the database: they come from server environment variables, and this
 * service only reports whether they are present. A provider is "live" only when its adapter exists AND its variables are present.
 * Live verification is pending for every provider: nothing here has been tested against a real account.
 * Not built: OAuth flows, token refresh, sync engines and webhooks for providers marked NOT_BUILT.
 */
@Service
public class HubService {
    public record Provider(String key, String name, String category, String auth, String adapter, String setupUrl, List<String> credentials, String purpose) {
        public List<String> envVars() { List<String> o = new ArrayList<>(); for (String c : credentials) if (!c.equals("PROVIDER_SPECIFIC")) o.add("PROWOSMA_" + key.toUpperCase(Locale.ROOT) + "_" + c); return o; }
    }
    private static final Pattern SECRETY = Pattern.compile("(?i).*(secret|password|token|apikey|api_key|private|credential|bearer).*");
    private final OpsStore store;
    private final List<Provider> providers = new ArrayList<>();
    public HubService(OpsStore store) {
        this.store = store;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(getClass().getResourceAsStream("/hub/providers.txt"), StandardCharsets.UTF_8))) {
            String line; while ((line = r.readLine()) != null) { if (line.isBlank() || line.startsWith("#")) continue; String[] p = line.split("\\|", -1); providers.add(new Provider(p[0], p[1], p[2], p[3], p[4], p[5], Arrays.asList(p[6].split(",")), p[7])); }
        } catch (Exception e) { throw new IllegalStateException("Could not read the provider list", e); }
    }
    private Provider provider(String key) { return providers.stream().filter(p -> p.key().equals(key)).findFirst().orElseThrow(() -> OpsException.notFound("provider")); }
    private static boolean present(String env) { String v = System.getenv(env); return v != null && !v.isBlank(); }

    public List<Map<String, Object>> catalogue(OpsContext.Ctx c) {
        Map<String, Document> conns = new HashMap<>(); for (Document d : store.list(c, "hub_connections", null, null, 200)) conns.put(d.getString("provider"), d);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Provider p : providers) {
            List<String> missing = new ArrayList<>(); for (String e : p.envVars()) if (!present(e)) missing.add(e); boolean adapter = !p.adapter().equals("NOT_BUILT"); Document cn = conns.get(p.key());
            Map<String, Object> m = new LinkedHashMap<>(); m.put("key", p.key()); m.put("name", p.name()); m.put("category", p.category()); m.put("auth", p.auth()); m.put("adapter", p.adapter()); m.put("purpose", p.purpose()); m.put("setupUrl", p.setupUrl().isEmpty() ? null : p.setupUrl());
            m.put("credentialsPresent", missing.isEmpty() && !p.envVars().isEmpty()); m.put("missingVariables", c.manager() ? missing : List.of()); m.put("live", adapter && missing.isEmpty() && !p.envVars().isEmpty()); m.put("liveVerification", "PENDING");
            m.put("connection", cn == null ? null : Map.of("status", cn.getString("status"), "direction", String.valueOf(cn.getString("direction")), "mappings", cn.get("mappings") == null ? List.of() : cn.get("mappings"), "settings", cn.get("settings") == null ? Map.of() : cn.get("settings"))); out.add(m);
        }
        return out;
    }
    public Map<String, Object> configure(OpsContext.Ctx c, String key, Map<String, Object> b) {
        c.requireManager(); Provider p = provider(key); String dir = oneOf(b, "direction", Set.of("IMPORT", "EXPORT", "BOTH"), "IMPORT");
        Map<String, String> settings = new LinkedHashMap<>(); if (b.get("settings") instanceof Map<?, ?> m) for (var e : m.entrySet()) { String k = str(e.getKey()), v = str(e.getValue()); if (SECRETY.matcher(k).matches()) throw OpsException.invalid("NO_SECRETS", "\"" + k + "\" looks like a secret. Secrets are never stored here: set them as server environment variables (see the setup guide)."); if (k.length() > 60 || v.length() > 300) throw OpsException.invalid("TOO_LONG", "Setting too long."); settings.put(k, v); }
        List<Document> maps = new ArrayList<>(); for (Map<String, Object> mp : maps(b.get("mappings"))) { maps.add(new Document("source", text(mp, "source", 80, true)).append("target", text(mp, "target", 80, true))); } if (maps.size() > 100) throw OpsException.invalid("TOO_MANY", "At most 100 mappings.");
        String id = c.org() + ":" + p.key(); Document d = new Document("_id", id).append("organizationId", c.org()).append("provider", p.key()).append("status", "CONFIGURED").append("direction", dir).append("settings", new Document(new LinkedHashMap<String, Object>(settings))).append("mappings", maps).append("conflictRule", oneOf(b, "conflictRule", Set.of("PROWOSMA_WINS", "PROVIDER_WINS", "NEWEST_WINS", "ASK"), "ASK")).append("updatedAt", new Date()).append("updatedBy", c.email());
        store.mongo().save(d, "hub_connections"); log(c, p.key(), "CONFIGURED", "Direction " + dir + ", " + maps.size() + " mapping(s)"); return Map.of("saved", true, "note", p.adapter().equals("NOT_BUILT") ? "Saved. The adapter for this provider is not built, so nothing will sync yet." : "Saved. Live verification is still pending.");
    }
    public Map<String, Object> test(OpsContext.Ctx c, String key) {
        c.requireManager(); Provider p = provider(key); List<String> missing = new ArrayList<>(); for (String e : p.envVars()) if (!present(e)) missing.add(e); boolean adapter = !p.adapter().equals("NOT_BUILT");
        String verdict = !adapter ? "NO_ADAPTER" : !missing.isEmpty() ? "CREDENTIALS_MISSING" : "NOT_VERIFIED"; log(c, p.key(), "TEST", verdict);
        return Map.of("adapterBuilt", adapter, "credentialsMissing", missing, "verdict", verdict, "note", "This checks configuration only. It does not call the provider, because nothing has been verified against a real account.");
    }
    public Map<String, Object> disconnect(OpsContext.Ctx c, String key) {
        c.requireManager(); Provider p = provider(key); long n = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.org() + ":" + p.key())), new org.springframework.data.mongodb.core.query.Update().set("status", "DISCONNECTED").set("disconnectedBy", c.email()).set("disconnectedAt", new Date()), "hub_connections").getModifiedCount();
        if (n == 0) throw OpsException.conflict("NOT_CONFIGURED", "It isn't configured."); log(c, p.key(), "DISCONNECTED", null);
        return Map.of("disconnected", true, "note", "Stopped on our side. To fully revoke access, also remove this app from your account at the provider and rotate its keys there, then remove the server environment variables.");
    }
    private void log(OpsContext.Ctx c, String provider, String event, String note) { store.mongo().insert(new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("provider", provider).append("event", event).append("note", note).append("by", c.email()).append("at", new Date()), "hub_logs"); }
    public List<Map<String, Object>> logs(OpsContext.Ctx c, String provider) { c.requireManager(); Criteria cr = provider == null || provider.isBlank() ? null : Criteria.where("provider").is(provider); return OpsStore.views(store.list(c, "hub_logs", cr, Sort.by(Sort.Direction.DESC, "at"), 200)); }
    public Map<String, Object> guide(String key) {
        Provider p = provider(key); List<String> steps = new ArrayList<>(List.of("Create an account with " + p.name() + " if you don't have one." + (p.setupUrl().isEmpty() ? "" : " Start at " + p.setupUrl() + "."), "Create an app, API key or integration there, using a name such as \"Prowosma\".", p.auth().equals("OAUTH2") ? "Add the redirect address of your Prowosma deployment when the provider asks for one. It is shown on this page once the OAuth flow for the provider is built." : "Copy the credentials the provider shows you.", "Give your server administrator the values. They set them as server environment variables with the names below; never paste them into chat, tickets or this page.", "Restart the server, open this page and press Test. It only checks that the variables are present.", "Try it with the provider's test or sandbox account first. Live verification stays pending until someone has done that."));
        return Map.of("name", p.name(), "purpose", p.purpose(), "setupUrl", p.setupUrl().isEmpty() ? "" : p.setupUrl(), "urlNote", "Link written from general knowledge and not checked against the provider's current documentation.", "environmentVariables", p.envVars(), "steps", steps, "adapter", p.adapter(), "adapterNote", p.adapter().equals("NOT_BUILT") ? "The adapter is not built yet, so setting these will not make anything sync." : "Code exists but has never been verified against a live account.");
    }
}
