package com.prowosma.backend.assets;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

import static com.prowosma.backend.assets.AssetService.*;
import static com.prowosma.backend.ops.OpsStore.*;

/**
 * What ties assets to each other and to the rest of the business: QR labels, relationships between assets (and what a failure would reach),
 * an inbox for devices found by a discovery scan someone ran elsewhere, the journal that records a disposal, and the link to Procurement purchase orders.
 * Nothing here scans a network: discovery works from the export of whatever tool the company already runs.
 */
@Service
public class AssetLinks {
    static final String RELS = "ast_relations", FOUND = "ast_discovered";
    static final Set<String> RELATION_TYPES = Set.of("DEPENDS_ON", "PART_OF", "INSTALLED_ON", "CONNECTED_TO");
    private static final Set<String> DIRECTED = Set.of("DEPENDS_ON", "PART_OF", "INSTALLED_ON");

    private final OpsStore store;
    private final com.prowosma.backend.inventory.InventoryService inventory;
    private final AssetService assets;
    private final com.prowosma.backend.accounting.app.AccContext accCtx;
    private final com.prowosma.backend.accounting.app.AccJournals journals;

    public AssetLinks(OpsStore store, com.prowosma.backend.inventory.InventoryService inventory, AssetService assets, com.prowosma.backend.accounting.app.AccContext accCtx, com.prowosma.backend.accounting.app.AccJournals journals) {
        this.store = store; this.inventory = inventory; this.assets = assets; this.accCtx = accCtx; this.journals = journals;
    }

    // ───────────── QR label ─────────────
    /** A QR code (as an SVG picture) that carries the asset tag, so a phone camera or a scanner can read it into an audit or a lookup. */
    public static String qrSvg(String text) {
        try {
            BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, Map.of(EncodeHintType.MARGIN, 0, EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M));
            int n = m.getWidth(), q = 4;
            StringBuilder path = new StringBuilder();
            for (int y = 0; y < n; y++) {
                int x = 0;
                while (x < n) {
                    if (!m.get(x, y)) { x++; continue; }
                    int start = x; while (x < n && m.get(x, y)) x++;
                    path.append('M').append(start + q).append(',').append(y + q).append('h').append(x - start).append("v1h-").append(x - start).append('z');
                }
            }
            int size = n + 2 * q;
            return "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 " + size + " " + size + "\" shape-rendering=\"crispEdges\"><rect width=\"" + size + "\" height=\"" + size + "\" fill=\"#fff\"/><path d=\"" + path + "\" fill=\"#000\"/></svg>";
        } catch (com.google.zxing.WriterException e) { throw OpsException.invalid("QR_FAILED", "That tag can't be made into a QR code."); }
    }

    // ───────────── relationships ─────────────
    public Map<String, Object> relations(OpsContext.Ctx c, String id) {
        store.get(c, ASSETS, id, "asset");
        List<Map<String, Object>> out = new ArrayList<>(), in = new ArrayList<>();
        for (Document r : store.list(c, RELS, new Criteria().orOperator(Criteria.where("fromId").is(id), Criteria.where("toId").is(id)), Sort.by("createdAt"), 500)) {
            boolean from = id.equals(r.getString("fromId"));
            Document other = store.find(c, ASSETS, from ? r.getString("toId") : r.getString("fromId"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getString("_id")); m.put("type", r.getString("type"));
            m.put("assetId", other == null ? null : other.getString("_id")); m.put("tag", other == null ? "(removed)" : other.getString("tag")); m.put("name", other == null ? "" : other.getString("name")); m.put("status", other == null ? null : other.getString("status"));
            (from ? out : in).add(m);
        }
        return Map.of("outgoing", out, "incoming", in);
    }

    public Map<String, Object> addRelation(OpsContext.Ctx c, String fromId, Map<String, Object> b) {
        c.requireManager();
        String type = oneOf(b, "type", RELATION_TYPES, null);
        String toId = text(b, "to", 80, true);
        if (fromId.equals(toId)) throw OpsException.invalid("SELF_RELATION", "An asset can't be related to itself.");
        store.get(c, ASSETS, fromId, "asset"); store.get(c, ASSETS, toId, "asset");
        String a = fromId, z = toId;
        if (type.equals("CONNECTED_TO") && a.compareTo(z) > 0) { a = toId; z = fromId; }     // undirected: stored one way round so a pair exists once
        if (store.mongo().exists(Query.query(org(c).and("type").is(type).and("fromId").is(a).and("toId").is(z)), RELS)) throw OpsException.conflict("RELATION_EXISTS", "Those two assets are already related that way.");
        if (DIRECTED.contains(type) && reaches(c, z, a, type, 20)) throw OpsException.conflict("RELATION_LOOP", "That would make a loop: the other asset already " + type.toLowerCase(Locale.ROOT).replace('_', ' ') + " this one, directly or through others.");
        Document r = new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("type", type).append("fromId", a).append("toId", z).append("createdBy", c.email()).append("createdAt", now());
        store.save(RELS, r);
        store.audit(c, "assets", "asset", fromId, "RELATED", type + " " + toId);
        return relations(c, fromId);
    }

    public void removeRelation(OpsContext.Ctx c, String relationId) {
        c.requireManager();
        Document r = store.get(c, RELS, relationId, "relationship");
        store.delete(c, RELS, relationId);
        store.audit(c, "assets", "asset", r.getString("fromId"), "UNRELATED", r.getString("type") + " " + r.getString("toId"));
    }

    /** Is there a path of this relationship type from {@code start} to {@code target}? */
    private boolean reaches(OpsContext.Ctx c, String start, String target, String type, int maxDepth) {
        Set<String> seen = new HashSet<>(); Deque<String> queue = new ArrayDeque<>(List.of(start)); seen.add(start);
        for (int depth = 0; depth < maxDepth && !queue.isEmpty(); depth++) {
            Deque<String> next = new ArrayDeque<>();
            for (String id : queue) for (Document r : store.list(c, RELS, Criteria.where("type").is(type).and("fromId").is(id), null, 500)) {
                String to = r.getString("toId");
                if (to.equals(target)) return true;
                if (seen.add(to)) next.add(to);
            }
            queue = next;
        }
        return false;
    }

    /**
     * What would be affected if this asset failed: everything that depends on it or is installed on it (through any number of steps),
     * and what it is part of. Connected-to links are listed but not followed, since they say nothing about direction.
     */
    public Map<String, Object> impact(OpsContext.Ctx c, String id) {
        store.get(c, ASSETS, id, "asset");
        Map<String, Integer> depth = new LinkedHashMap<>(); depth.put(id, 0);
        Deque<String> queue = new ArrayDeque<>(List.of(id));
        while (!queue.isEmpty() && depth.size() < 500) {
            String cur = queue.poll(); int d = depth.get(cur);
            if (d >= 10) continue;
            List<String> nexts = new ArrayList<>();
            for (Document r : store.list(c, RELS, Criteria.where("type").in("DEPENDS_ON", "INSTALLED_ON").and("toId").is(cur), null, 500)) nexts.add(r.getString("fromId"));
            for (Document r : store.list(c, RELS, Criteria.where("type").is("PART_OF").and("fromId").is(cur), null, 500)) nexts.add(r.getString("toId"));
            for (String n : nexts) if (!depth.containsKey(n)) { depth.put(n, d + 1); queue.add(n); }
        }
        List<Map<String, Object>> affected = new ArrayList<>();
        for (var e : depth.entrySet()) {
            if (e.getKey().equals(id)) continue;
            Document a = store.find(c, ASSETS, e.getKey());
            if (a != null) affected.add(new LinkedHashMap<>(Map.of("assetId", a.getString("_id"), "tag", a.getString("tag"), "name", a.getString("name"), "steps", e.getValue(), "status", a.getString("status"))));
        }
        affected.sort(Comparator.comparingInt((Map<String, Object> m) -> (Integer) m.get("steps")).thenComparing(m -> (String) m.get("tag")));
        return Map.of("assetId", id, "affected", affected);
    }

    // ───────────── discovery inbox ─────────────
    private static String lower(String s) { return s == null ? "" : s.trim().toLowerCase(Locale.ROOT); }
    private static String mac(String s) { return lower(s).replace("-", ":"); }

    /**
     * Takes the device list that a discovery or endpoint-management tool exported. A device already in the register (same serial number) gets its
     * last-seen details refreshed; any other goes to the inbox once, keyed by serial number or, failing that, its network address (MAC).
     * Registering from the inbox is a separate, deliberate step.
     */
    public Map<String, Object> importDiscovered(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String source = Optional.ofNullable(text(b, "source", 60, false)).orElse("");
        List<Map<String, Object>> rows = OpsStore.maps(b.get("devices"));
        if (rows.isEmpty() || rows.size() > 500) throw OpsException.invalid("INVALID_DEVICES", "Send 1 to 500 devices.");
        int matched = 0, added = 0, refreshed = 0, rejected = 0; List<String> problems = new ArrayList<>();
        Map<String, Document> bySerial = new HashMap<>(), byMac = new HashMap<>();
        for (Document a : store.list(c, ASSETS, new Criteria().orOperator(Criteria.where("serial").ne(null), Criteria.where("discovery.mac").ne(null)), null, 20000)) {
            if (a.getString("serial") != null && !a.getString("serial").isBlank()) bySerial.putIfAbsent(lower(a.getString("serial")), a);
            Document dd = a.get("discovery", Document.class);
            if (dd != null && dd.getString("mac") != null && !dd.getString("mac").isBlank()) byMac.putIfAbsent(mac(dd.getString("mac")), a);
        }
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> r = rows.get(i);
            String serial = trim(r.get("serial"), 100), macAddr = mac(trim(r.get("mac"), 40)), host = trim(r.get("hostname"), 100);
            String name = trim(r.get("name"), 150); if (name.isEmpty()) name = host;
            if (serial.isEmpty() && macAddr.isEmpty()) { rejected++; if (problems.size() < 10) problems.add("Row " + (i + 1) + ": a serial number or MAC address is needed."); continue; }
            String ip = trim(r.get("ip"), 60), model = trim(r.get("model"), 100), vendor = trim(r.get("vendor"), 100), os = trim(r.get("os"), 100);
            Date seen = now();
            Document asset = serial.isEmpty() ? null : bySerial.get(lower(serial));
            if (asset == null && !macAddr.isEmpty()) asset = byMac.get(macAddr);
            if (asset != null) {
                store.mongo().updateFirst(Query.query(org(c).and("_id").is(asset.getString("_id"))), new Update().set("discovery", new Document("ip", ip).append("mac", macAddr).append("hostname", host).append("os", os).append("source", source).append("seenAt", seen)), ASSETS);
                matched++; continue;
            }
            String key = serial.isEmpty() ? "mac:" + macAddr : "sn:" + lower(serial);
            Document existing = store.mongo().findOne(Query.query(org(c).and("key").is(key)), Document.class, FOUND);
            if (existing != null) {
                store.mongo().updateFirst(Query.query(org(c).and("key").is(key)), new Update().set("ip", ip).set("hostname", host).set("os", os).set("lastSeenAt", seen).set("source", source), FOUND);
                refreshed++; continue;
            }
            store.save(FOUND, new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("key", key).append("status", "NEW").append("name", name.isEmpty() ? (serial.isEmpty() ? macAddr : serial) : name)
                    .append("serial", serial).append("mac", macAddr).append("hostname", host).append("ip", ip).append("model", model).append("vendor", vendor).append("os", os).append("source", source).append("firstSeenAt", seen).append("lastSeenAt", seen).append("importedBy", c.email()));
            added++;
        }
        store.audit(c, "assets", "discovery", c.org(), "IMPORTED", rows.size() + " device(s) from " + (source.isEmpty() ? "a scan" : source));
        Map<String, Object> out = new LinkedHashMap<>(); out.put("received", rows.size()); out.put("matchedRegister", matched); out.put("newInInbox", added); out.put("refreshedInInbox", refreshed); out.put("rejected", rejected); out.put("problems", problems);
        return out;
    }

    private static String trim(Object v, int max) { String s = str(v); return s.length() > max ? s.substring(0, max) : s; }

    public List<Map<String, Object>> inbox(OpsContext.Ctx c, String status) {
        String st = status == null || status.isBlank() ? "NEW" : status.toUpperCase(Locale.ROOT);
        return OpsStore.views(store.list(c, FOUND, Criteria.where("status").is(st), Sort.by(Sort.Direction.DESC, "lastSeenAt"), 500));
    }

    /** Puts a discovered device into the register as hardware. */
    public Map<String, Object> registerDiscovered(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document f = store.get(c, FOUND, id, "discovered device");
        if (!"NEW".equals(f.getString("status"))) throw OpsException.conflict("NOT_NEW", "That device has already been dealt with.");
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("type", "HARDWARE"); in.put("name", b != null && b.get("name") != null && !str(b.get("name")).isEmpty() ? str(b.get("name")) : f.getString("name"));
        in.put("serial", f.getString("serial")); in.put("model", f.getString("model")); in.put("vendor", f.getString("vendor")); if (b != null && b.get("location") != null) in.put("location", b.get("location"));
        in.put("notes", "Found by discovery" + (f.getString("source") == null || f.getString("source").isEmpty() ? "" : " (" + f.getString("source") + ")") + (f.getString("ip") == null || f.getString("ip").isEmpty() ? "" : ", address " + f.getString("ip")));
        if (!store.claim(c, FOUND, id, List.of("NEW"), new Update().set("status", "REGISTERING"))) throw OpsException.conflict("NOT_NEW", "That device has already been dealt with.");
        try {
            Map<String, Object> created = assets.save(c, null, in);
            store.mongo().updateFirst(Query.query(org(c).and("_id").is(created.get("id"))), new Update().set("discovery", new Document("ip", f.getString("ip")).append("mac", f.getString("mac")).append("hostname", f.getString("hostname")).append("os", f.getString("os")).append("source", f.getString("source")).append("seenAt", f.get("lastSeenAt"))), ASSETS);
            store.mongo().updateFirst(Query.query(org(c).and("_id").is(id)), new Update().set("status", "REGISTERED").set("assetId", created.get("id")), FOUND);
            return Map.of("assetId", created.get("id"), "tag", created.get("tag"));
        } catch (RuntimeException e) {
            store.mongo().updateFirst(Query.query(org(c).and("_id").is(id)), new Update().set("status", "NEW"), FOUND);
            throw e;
        }
    }

    public void dismissDiscovered(OpsContext.Ctx c, String id) {
        c.requireManager();
        if (!store.claim(c, FOUND, id, List.of("NEW"), new Update().set("status", "DISMISSED").set("dismissedBy", c.email()))) throw OpsException.conflict("NOT_NEW", "That device has already been dealt with.");
    }

    /** Assets that a scan once saw but has not seen for this many days: possibly gone, or off the network. */
    public List<Map<String, Object>> notSeenLately(OpsContext.Ctx c, int days) {
        if (days < 1 || days > 3650) throw OpsException.invalid("INVALID_DAYS", "Choose 1 to 3650 days.");
        Date cutoff = Date.from(java.time.Instant.now().minus(days, java.time.temporal.ChronoUnit.DAYS));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document a : store.list(c, ASSETS, Criteria.where("discovery.seenAt").lt(cutoff).and("status").nin("DISPOSED", "RETIRED", "LOST"), Sort.by("tag"), 500)) out.add(assets.view(c, a));
        return out;
    }

    // ───────────── disposal journal ─────────────
    /**
     * Records an approved disposal in accounting: the proceeds come in, the accumulated depreciation that was posted and the cost go out, and the
     * difference is the gain or loss. Posted once per asset (a second call posts nothing). Needs the four accounts chosen under the depreciation settings.
     */
    public Map<String, Object> postDisposal(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = store.get(c, ASSETS, id, "asset");
        Document disp = d.get("disposal", Document.class);
        if (!"DISPOSED".equals(d.getString("status")) || disp == null) throw OpsException.conflict("NOT_DISPOSED", "Only an asset whose disposal has been approved can be posted.");
        if (disp.getString("entryId") != null) throw OpsException.conflict("ALREADY_POSTED", "This disposal has already been posted.");
        if (d.get("purchaseCost") == null) throw OpsException.conflict("NO_COST", "Give the asset its purchase cost first, so the journal has a cost to remove.");
        Map<String, Object> acc = assets.accountsFor(c, assets.depreciationAccounts(c), d);
        String cost = (String) acc.get("costAccountId"), accumulated = (String) acc.get("accumulatedAccountId"), proceedsAcc = (String) acc.get("proceedsAccountId"), gl = (String) acc.get("gainLossAccountId");
        if (cost == null || accumulated == null || gl == null) throw OpsException.conflict("ACCOUNTS_MISSING", "Choose the asset cost, accumulated depreciation and gain or loss accounts first.");
        BigDecimal proceeds = bd(disp.get("proceeds")).setScale(2, RoundingMode.HALF_UP);
        if (proceeds.signum() > 0 && proceedsAcc == null) throw OpsException.conflict("ACCOUNTS_MISSING", "Choose the account that receives sale proceeds first.");
        Date disposedOn = (Date) d.get("disposedAt");
        YearMonth disposalMonth = YearMonth.from((disposedOn == null ? LocalDate.now() : disposedOn.toInstant().atZone(java.time.ZoneId.of("UTC")).toLocalDate()));
        if (!disposalMonth.atEndOfMonth().isBefore(LocalDate.now())) throw OpsException.conflict("MONTH_NOT_OVER", "Post the disposal after the month of disposal (" + disposalMonth + ") has ended, once that month's depreciation can be posted.");
        BigDecimal costAmt = bd(d.get("purchaseCost")).setScale(2, RoundingMode.HALF_UP), accum = bd(d.get("openingAccumulated"));
        for (Document dep : store.list(c, "ast_depreciation", Criteria.where("assetId").is(id), null, 2000)) accum = accum.add(bd(dep.get("amount")));
        accum = accum.setScale(2, RoundingMode.HALF_UP);
        boolean fullyDepreciated = accum.compareTo(costAmt.subtract(bd(d.get("salvageValue")))) >= 0;   // nothing is left to post, so no month can be missing
        if (!fullyDepreciated && d.get("usefulLifeMonths") != null && d.getString("purchaseDate") != null) {
            int life = d.getInteger("usefulLifeMonths", 0);
            YearMonth bought = YearMonth.from(LocalDate.parse(d.getString("purchaseDate")));
            long last = Math.min(life, java.time.temporal.ChronoUnit.MONTHS.between(bought, disposalMonth));
            YearMonth through = d.getString("openingThrough") == null ? null : YearMonth.parse(d.getString("openingThrough"));
            List<String> missing = new ArrayList<>();
            for (long k = 1; k <= last; k++) {
                YearMonth m = bought.plusMonths(k);
                if (through != null && !m.isAfter(through)) continue;
                if (!store.mongo().exists(Query.query(Criteria.where("_id").is(c.org() + ":" + id + ":" + m)), "ast_depreciation")) missing.add(m.toString());
            }
            if (!missing.isEmpty()) throw OpsException.conflict("DEPRECIATION_UNPOSTED", "Post depreciation for " + (missing.size() > 3 ? missing.subList(0, 3) + " and " + (missing.size() - 3) + " more month(s)" : missing.toString()) + " first, so the disposal removes the right accumulated amount.");
        }
        if (accum.compareTo(costAmt) > 0) throw OpsException.conflict("DEPRECIATION_EXCEEDS_COST", "More depreciation was posted than the asset cost.");
        BigDecimal book = costAmt.subtract(accum), gainLoss = proceeds.subtract(book);
        String label = "Disposal of " + d.getString("tag") + " (" + disp.getString("method") + ")";
        List<com.prowosma.backend.accounting.core.JournalRules.LineIn> lines = new ArrayList<>();
        BigDecimal zero = BigDecimal.ZERO;
        if (proceeds.signum() > 0) lines.add(new com.prowosma.backend.accounting.core.JournalRules.LineIn(proceedsAcc, proceeds, zero, label));
        if (accum.signum() > 0) lines.add(new com.prowosma.backend.accounting.core.JournalRules.LineIn(accumulated, accum, zero, label));
        lines.add(new com.prowosma.backend.accounting.core.JournalRules.LineIn(cost, zero, costAmt, label));
        if (gainLoss.signum() > 0) lines.add(new com.prowosma.backend.accounting.core.JournalRules.LineIn(gl, zero, gainLoss, label + " gain"));
        if (gainLoss.signum() < 0) lines.add(new com.prowosma.backend.accounting.core.JournalRules.LineIn(gl, gainLoss.negate(), zero, label + " loss"));
        Date at = (Date) d.get("disposedAt");
        String date = (at == null ? LocalDate.now() : at.toInstant().atZone(java.time.ZoneId.of("UTC")).toLocalDate()).toString();
        String entryId, entryLabel;
        try {
            var e = journals.postSystem(accCtx.of(c.email()), "ASSET_DISPOSAL", date, label, d.getString("tag"), "asset-disp:" + c.org() + ":" + id, lines);
            entryId = e.getId(); entryLabel = e.getLabel();
        } catch (com.prowosma.backend.accounting.core.AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
        store.mongo().updateFirst(Query.query(org(c).and("_id").is(id).and("disposal.entryId").is(null)), new Update().set("disposal.entryId", entryId).set("disposal.entryLabel", entryLabel).set("disposal.bookValue", dec(book)).set("disposal.gainLoss", dec(gainLoss)).set("disposal.postedBy", c.email()), ASSETS);
        store.audit(c, "assets", "asset", id, "DISPOSAL_POSTED", "gain/loss " + gainLoss.toPlainString());
        Map<String, Object> out = new LinkedHashMap<>(); out.put("entryId", entryId); out.put("bookValue", book); out.put("proceeds", proceeds); out.put("gainLoss", gainLoss);
        return out;
    }

    // ───────────── acquisition journal (an asset bought without stock or a purchase order) ─────────────
    /**
     * A manager approves the acquisition (cost and date as recorded), optionally noting the original currency, amount and rate. The books stay in the base
     * currency: the cost is what is posted, and the original amount and rate are kept on the asset and in the journal text. The source amount times the rate
     * must equal the cost to the cent, so the record can be checked.
     */
    public Map<String, Object> approveAcquisition(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, ASSETS, id, "asset");
        refuseIfNotAcquirable(d);
        Document existing = d.get("acquisition", Document.class);
        if (existing != null && existing.getString("entryId") != null) throw OpsException.conflict("ALREADY_POSTED", "This acquisition has already been posted.");
        Document acq = new Document("approvedBy", c.email()).append("approvedAt", new Date());
        String cur = str(b.get("sourceCurrency")).toUpperCase(Locale.ROOT);
        if (!cur.isEmpty()) {
            if (!cur.matches("[A-Z]{3}")) throw OpsException.invalid("INVALID_CURRENCY", "Use a three-letter currency code such as USD.");
            BigDecimal amt = num(b.get("sourceAmount"), "Original amount", 2, true, true), rate = num(b.get("rate"), "Rate", 8, true, true);
            if (amt.multiply(rate).setScale(2, RoundingMode.HALF_UP).compareTo(bd(d.get("purchaseCost")).setScale(2, RoundingMode.HALF_UP)) != 0)
                throw OpsException.conflict("RATE_MISMATCH", "The original amount times the rate is " + amt.multiply(rate).setScale(2, RoundingMode.HALF_UP).toPlainString() + ", not the asset's cost of " + bd(d.get("purchaseCost")).setScale(2, RoundingMode.HALF_UP).toPlainString() + ". Correct one of them.");
            if (cur.equalsIgnoreCase(baseCurrency(c))) throw OpsException.invalid("SAME_CURRENCY", "That is the books' own currency; leave the original currency empty.");
            acq.append("sourceCurrency", cur).append("sourceAmount", dec(amt)).append("rate", dec(rate));
        }
        store.mongo().updateFirst(Query.query(org(c).and("_id").is(id)), new Update().set("acquisition", acq), ASSETS);
        store.audit(c, "assets", "asset", id, "ACQUISITION_APPROVED", cur.isEmpty() ? null : cur);
        return Map.of("approvedBy", c.email(), "sourceCurrency", cur.isEmpty() ? "" : cur);
    }

    private void refuseIfNotAcquirable(Document d) {
        if (d.get("purchaseCost") == null || bd(d.get("purchaseCost")).signum() <= 0) throw OpsException.conflict("NO_COST", "Give the asset its purchase cost and purchase date first.");
        if (d.getString("purchaseDate") == null) throw OpsException.conflict("NO_DATE", "Give the asset its purchase date first.");
        if (d.getString("poNumber") != null && !d.getString("poNumber").isBlank()) throw OpsException.conflict("BOUGHT_ON_ORDER", "This asset was registered from a purchase order, so its cost is already in the books through Procurement. Posting it again would count it twice.");
        if (d.getString("openingThrough") != null) throw OpsException.conflict("HAS_OPENING_FIGURE", "This asset carries an opening figure from before the books, so its cost is already in the opening balances.");
    }

    /** Posts the approved acquisition once: cost account debited, the account the money or the debt sits in (chosen now) credited, dated the purchase date. */
    public Map<String, Object> postAcquisition(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, ASSETS, id, "asset");
        refuseIfNotAcquirable(d);
        Document acq = d.get("acquisition", Document.class);
        if (acq == null || acq.getString("approvedBy") == null) throw OpsException.conflict("NOT_APPROVED", "Approve the acquisition first.");
        if (acq.getString("entryId") != null) throw OpsException.conflict("ALREADY_POSTED", "This acquisition has already been posted.");
        String credit = str(b.get("creditAccountId"));
        if (credit.isEmpty() || !store.mongo().exists(Query.query(Criteria.where("_id").is(credit).and("organizationId").is(c.org())), "acc_accounts"))
            throw OpsException.invalid("CREDIT_ACCOUNT", "Choose the account that was paid from, or the payable account, from this workspace's chart of accounts.");
        String cost = (String) assets.accountsFor(c, assets.depreciationAccounts(c), d).get("costAccountId");
        if (cost == null) throw OpsException.conflict("ACCOUNTS_MISSING", "Choose the asset cost account (for the asset's class, or the company's) first.");
        if (cost.equals(credit)) throw OpsException.invalid("SAME_ACCOUNT", "The cost account and the account paid from must be different.");
        BigDecimal amount = bd(d.get("purchaseCost")).setScale(2, RoundingMode.HALF_UP);
        String label = "Acquisition of " + d.getString("tag") + (acq.getString("sourceCurrency") == null ? "" : " (" + bd(acq.get("sourceAmount")).toPlainString() + " " + acq.getString("sourceCurrency") + " at " + bd(acq.get("rate")).toPlainString() + ")");
        String entryId, entryLabel;
        try {
            var e = journals.postSystem(accCtx.of(c.email()), "ASSET_ACQUISITION", d.getString("purchaseDate"), label, d.getString("tag"), "asset-acq:" + c.org() + ":" + id,
                    List.of(new com.prowosma.backend.accounting.core.JournalRules.LineIn(cost, amount, BigDecimal.ZERO, label), new com.prowosma.backend.accounting.core.JournalRules.LineIn(credit, BigDecimal.ZERO, amount, label)));
            entryId = e.getId(); entryLabel = e.getLabel();
        } catch (com.prowosma.backend.accounting.core.AccException ex) { throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
        store.mongo().updateFirst(Query.query(org(c).and("_id").is(id).and("acquisition.entryId").is(null)), new Update().set("acquisition.entryId", entryId).set("acquisition.entryLabel", entryLabel).set("acquisition.postedBy", c.email()).set("acquisition.postedAt", new Date()).set("acquisition.creditAccountId", credit), ASSETS);
        store.audit(c, "assets", "asset", id, "ACQUISITION_POSTED", amount.toPlainString());
        return Map.of("entryId", entryId, "amount", amount);
    }

    // ───────────── purchase orders ─────────────
    private Document po(OpsContext.Ctx c, String number) {
        Document d = store.mongo().findOne(Query.query(org(c).and("number").is(number)), Document.class, "prc_orders");
        if (d == null) throw OpsException.notFound("purchase order");
        return d;
    }

    private String baseCurrency(OpsContext.Ctx c) {
        Document accSet = store.mongo().findOne(Query.query(org(c)), Document.class, "acc_settings");
        return accSet == null || accSet.getString("baseCurrency") == null ? "INR" : accSet.getString("baseCurrency");
    }

    /** The purchase order behind an asset: who it was bought from, what state it is in, and the lines with how many were received and how many are already registered as assets. */
    public Map<String, Object> purchaseOrder(OpsContext.Ctx c, String number) {
        Document o = po(c, number);
        Document sup = o.getString("supplierId") == null ? null : store.mongo().findOne(Query.query(org(c).and("_id").is(o.getString("supplierId"))), Document.class, "prc_suppliers");
        List<Map<String, Object>> lines = new ArrayList<>();
        List<Document> raw = o.getList("lines", Document.class, List.of());
        for (int i = 0; i < raw.size(); i++) {
            Document l = raw.get(i);
            Document item = l.getString("itemId") == null ? null : store.mongo().findOne(Query.query(org(c).and("_id").is(l.getString("itemId"))), Document.class, "inv_items");
            long registered = store.mongo().count(Query.query(org(c).and("poNumber").is(number).and("poLine").is(i)), ASSETS);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("line", i); m.put("item", item == null ? null : item.getString("name")); m.put("quantity", bd(l.get("quantity"))); m.put("received", bd(l.get("received"))); m.put("unitPrice", bd(l.get("unitPrice"))); m.put("registered", registered); m.put("fromStock", l.getString("itemId") != null && o.getString("warehouseId") != null);
            lines.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("number", number); out.put("status", o.getString("status")); out.put("supplier", sup == null ? null : sup.getString("name")); out.put("currency", o.getString("currency")); out.put("baseCurrency", baseCurrency(c)); out.put("total", bd(o.get("total"))); out.put("lines", lines);
        out.put("assets", OpsStore.views(store.list(c, ASSETS, Criteria.where("poNumber").is(number), Sort.by("tag"), 500)));
        return out;
    }

    /**
     * Registers assets for goods that Procurement has received: one hardware asset per unit (up to the received quantity less those already registered),
     * with the unit price as cost, the supplier as vendor and the purchase order and line recorded on each.
     */
    public Map<String, Object> createFromPurchaseOrder(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String number = text(b, "number", 40, true);
        Document o = po(c, number);
        if (!Set.of("PARTIALLY_RECEIVED", "RECEIVED").contains(o.getString("status"))) throw OpsException.conflict("NOT_RECEIVED", "Only goods that have been received can be registered as assets.");
        int line = num(b.get("line"), "Line", 0, true, true).intValue(), count = num(b.get("count"), "Count", 0, false, true).intValue();
        List<Document> lines = o.getList("lines", Document.class, List.of());
        if (line < 0 || line >= lines.size()) throw OpsException.invalid("INVALID_LINE", "That line isn't on the order.");
        if (count < 1 || count > 100) throw OpsException.invalid("INVALID_COUNT", "Register 1 to 100 at a time.");
        Document l = lines.get(line);
        long registered = store.mongo().count(Query.query(org(c).and("poNumber").is(number).and("poLine").is(line)), ASSETS);
        long receivedUnits = bd(l.get("received")).setScale(0, RoundingMode.DOWN).longValue();
        if (registered + count > receivedUnits) throw OpsException.conflict("MORE_THAN_RECEIVED", "Only " + Math.max(0, receivedUnits - registered) + " more can be registered from this line: " + receivedUnits + " received, " + registered + " already registered.");
        String poCurrency = o.getString("currency") == null ? "" : o.getString("currency").trim();
        Document accSet = store.mongo().findOne(Query.query(org(c)), Document.class, "acc_settings");
        String base = accSet == null || accSet.getString("baseCurrency") == null ? "INR" : accSet.getString("baseCurrency");
        boolean stockBacked = l.getString("itemId") != null && o.getString("warehouseId") != null;
        BigDecimal unitCost = bd(l.get("unitPrice"));
        if (stockBacked && !poCurrency.isEmpty() && !poCurrency.equalsIgnoreCase(base))
            throw OpsException.conflict("CURRENCY_DIFFERS", "This order is in " + poCurrency + " but the books are in " + base + ". Procurement put the units from this order into stock at the order's own amounts without converting them, so they cannot be registered as assets from this order until that is corrected (known issue KI-118).");
        if (stockBacked) {
            // the units sit in stock at the books' own average cost; the asset takes exactly that cost, so what leaves stock is what is capitalised
            if (b.get("costPerUnit") != null && !str(b.get("costPerUnit")).isEmpty()) throw OpsException.conflict("COST_FROM_STOCK", "These units come out of stock, so the asset takes the stock cost. Correct the stock cost first if it is wrong.");
            com.prowosma.backend.inventory.InvStock st = store.mongo().findOne(Query.query(org(c).and("itemId").is(l.getString("itemId")).and("warehouseId").is(o.getString("warehouseId"))), com.prowosma.backend.inventory.InvStock.class);
            if (st == null || st.getOnHand().compareTo(new BigDecimal(count)) < 0) throw OpsException.conflict("INSUFFICIENT_STOCK", "Those units are no longer in stock, so they cannot be registered.");
            unitCost = st.getAvgCost();
        } else if (!poCurrency.isEmpty() && !poCurrency.equalsIgnoreCase(base)) {
            BigDecimal conv = num(b.get("costPerUnit"), "Cost per unit in " + base, 2, true, false);
            if (conv == null) throw OpsException.conflict("CURRENCY_DIFFERS", "This order is in " + poCurrency + " but the books are in " + base + ". Give the cost per unit in " + base + ".");
            unitCost = conv;
        } else if (b.get("costPerUnit") != null && !str(b.get("costPerUnit")).isEmpty()) unitCost = num(b.get("costPerUnit"), "Cost per unit", 2, true, true);
        Document item = l.getString("itemId") == null ? null : store.mongo().findOne(Query.query(org(c).and("_id").is(l.getString("itemId"))), Document.class, "inv_items");
        Document sup = o.getString("supplierId") == null ? null : store.mongo().findOne(Query.query(org(c).and("_id").is(o.getString("supplierId"))), Document.class, "prc_suppliers");
        String name = b.get("name") != null && !str(b.get("name")).isEmpty() ? text(b, "name", 150, true) : item != null ? item.getString("name") : "Item from " + number;
        String when = o.get("receivedAt") instanceof Date rd ? rd.toInstant().atZone(java.time.ZoneId.of("UTC")).toLocalDate().toString() : LocalDate.now().toString();
        // Procurement receiving put these units into stock; an asset is not stock, so they leave it (refused if they are no longer there)
        boolean tookFromStock = false;
        if (stockBacked) {
            inventory.issue(c, l.getString("itemId"), o.getString("warehouseId"), new BigDecimal(count), number, "Registered as " + count + " asset(s)");
            tookFromStock = true;
        }
        List<String> tags = new ArrayList<>();
        try {
        for (int i = 0; i < count; i++) {
            Map<String, Object> in = new LinkedHashMap<>();
            BigDecimal thisCost = unitCost.setScale(2, RoundingMode.HALF_UP);
            if (stockBacked && i == count - 1) thisCost = unitCost.multiply(BigDecimal.valueOf(count)).setScale(2, RoundingMode.HALF_UP).subtract(unitCost.setScale(2, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(count - 1)));   // the batch adds up to exactly what left stock
            in.put("type", "HARDWARE"); in.put("name", name); in.put("poNumber", number); in.put("purchaseDate", when); in.put("purchaseCost", thisCost.toPlainString());
            if (sup != null) in.put("vendor", sup.getString("name"));
            if (b.get("usefulLifeMonths") != null) in.put("usefulLifeMonths", b.get("usefulLifeMonths"));
            Map<String, Object> created = assets.save(c, null, in);
            store.mongo().updateFirst(Query.query(org(c).and("_id").is(created.get("id"))), new Update().set("poLine", line), ASSETS);
            tags.add((String) created.get("tag"));
        }
        } catch (RuntimeException e) {
            if (tookFromStock) inventory.receive(c, l.getString("itemId"), o.getString("warehouseId"), new BigDecimal(count - tags.size()), unitCost, number, "Put back: asset registration failed");
            throw e;
        }
        return Map.of("created", tags.size(), "tags", tags);
    }
}
