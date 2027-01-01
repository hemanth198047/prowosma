package com.prowosma.backend.commerce;

import com.prowosma.backend.inventory.InventoryService;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.commerce.ShopService.*;
import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Point of sale. Cashiers are the managers of the commerce module. A register has one open shift at a time (a conditional change decides who gets it).
 * Prices and totals are worked out on the server from the catalogue. Every sale carries a client id, so a sale queued on a device while offline and sent again later is recorded once.
 * If stock has run out by the time an offline sale arrives, the sale is kept (the customer was already served) and flagged for review rather than refused.
 * Payments recorded are cash, card and UPI (the money is taken outside the system), gift cards, store credit and loyalty points. Nothing is sent to a card terminal or printer.
 */
@Service
public class PosService {
    static final String REGS = "cm_registers", SESSIONS = "cm_sessions", SALES = "cm_sales", GIFTS = "cm_giftcards", CREDITS = "cm_credits", LOYALTY = "cm_loyalty";
    private static final Set<String> METHODS = Set.of("CASH", "CARD", "UPI", "GIFT_CARD", "STORE_CREDIT", "LOYALTY");
    private static final SecureRandom RNG = new SecureRandom();
    private final OpsStore store;
    private final InventoryService inventory;
    private final ShopService shop;

    private final Map<String, CardTerminal> terminals = new LinkedHashMap<>();
    public PosService(OpsStore store, InventoryService inventory, ShopService shop, List<CardTerminal> terminalList) { this.store = store; this.inventory = inventory; this.shop = shop; for (CardTerminal t : terminalList) terminals.put(t.id(), t); }

    // ───────────── registers and shifts ─────────────
    public Map<String, Object> saveRegister(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = id == null ? new Document("status", "CLOSED") : store.get(c, REGS, id, "register");
        d.put("name", text(b, "name", 60, true));
        if (id == null) {
            d.put("storeId", store.get(c, ShopService.STORES, text(b, "storeId", 80, true), "store").getString("_id"));
            String w = text(b, "warehouseId", 80, true); if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(w)), "inv_warehouses")) throw OpsException.invalid("UNKNOWN_WAREHOUSE", "That warehouse doesn't exist in Inventory.");
            d.put("warehouseId", w);
        }
        if (b.containsKey("terminal")) {
            String t = str(b.get("terminal")).toUpperCase(Locale.ROOT); if (t.isEmpty()) t = "NONE";
            if (!t.equals("NONE") && !terminals.containsKey(t)) throw OpsException.invalid("UNKNOWN_TERMINAL", "That card reader type isn't available.");
            if (terminals.containsKey(t) && terminals.get(t).live()) throw OpsException.invalid("LIVE_NOT_ALLOWED", "A live card reader can't be switched on from here.");
            d.put("terminal", t);
        }
        if (id == null) store.insert(c, REGS, d); else store.save(REGS, d);
        return OpsStore.view(d);
    }

    String registerName(OpsContext.Ctx c, String id) { c.requireManager(); return store.get(c, REGS, id, "register").getString("name"); }

    public List<Map<String, Object>> registers(OpsContext.Ctx c) { c.requireManager(); return OpsStore.views(store.list(c, REGS, null, Sort.by("name"), 100)); }

    public Map<String, Object> openShift(OpsContext.Ctx c, String regId, Map<String, Object> b) {
        c.requireManager();
        Document r = store.get(c, REGS, regId, "register");
        BigDecimal fl = num(b.get("openingFloat"), "Opening cash", 2, true, true);
        String sid = UUID.randomUUID().toString();
        if (store.mongo().updateFirst(Query.query(Criteria.where("_id").is(regId).and("organizationId").is(c.org()).and("status").is("CLOSED")), new Update().set("status", "OPEN").set("sessionId", sid), REGS).getModifiedCount() != 1) throw OpsException.conflict("ALREADY_OPEN", "This register already has an open shift.");
        Document s = new Document("_id", sid).append("organizationId", c.org()).append("registerId", regId).append("registerName", r.getString("name")).append("openedBy", c.email()).append("openingFloat", dec(fl)).append("status", "OPEN").append("movements", new ArrayList<Document>()).append("createdAt", new Date());
        store.mongo().insert(s, SESSIONS);
        return OpsStore.view(s);
    }

    private Document openSession(OpsContext.Ctx c, String sid) {
        Document s = store.get(c, SESSIONS, sid, "shift");
        if (!"OPEN".equals(s.getString("status"))) throw OpsException.conflict("SHIFT_CLOSED", "That shift is closed.");
        return s;
    }

    public Map<String, Object> cashMovement(OpsContext.Ctx c, String sid, Map<String, Object> b) {
        c.requireManager(); openSession(c, sid);
        BigDecimal amt = num(b.get("amount"), "Amount", 2, false, true); String dir = oneOf(b, "direction", Set.of("IN", "OUT"), null);
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(sid).and("organizationId").is(c.org()).and("status").is("OPEN")), new Update().push("movements", new Document("direction", dir).append("amount", dec(amt)).append("reason", text(b, "reason", 200, true)).append("by", c.email()).append("at", new Date())), SESSIONS);
        return shiftReport(c, sid);
    }

    public Map<String, Object> closeShift(OpsContext.Ctx c, String sid, Map<String, Object> b) {
        c.requireManager(); Document s = openSession(c, sid);
        BigDecimal counted = num(b.get("countedCash"), "Counted cash", 2, true, true);
        Map<String, Object> rep = shiftReport(c, sid);
        BigDecimal expected = (BigDecimal) rep.get("expectedCash"), variance = counted.subtract(expected);
        String note = text(b, "note", 300, false);
        if (variance.signum() != 0 && (note == null || note.length() < 5)) throw OpsException.invalid("VARIANCE_NOTE_REQUIRED", "The count is " + variance.toPlainString() + " off. Say why (at least 5 characters).").with("expectedCash", expected);
        if (store.mongo().updateFirst(Query.query(Criteria.where("_id").is(sid).and("organizationId").is(c.org()).and("status").is("OPEN")), new Update().set("status", "CLOSED").set("closedBy", c.email()).set("closedAt", new Date()).set("countedCash", dec(counted)).set("expectedCash", dec(expected)).set("variance", dec(variance)).set("closeNote", note), SESSIONS).getModifiedCount() != 1) throw OpsException.conflict("SHIFT_CLOSED", "That shift was just closed.");
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(s.getString("registerId"))), new Update().set("status", "CLOSED").unset("sessionId"), REGS);
        store.audit(c, "commerce", "shift", sid, "CLOSED", "variance " + variance.toPlainString());
        return shiftReport(c, sid);
    }

    public Map<String, Object> shiftReport(OpsContext.Ctx c, String sid) {
        c.requireManager();
        Document s = store.get(c, SESSIONS, sid, "shift");
        BigDecimal cashIn = BigDecimal.ZERO, cashRefunds = BigDecimal.ZERO, paidIn = BigDecimal.ZERO, paidOut = BigDecimal.ZERO, total = BigDecimal.ZERO; Map<String, BigDecimal> byMethod = new TreeMap<>(); int sales = 0, review = 0;
        for (Document x : store.mongo().find(Query.query(Criteria.where("sessionId").is(sid).and("status").is("COMPLETED")), Document.class, SALES)) {
            sales++; total = total.add(bd(x.get("total"))); if (Boolean.TRUE.equals(x.getBoolean("needsReview"))) review++;
            for (Document p : ShopService.docs(x.get("payments"))) { BigDecimal a = bd(p.get("amount")); byMethod.merge(p.getString("method"), a, BigDecimal::add); if ("CASH".equals(p.getString("method"))) cashIn = cashIn.add(a); }
            cashIn = cashIn.subtract(bd(x.get("change")));
            for (Document rt : ShopService.docs(x.get("returns"))) if ("CASH".equals(rt.getString("refundTo")) && sid.equals(rt.getString("sessionId"))) cashRefunds = cashRefunds.add(bd(rt.get("amount")));
        }
        // returns made in this shift for sales rung up in another shift
        for (Document x : store.mongo().find(Query.query(Criteria.where("organizationId").is(c.org()).and("sessionId").ne(sid).and("returns.sessionId").is(sid)), Document.class, SALES)) for (Document rt : ShopService.docs(x.get("returns"))) if ("CASH".equals(rt.getString("refundTo")) && sid.equals(rt.getString("sessionId"))) cashRefunds = cashRefunds.add(bd(rt.get("amount")));
        for (Document m : ShopService.docs(s.get("movements"))) { if ("IN".equals(m.getString("direction"))) paidIn = paidIn.add(bd(m.get("amount"))); else paidOut = paidOut.add(bd(m.get("amount"))); }
        BigDecimal expected = money(bd(s.get("openingFloat")).add(cashIn).add(paidIn).subtract(cashRefunds).subtract(paidOut));
        Map<String, Object> out = OpsStore.view(s);
        out.put("salesCount", sales); out.put("salesTotal", money(total)); out.put("byMethod", byMethod); out.put("cashSales", money(cashIn)); out.put("cashRefunds", money(cashRefunds)); out.put("paidIn", paidIn); out.put("paidOut", paidOut); out.put("expectedCash", expected); out.put("salesNeedingReview", review);
        return out;
    }

    public List<Map<String, Object>> shifts(OpsContext.Ctx c) { c.requireManager(); return OpsStore.views(store.list(c, SESSIONS, null, Sort.by(Sort.Direction.DESC, "createdAt"), 100)); }

    // ───────────── lookup and sale ─────────────
    public List<Map<String, Object>> lookup(OpsContext.Ctx c, String regId, String q) {
        c.requireManager();
        Document r = store.get(c, REGS, regId, "register");
        String term = str(q); if (term.isEmpty()) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        Criteria cr = Criteria.where("storeId").is(r.getString("storeId")).and("status").is("ACTIVE");
        for (Document p : store.mongo().find(Query.query(cr).limit(500), Document.class, ShopService.PRODUCTS)) for (Document v : ShopService.docs(p.get("variants"))) {
            boolean hit = term.equalsIgnoreCase(v.getString("sku")) || term.equals(v.getString("barcode")) || p.getString("title").toLowerCase(Locale.ROOT).contains(term.toLowerCase(Locale.ROOT));
            if (!hit) continue;
            Map<String, Object> m = new LinkedHashMap<>(); m.put("productId", p.getString("_id")); m.put("variantId", v.getString("id")); m.put("sku", v.getString("sku")); m.put("barcode", v.getString("barcode")); m.put("title", p.getString("title") + (v.getString("name") == null ? "" : " - " + v.getString("name"))); m.put("price", bd(v.get("price")));
            if (v.getString("itemId") != null) { Document st = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("itemId").is(v.getString("itemId")).and("warehouseId").is(r.getString("warehouseId"))), Document.class, "inv_stock"); m.put("available", st == null ? BigDecimal.ZERO : bd(st.get("onHand")).subtract(bd(st.get("reserved")))); }
            out.add(m); if (out.size() >= 30) return out;
        }
        return out;
    }

    private static String codeHash(String code) { return sha(str(code).toUpperCase(Locale.ROOT).replace("-", "")); }

    public Map<String, Object> sale(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Document sess = openSession(c, text(b, "sessionId", 80, true));
        Document reg = store.get(c, REGS, sess.getString("registerId"), "register");
        Document sh = store.get(c, ShopService.STORES, reg.getString("storeId"), "store");
        String clientId = text(b, "clientId", 60, true);
        Document existing = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("registerId").is(reg.getString("_id")).and("clientId").is(clientId)), Document.class, SALES);
        if (existing != null) { Map<String, Object> v = OpsStore.view(existing); v.put("duplicate", true); return v; }
        // price from the catalogue
        List<Document> lines = new ArrayList<>(); BigDecimal subtotal = BigDecimal.ZERO; boolean anyDiscount = false; Set<String> seen = new HashSet<>();
        List<Map<String, Object>> items = maps(b.get("lines"));
        if (items.isEmpty() || items.size() > 100) throw OpsException.invalid("EMPTY_SALE", "Add between 1 and 100 lines.");
        for (Map<String, Object> it : items) {
            Document p = store.mongo().findOne(Query.query(Criteria.where("_id").is(str(it.get("productId"))).and("organizationId").is(c.org()).and("storeId").is(reg.getString("storeId")).and("status").is("ACTIVE")), Document.class, ShopService.PRODUCTS);
            if (p == null) throw OpsException.invalid("UNKNOWN_PRODUCT", "A product isn't available.");
            String vid = str(it.get("variantId")); Document v = ShopService.docs(p.get("variants")).stream().filter(x -> x.getString("id").equals(vid)).findFirst().orElseThrow(() -> OpsException.invalid("UNKNOWN_VARIANT", "A product option isn't available."));
            if (!seen.add(vid)) throw OpsException.invalid("DUPLICATE_LINE", "The same item is on two lines. Change the quantity instead.");
            BigDecimal qty = num(it.get("quantity"), "Quantity", 0, false, true); if (qty.compareTo(new BigDecimal("1000")) > 0) throw OpsException.invalid("INVALID_QUANTITY", "At most 1,000 of one item.");
            BigDecimal pct = Optional.ofNullable(num(it.get("discountPercent"), "Discount", 2, true, false)).orElse(BigDecimal.ZERO); if (pct.compareTo(new BigDecimal("100")) > 0) throw OpsException.invalid("INVALID_DISCOUNT", "A discount is at most 100%.");
            if (pct.signum() > 0) anyDiscount = true;
            BigDecimal gross = money(bd(v.get("price")).multiply(qty)), net = money(gross.subtract(gross.multiply(pct).divide(new BigDecimal("100"), 10, RoundingMode.HALF_UP)));
            lines.add(new Document("productId", p.getString("_id")).append("variantId", vid).append("sku", v.getString("sku")).append("title", p.getString("title") + (v.getString("name") == null ? "" : " - " + v.getString("name"))).append("quantity", qty.intValue()).append("unitPrice", dec(bd(v.get("price")))).append("discountPercent", dec(pct)).append("lineTotal", dec(net)).append("itemId", v.getString("itemId")));
            subtotal = subtotal.add(net);
        }
        String discountReason = text(b, "discountReason", 200, false);
        if (anyDiscount && (discountReason == null || discountReason.length() < 5)) throw OpsException.invalid("DISCOUNT_REASON_REQUIRED", "Say why a discount was given (at least 5 characters).");
        BigDecimal rate = bd(sh.get("taxPercent")), tax, total;
        if (Boolean.TRUE.equals(sh.getBoolean("taxInclusive"))) { total = money(subtotal); tax = money(subtotal.multiply(rate).divide(new BigDecimal("100").add(rate), 10, RoundingMode.HALF_UP)); }
        else { tax = money(subtotal.multiply(rate).divide(new BigDecimal("100"), 10, RoundingMode.HALF_UP)); total = money(subtotal.add(tax)); }
        // payments
        String email = str(b.get("customerEmail")).toLowerCase(Locale.ROOT);
        if (!email.isEmpty() && !email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw OpsException.invalid("INVALID_EMAIL", "Enter a valid customer email.");
        List<Document> pays = new ArrayList<>(); BigDecimal paid = BigDecimal.ZERO, cash = BigDecimal.ZERO;
        List<Map<String, Object>> rawPays = maps(b.get("payments")); if (rawPays.isEmpty()) throw OpsException.invalid("NO_PAYMENT", "Record how it was paid.");
        for (Map<String, Object> p : rawPays) {
            String m = oneOf(p, "method", METHODS, null); BigDecimal a = num(p.get("amount"), "Payment amount", 2, false, true);
            Document pd = new Document("method", m).append("amount", dec(a)).append("reference", text(p, "reference", 80, false));
            if (m.equals("GIFT_CARD")) pd.append("code", text(p, "code", 40, true));
            if (Boolean.TRUE.equals(p.get("terminal"))) {
                if (!m.equals("CARD")) throw OpsException.invalid("TERMINAL_CARD_ONLY", "Only a card payment can use the card reader.");
                String tid = reg.getString("terminal"); if (tid == null || !terminals.containsKey(tid)) throw OpsException.conflict("NO_TERMINAL", "This register has no card reader switched on.");
                pd.append("terminal", true);
            }
            if ((m.equals("STORE_CREDIT") || m.equals("LOYALTY")) && email.isEmpty()) throw OpsException.invalid("CUSTOMER_REQUIRED", "Enter the customer's email to use store credit or points.");
            if (m.equals("LOYALTY") && bd(sh.get("loyaltyValuePerPoint")).signum() == 0) throw OpsException.invalid("LOYALTY_OFF", "Points can't be spent: no value per point is set for this store.");
            pays.add(pd); paid = paid.add(a); if (m.equals("CASH")) cash = cash.add(a);
        }
        if (paid.compareTo(total) < 0) throw OpsException.invalid("UNDERPAID", "Payments add up to " + paid.toPlainString() + " but the bill is " + total.toPlainString() + ".");
        BigDecimal change = paid.subtract(total);
        if (change.signum() > 0 && change.compareTo(cash) > 0) throw OpsException.invalid("OVERPAID", "Only cash can be over-paid; change can't be given from other payments.");
        // keep the sale first: the client id makes a repeat of the same sale harmless
        Document sale = new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("registerId", reg.getString("_id")).append("sessionId", sess.getString("_id")).append("clientId", clientId).append("number", "POS-" + String.format("%06d", store.next(c, "possale")))
                .append("lines", lines).append("subtotal", dec(money(subtotal))).append("tax", dec(tax)).append("total", dec(total)).append("change", dec(money(change))).append("payments", pays).append("customerEmail", email.isEmpty() ? null : email).append("cashier", c.email()).append("discountReason", discountReason)
                .append("status", "PENDING").append("createdAt", new Date()).append("returns", new ArrayList<Document>()).append("offline", Boolean.TRUE.equals(b.get("offline")));
        try { store.mongo().insert(sale, SALES); } catch (DuplicateKeyException e) { Document again = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("registerId").is(reg.getString("_id")).and("clientId").is(clientId)), Document.class, SALES); Map<String, Object> v = OpsStore.view(again); v.put("duplicate", true); return v; }
        List<Runnable> undo = new ArrayList<>();
        try {
            for (Document p : pays) {
                BigDecimal a = bd(p.get("amount"));
                switch (p.getString("method")) {
                    case "GIFT_CARD" -> { String h = codeHash(p.getString("code")); if (store.mongo().updateFirst(Query.query(Criteria.where("organizationId").is(c.org()).and("_h_code").is(h).and("status").is("ACTIVE").and("balance").gte(dec(a))), new Update().inc("balance", dec(a.negate())), GIFTS).getModifiedCount() != 1) throw OpsException.conflict("GIFT_CARD_FAILED", "That gift card isn't valid or doesn't have enough on it."); undo.add(() -> store.mongo().updateFirst(Query.query(Criteria.where("organizationId").is(c.org()).and("_h_code").is(h)), new Update().inc("balance", dec(a)), GIFTS)); p.remove("code"); p.append("codeLast4", "…"); }
                    case "STORE_CREDIT" -> { if (store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.org() + ":" + email).and("balance").gte(dec(a))), new Update().inc("balance", dec(a.negate())), CREDITS).getModifiedCount() != 1) throw OpsException.conflict("CREDIT_FAILED", "Not enough store credit."); undo.add(() -> store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.org() + ":" + email)), new Update().inc("balance", dec(a)), CREDITS)); }
                    case "LOYALTY" -> { BigDecimal pts = a.divide(bd(sh.get("loyaltyValuePerPoint")), 0, RoundingMode.UP); if (store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.org() + ":" + email).and("points").gte(dec(pts))), new Update().inc("points", dec(pts.negate())), LOYALTY).getModifiedCount() != 1) throw OpsException.conflict("POINTS_FAILED", "Not enough points."); p.append("points", dec(pts)); undo.add(() -> store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.org() + ":" + email)), new Update().inc("points", dec(pts)), LOYALTY)); }
                    case "CARD" -> {
                        if (Boolean.TRUE.equals(p.getBoolean("terminal"))) {
                            CardTerminal.Result r = terminals.get(reg.getString("terminal")).collect(c.org(), reg.getString("_id"), a, sh.getString("currency"), sale.getString("_id") + ":" + pays.indexOf(p));
                            if (!r.ok()) throw OpsException.conflict("CARD_DECLINED", r.reason() == null ? "The card was declined." : r.reason());
                            p.put("reference", r.reference()); String rr = r.reference(); String tid = reg.getString("terminal"); undo.add(() -> terminals.get(tid).cancel(c.org(), rr));
                        }
                    }
                    default -> { }
                }
            }
        } catch (RuntimeException e) { for (Runnable u : undo) u.run(); store.mongo().remove(Query.query(Criteria.where("_id").is(sale.getString("_id"))), SALES); throw e; }
        boolean shortfall = false;
        for (Document l : lines) {
            if (l.getString("itemId") == null) continue;
            try { inventory.issue(shop.system(c.org()), l.getString("itemId"), reg.getString("warehouseId"), BigDecimal.valueOf(l.getInteger("quantity")), sale.getString("number"), "POS sale"); }
            catch (OpsException e) { if (!"INSUFFICIENT_STOCK".equals(e.getCode())) throw e; l.append("stockShortfall", true); shortfall = true; }
        }
        BigDecimal earn = bd(sh.get("loyaltyEarnPerUnit")); BigDecimal pts = BigDecimal.ZERO;
        if (!email.isEmpty() && earn.signum() > 0) { pts = total.multiply(earn).setScale(0, RoundingMode.DOWN); if (pts.signum() > 0) store.mongo().upsert(Query.query(Criteria.where("_id").is(c.org() + ":" + email)), new Update().inc("points", dec(pts)).set("organizationId", c.org()).set("email", email), LOYALTY); }
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(sale.getString("_id"))), new Update().set("status", "COMPLETED").set("lines", lines).set("payments", pays).set("needsReview", shortfall).set("pointsEarned", dec(pts)), SALES);
        return OpsStore.view(store.mongo().findOne(Query.query(Criteria.where("_id").is(sale.getString("_id"))), Document.class, SALES));
    }

    public List<Map<String, Object>> sales(OpsContext.Ctx c, String sessionId, boolean review) {
        c.requireManager();
        List<Criteria> all = new ArrayList<>(); if (sessionId != null && !sessionId.isBlank()) all.add(Criteria.where("sessionId").is(sessionId)); if (review) all.add(Criteria.where("needsReview").is(true));
        return OpsStore.views(store.list(c, SALES, all.isEmpty() ? null : new Criteria().andOperator(all), Sort.by(Sort.Direction.DESC, "createdAt"), 300));
    }

    // ───────────── returns ─────────────
    public Map<String, Object> returnSale(OpsContext.Ctx c, String saleId, Map<String, Object> b) {
        c.requireManager();
        Document sale = store.get(c, SALES, saleId, "sale");
        if (!"COMPLETED".equals(sale.getString("status"))) throw OpsException.conflict("NOT_COMPLETE", "That sale isn't complete.");
        Document sess = openSession(c, text(b, "sessionId", 80, true));
        String to = oneOf(b, "refundTo", Set.of("CASH", "STORE_CREDIT"), null); String email = sale.getString("customerEmail");
        if (to.equals("STORE_CREDIT") && email == null) throw OpsException.invalid("CUSTOMER_REQUIRED", "Store credit needs the sale to have a customer email.");
        String reason = text(b, "reason", 200, true);
        Document reg = store.get(c, REGS, sale.getString("registerId"), "register");
        BigDecimal total = BigDecimal.ZERO; List<Document> done = new ArrayList<>();
        BigDecimal subtotal = bd(sale.get("subtotal")), withTax = bd(sale.get("total")), taxFactor = subtotal.signum() == 0 ? BigDecimal.ONE : withTax.divide(subtotal, 8, RoundingMode.HALF_UP);
        for (Map<String, Object> r : maps(b.get("lines"))) {
            String vid = str(r.get("variantId")); int q = num(r.get("quantity"), "Quantity", 0, false, true).intValue();
            Document l = ShopService.docs(sale.get("lines")).stream().filter(x -> x.getString("variantId").equals(vid)).findFirst().orElseThrow(() -> OpsException.invalid("NOT_IN_SALE", "That item wasn't in the sale."));
            String f = "returned." + vid.replace(".", "_"); int sold = l.getInteger("quantity");
            Criteria room = new Criteria().orOperator(Criteria.where(f).exists(false), Criteria.where(f).lte(sold - q));
            if (store.mongo().updateFirst(Query.query(Criteria.where("_id").is(saleId).and("organizationId").is(c.org())).addCriteria(room), new Update().inc(f, q), SALES).getModifiedCount() != 1) throw OpsException.conflict("TOO_MANY", "More than was sold of " + l.getString("title") + ".");
            BigDecimal amt = money(bd(l.get("lineTotal")).divide(BigDecimal.valueOf(sold), 6, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(q)).multiply(taxFactor)); total = total.add(amt);
            done.add(new Document("variantId", vid).append("quantity", q).append("amount", dec(amt)));
            if (l.getString("itemId") != null && !Boolean.FALSE.equals(b.get("restock"))) { Document st = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("itemId").is(l.getString("itemId")).and("warehouseId").is(reg.getString("warehouseId"))), Document.class, "inv_stock"); inventory.receive(shop.system(c.org()), l.getString("itemId"), reg.getString("warehouseId"), BigDecimal.valueOf(q), st == null ? BigDecimal.ZERO : bd(st.get("avgCost")), sale.getString("number"), "POS return"); }
        }
        if (done.isEmpty()) throw OpsException.invalid("NO_LINES", "Choose what is coming back.");
        if (to.equals("STORE_CREDIT")) store.mongo().upsert(Query.query(Criteria.where("_id").is(c.org() + ":" + email)), new Update().inc("balance", dec(money(total))).set("organizationId", c.org()).set("email", email), CREDITS);
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(saleId)), new Update().push("returns", new Document("lines", done).append("amount", dec(money(total))).append("refundTo", to).append("sessionId", sess.getString("_id")).append("reason", reason).append("by", c.email()).append("at", new Date())), SALES);
        store.audit(c, "commerce", "sale", saleId, "RETURN", to + " " + money(total).toPlainString());
        return Map.of("refund", money(total), "refundTo", to);
    }

    // ───────────── gift cards, store credit, loyalty ─────────────
    public Map<String, Object> issueGiftCard(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        BigDecimal amt = num(b.get("amount"), "Amount", 2, false, true);
        byte[] r = new byte[8]; RNG.nextBytes(r); String raw = HexFormat.of().formatHex(r).toUpperCase(Locale.ROOT); String code = raw.substring(0, 4) + "-" + raw.substring(4, 8) + "-" + raw.substring(8, 12) + "-" + raw.substring(12, 16);
        Document d = new Document("balance", dec(amt)).append("initial", dec(amt)).append("status", "ACTIVE").append("last4", raw.substring(12)).append("_h_code", codeHash(code)).append("paymentNote", text(b, "paymentNote", 200, true));
        store.insert(c, GIFTS, d);
        store.audit(c, "commerce", "giftcard", d.getString("_id"), "ISSUED", amt.toPlainString());
        return Map.of("id", d.getString("_id"), "code", code, "balance", amt, "message", "Give the customer this code now. It is shown only once.");
    }

    public Map<String, Object> giftCardBalance(OpsContext.Ctx c, String code) {
        c.requireManager();
        Document d = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("_h_code").is(codeHash(code))), Document.class, GIFTS);
        if (d == null) throw OpsException.notFound("gift card");
        return Map.of("balance", bd(d.get("balance")), "status", d.getString("status"));
    }

    public Map<String, Object> customer(OpsContext.Ctx c, String email) {
        c.requireManager();
        String e = str(email).toLowerCase(Locale.ROOT);
        Document cr = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + e)), Document.class, CREDITS), lo = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + e)), Document.class, LOYALTY);
        return Map.of("email", e, "storeCredit", cr == null ? BigDecimal.ZERO : bd(cr.get("balance")), "points", lo == null ? BigDecimal.ZERO : bd(lo.get("points")));
    }

    /** The same receipt as ESC/POS bytes for a thermal printer (ASCII only). */
    public byte[] receiptBytes(OpsContext.Ctx c, String saleId) { return EscPos.render(String.valueOf(receipt(c, saleId).get("text"))); }

    /** A plain-text receipt, 42 characters wide, for any printer that prints text. Printer-specific commands (ESC/POS) are not built. */
    public Map<String, Object> receipt(OpsContext.Ctx c, String saleId) {
        c.requireManager();
        Document s = store.get(c, SALES, saleId, "sale");
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%-42s%n", s.getString("number"))).append(((Date) s.get("createdAt")).toInstant().toString().replace('T', ' ').substring(0, 16)).append("\n------------------------------------------\n");
        for (Document l : ShopService.docs(s.get("lines"))) { String t = l.getString("title"); if (t.length() > 24) t = t.substring(0, 24); sb.append(String.format("%-24s %3d %12s%n", t, l.getInteger("quantity"), bd(l.get("lineTotal")).toPlainString())); }
        sb.append("------------------------------------------\n").append(String.format("%-28s %13s%n", "Tax", bd(s.get("tax")).toPlainString())).append(String.format("%-28s %13s%n", "TOTAL", bd(s.get("total")).toPlainString()));
        for (Document p : ShopService.docs(s.get("payments"))) sb.append(String.format("%-28s %13s%n", p.getString("method"), bd(p.get("amount")).toPlainString()));
        if (bd(s.get("change")).signum() > 0) sb.append(String.format("%-28s %13s%n", "Change", bd(s.get("change")).toPlainString()));
        return Map.of("text", sb.toString(), "sale", OpsStore.view(s));
    }
}
