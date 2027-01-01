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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Storefronts, catalogue, pages and blog, coupons, orders, returns and refunds.
 * Prices always come from the catalogue on the server; a price sent from a browser is ignored. Stock is reserved when an order is placed and issued when it is fulfilled.
 * Coupons are claimed atomically so a usage limit holds. Taxes, shipping and payment methods are whatever an admin typed in; nothing is assumed.
 * No online payment provider is connected: a manager records that a payment was received. Customer logins, wishlists, accounting entries and CRM contacts are not created from here.
 */
@Service
public class ShopService {
    static final String STORES = "cm_stores", PRODUCTS = "cm_products", PAGES = "cm_pages", COUPONS = "cm_coupons", ORDERS = "cm_orders", RETURNS = "cm_returns", CARTS = "cm_carts";
    private static final Pattern SLUG = Pattern.compile("^[a-z0-9][a-z0-9-]{1,48}[a-z0-9]$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final SecureRandom RNG = new SecureRandom();
    private final OpsStore store;
    private final InventoryService inventory;
    private final OpsContext context;

    public ShopService(OpsStore store, InventoryService inventory, OpsContext context) { this.store = store; this.inventory = inventory; this.context = context; }

    @SuppressWarnings("unchecked") static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }
    static String sha(String s) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); } catch (Exception e) { throw new IllegalStateException(e); } }
    static String token() { byte[] b = new byte[18]; RNG.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    static BigDecimal money(BigDecimal b) { return b.setScale(2, RoundingMode.HALF_UP); }
    /** The storefront acts on stock as itself, not as a signed-in person. */
    OpsContext.Ctx system(String org) { return new OpsContext.Ctx(org, "storefront", OpsContext.INVENTORY, true); }

    // ───────────── stores ─────────────
    public Map<String, Object> saveStore(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = id == null ? new Document("status", "DRAFT") : store.get(c, STORES, id, "store");
        if (id == null) {
            String slug = str(b.get("slug")).toLowerCase(Locale.ROOT);
            if (!SLUG.matcher(slug).matches()) throw OpsException.invalid("INVALID_SLUG", "The web address name uses 3 to 50 lowercase letters, digits or hyphens.");
            d.put("slug", slug);
        }
        d.put("name", text(b, "name", 100, true));
        String cur = str(b.get("currency")).toUpperCase(Locale.ROOT); if (!cur.isEmpty()) { if (!cur.matches("[A-Z]{3}")) throw OpsException.invalid("INVALID_CURRENCY", "Use a three-letter currency code."); d.put("currency", cur); } else if (id == null) throw OpsException.invalid("MISSING_CURRENCY", "Choose a currency.");
        if (b.containsKey("warehouseId")) { String w = text(b, "warehouseId", 80, false); if (w != null && !store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(w)), "inv_warehouses")) throw OpsException.invalid("UNKNOWN_WAREHOUSE", "That warehouse doesn't exist in Inventory."); d.put("warehouseId", w); }
        if (b.containsKey("taxPercent")) d.put("taxPercent", dec(Optional.ofNullable(num(b.get("taxPercent"), "Tax rate", 3, true, false)).orElse(BigDecimal.ZERO)));
        if (b.containsKey("taxInclusive")) d.put("taxInclusive", Boolean.TRUE.equals(b.get("taxInclusive")));
        if (b.containsKey("theme")) d.put("theme", oneOf(b, "theme", Set.of("LIGHT", "DARK", "WARM"), "LIGHT"));
        if (b.containsKey("primaryColor")) { String col = str(b.get("primaryColor")); if (!col.matches("^#[0-9a-fA-F]{6}$")) throw OpsException.invalid("INVALID_COLOR", "Use a colour like #4f46e5."); d.put("primaryColor", col); }
        if (b.containsKey("seoTitle")) d.put("seoTitle", text(b, "seoTitle", 70, false));
        if (b.containsKey("seoDescription")) d.put("seoDescription", text(b, "seoDescription", 160, false));
        if (b.containsKey("shipping")) {
            List<Document> ms = new ArrayList<>(); Set<String> seen = new HashSet<>();
            for (Map<String, Object> m : maps(b.get("shipping"))) {
                String code = text(m, "code", 20, true).toUpperCase(Locale.ROOT); if (!seen.add(code)) throw OpsException.invalid("DUPLICATE", "Shipping method " + code + " is listed twice.");
                Document x = new Document("code", code).append("name", text(m, "name", 60, true)).append("price", dec(num(m.get("price"), "Shipping price", 2, true, true)));
                BigDecimal free = num(m.get("freeOver"), "Free over", 2, false, false); if (free != null) x.append("freeOver", dec(free));
                ms.add(x);
            }
            if (ms.size() > 20) throw OpsException.invalid("TOO_MANY", "At most 20 shipping methods."); d.put("shipping", ms);
        }
        if (b.containsKey("paymentMethods")) { List<String> pm = new ArrayList<>(); for (Object o : (b.get("paymentMethods") instanceof List<?> l ? l : List.of())) { String s = str(o).toUpperCase(Locale.ROOT); if (Set.of("CASH_ON_DELIVERY", "BANK_TRANSFER", "PAY_AT_STORE", "CARD").contains(s) && !pm.contains(s)) pm.add(s); } d.put("paymentMethods", pm); }
        if (b.containsKey("loyaltyEarnPerUnit")) d.put("loyaltyEarnPerUnit", dec(Optional.ofNullable(num(b.get("loyaltyEarnPerUnit"), "Points per currency unit", 4, true, false)).orElse(BigDecimal.ZERO)));
        if (b.containsKey("loyaltyValuePerPoint")) d.put("loyaltyValuePerPoint", dec(Optional.ofNullable(num(b.get("loyaltyValuePerPoint"), "Value of a point", 4, true, false)).orElse(BigDecimal.ZERO)));
        if (b.containsKey("status")) d.put("status", oneOf(b, "status", Set.of("DRAFT", "ACTIVE", "PAUSED"), null));
        try { if (id == null) store.insert(c, STORES, d); else store.save(STORES, d); } catch (DuplicateKeyException e) { throw OpsException.conflict("SLUG_TAKEN", "That web address name is taken."); }
        return OpsStore.view(d);
    }

    public List<Map<String, Object>> stores(OpsContext.Ctx c) { return OpsStore.views(store.list(c, STORES, null, Sort.by("name"), 100)); }

    Document storeBySlug(String slug) {
        if (slug == null || slug.length() > 60) throw OpsException.notFound("shop");
        Document s = store.mongo().findOne(Query.query(Criteria.where("slug").is(slug).and("status").is("ACTIVE")), Document.class, STORES);
        if (s == null || !context.isOn(s.getString("organizationId"), OpsContext.COMMERCE)) throw OpsException.notFound("shop");
        return s;
    }

    // ───────────── catalogue ─────────────
    public Map<String, Object> saveProduct(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = id == null ? new Document("status", "DRAFT") : store.get(c, PRODUCTS, id, "product");
        d.put("title", text(b, "title", 150, true));
        if (id == null) { String s = str(b.get("slug")).toLowerCase(Locale.ROOT); if (!SLUG.matcher(s).matches()) throw OpsException.invalid("INVALID_SLUG", "The product web name uses 3 to 50 lowercase letters, digits or hyphens."); d.put("slug", s); d.put("storeId", store.get(c, STORES, text(b, "storeId", 80, true), "store").getString("_id")); }
        if (b.containsKey("description")) d.put("description", text(b, "description", 5000, false));
        if (b.containsKey("category")) d.put("category", text(b, "category", 60, false));
        if (b.containsKey("status")) d.put("status", oneOf(b, "status", Set.of("DRAFT", "ACTIVE", "ARCHIVED"), null));
        if (b.containsKey("seoTitle")) d.put("seoTitle", text(b, "seoTitle", 70, false));
        if (b.containsKey("seoDescription")) d.put("seoDescription", text(b, "seoDescription", 160, false));
        if (b.containsKey("images")) { List<String> imgs = new ArrayList<>(); for (Object o : (b.get("images") instanceof List<?> l ? l : List.of())) { String f = str(o); if (!f.isEmpty() && imgs.size() < 10) { if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(f)), "file_items")) throw OpsException.invalid("FILE_NOT_FOUND", "An image isn't in the file library."); imgs.add(f); } } d.put("images", imgs); }
        if (b.containsKey("variants") || id == null) {
            List<Document> vs = new ArrayList<>(); Set<String> skus = new HashSet<>();
            for (Map<String, Object> v : maps(b.get("variants"))) {
                String sku = text(v, "sku", 40, true).toUpperCase(Locale.ROOT); if (!skus.add(sku)) throw OpsException.invalid("DUPLICATE_SKU", "SKU " + sku + " is on two variants.");
                Document x = new Document("id", str(v.get("id")).isEmpty() ? UUID.randomUUID().toString() : str(v.get("id"))).append("sku", sku).append("name", text(v, "name", 80, false)).append("price", dec(num(v.get("price"), "Price", 2, true, true))).append("barcode", text(v, "barcode", 40, false));
                BigDecimal cmp = num(v.get("compareAt"), "Compare-at price", 2, false, false); if (cmp != null) x.append("compareAt", dec(cmp));
                String item = text(v, "itemId", 80, false);
                if (item != null) { if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(item).and("kind").is("GOODS")), "inv_items")) throw OpsException.invalid("UNKNOWN_ITEM", "Link to a goods item that exists in Inventory."); x.append("itemId", item); }
                vs.add(x);
            }
            if (vs.isEmpty() || vs.size() > 50) throw OpsException.invalid("INVALID_VARIANTS", "A product has between 1 and 50 variants.");
            d.put("variants", vs);
        }
        if ("ACTIVE".equals(d.getString("status")) && docs(d.get("variants")).isEmpty()) throw OpsException.invalid("NO_VARIANTS", "Add a price first.");
        try { if (id == null) store.insert(c, PRODUCTS, d); else store.save(PRODUCTS, d); } catch (DuplicateKeyException e) { throw OpsException.conflict("SLUG_TAKEN", "A product with that web name exists in this store."); }
        return OpsStore.view(d);
    }

    public List<Map<String, Object>> products(OpsContext.Ctx c, String storeId) { return OpsStore.views(store.list(c, PRODUCTS, storeId == null || storeId.isBlank() ? null : Criteria.where("storeId").is(storeId), Sort.by("title"), 2000)); }

    // ───────────── pages and blog ─────────────
    private static final Set<String> BLOCKS = Set.of("HEADING", "TEXT", "IMAGE", "BUTTON", "PRODUCTS", "DIVIDER");

    public Map<String, Object> savePage(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = id == null ? new Document("status", "DRAFT") : store.get(c, PAGES, id, "page");
        d.put("title", text(b, "title", 150, true));
        if (id == null) {
            String s = str(b.get("slug")).toLowerCase(Locale.ROOT); if (!SLUG.matcher(s).matches()) throw OpsException.invalid("INVALID_SLUG", "The page web name uses 3 to 50 lowercase letters, digits or hyphens.");
            d.append("slug", s).append("storeId", store.get(c, STORES, text(b, "storeId", 80, true), "store").getString("_id")).append("kind", oneOf(b, "kind", Set.of("PAGE", "BLOG"), "PAGE"));
            String tpl = str(b.get("template")).toUpperCase(Locale.ROOT);
            if (!b.containsKey("blocks") && !tpl.isEmpty()) { Map<String, Object> copy = new LinkedHashMap<>(b); copy.put("blocks", template(tpl)); b = copy; }
        }
        if (b.containsKey("blocks")) {
            List<Document> bl = new ArrayList<>();
            for (Map<String, Object> x : maps(b.get("blocks"))) {
                String type = oneOf(x, "type", BLOCKS, null);
                Document k = new Document("type", type);
                if (type.equals("HEADING") || type.equals("TEXT") || type.equals("BUTTON")) k.append("text", text(x, "text", type.equals("TEXT") ? 5000 : 200, true));
                if (type.equals("BUTTON")) { String link = text(x, "link", 300, true); if (!(link.startsWith("/") || link.startsWith("https://"))) throw OpsException.invalid("INVALID_LINK", "A button links to a page on this site (starting with /) or an https:// address."); k.append("link", link); }
                if (type.equals("IMAGE")) { String f = text(x, "fileId", 80, true); if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(f)), "file_items")) throw OpsException.invalid("FILE_NOT_FOUND", "Choose an image from the file library."); k.append("fileId", f).append("alt", text(x, "alt", 150, false)); }
                if (type.equals("PRODUCTS")) k.append("category", text(x, "category", 60, false));
                bl.add(k);
            }
            if (bl.size() > 100) throw OpsException.invalid("TOO_MANY_BLOCKS", "At most 100 blocks on a page.");
            d.put("blocks", bl);
        }
        if (b.containsKey("excerpt")) d.put("excerpt", text(b, "excerpt", 300, false));
        if (b.containsKey("seoTitle")) d.put("seoTitle", text(b, "seoTitle", 70, false));
        if (b.containsKey("seoDescription")) d.put("seoDescription", text(b, "seoDescription", 160, false));
        if (b.containsKey("status")) { String st = oneOf(b, "status", Set.of("DRAFT", "PUBLISHED"), null); if (st.equals("PUBLISHED") && !"PUBLISHED".equals(d.getString("status"))) d.put("publishedAt", new Date()); d.put("status", st); }
        try { if (id == null) store.insert(c, PAGES, d); else store.save(PAGES, d); } catch (DuplicateKeyException e) { throw OpsException.conflict("SLUG_TAKEN", "A page with that web name exists in this store."); }
        return OpsStore.view(d);
    }

    private static List<Map<String, Object>> template(String t) {
        return switch (t) {
            case "LANDING" -> List.of(Map.of("type", "HEADING", "text", "Welcome"), Map.of("type", "TEXT", "text", "Tell visitors what you offer."), Map.of("type", "PRODUCTS"), Map.of("type", "BUTTON", "text", "Shop now", "link", "/"));
            case "ABOUT" -> List.of(Map.of("type", "HEADING", "text", "About us"), Map.of("type", "TEXT", "text", "Your story."));
            case "CONTACT" -> List.of(Map.of("type", "HEADING", "text", "Contact us"), Map.of("type", "TEXT", "text", "How people can reach you."));
            default -> List.of();
        };
    }

    public List<Map<String, Object>> pages(OpsContext.Ctx c, String storeId) { return OpsStore.views(store.list(c, PAGES, storeId == null || storeId.isBlank() ? null : Criteria.where("storeId").is(storeId), Sort.by("title"), 1000)); }

    // ───────────── coupons and promotions ─────────────
    public Map<String, Object> saveCoupon(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = id == null ? new Document("used", 0).append("active", true) : store.get(c, COUPONS, id, "coupon");
        boolean auto = Boolean.TRUE.equals(b.get("auto"));
        if (id == null) {
            d.put("auto", auto);
            String code = str(b.get("code")).toUpperCase(Locale.ROOT);
            if (auto) code = "AUTO-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
            else if (!code.matches("^[A-Z0-9][A-Z0-9_-]{2,29}$")) throw OpsException.invalid("INVALID_CODE", "A coupon code is 3 to 30 capital letters, digits, _ or -.");
            d.put("code", code);
        }
        d.put("label", text(b, "label", 100, false));
        d.put("type", oneOf(b, "type", Set.of("PERCENT", "FIXED", "FREE_SHIPPING"), id == null ? null : d.getString("type")));
        if (!"FREE_SHIPPING".equals(d.getString("type"))) { BigDecimal v = num(b.get("value"), "Value", 2, false, true); if ("PERCENT".equals(d.getString("type")) && v.compareTo(new BigDecimal("100")) > 0) throw OpsException.invalid("INVALID_PERCENT", "A percentage is at most 100."); d.put("value", dec(v)); }
        if (b.containsKey("minSubtotal")) d.put("minSubtotal", dec(Optional.ofNullable(num(b.get("minSubtotal"), "Minimum spend", 2, true, false)).orElse(BigDecimal.ZERO)));
        if (b.containsKey("usageLimit")) { BigDecimal l = num(b.get("usageLimit"), "Usage limit", 0, false, false); d.put("usageLimit", l == null ? null : l.intValue()); }
        if (b.containsKey("startsOn")) { LocalDate s = date(b.get("startsOn"), "Start", false); d.put("startsOn", s == null ? null : s.toString()); }
        if (b.containsKey("endsOn")) { LocalDate s = date(b.get("endsOn"), "End", false); d.put("endsOn", s == null ? null : s.toString()); }
        if (b.containsKey("storeId")) { String s = text(b, "storeId", 80, false); if (s != null) store.get(c, STORES, s, "store"); d.put("storeId", s); }
        if (b.containsKey("category")) d.put("category", text(b, "category", 60, false));
        if (b.containsKey("active")) d.put("active", Boolean.TRUE.equals(b.get("active")));
        try { if (id == null) store.insert(c, COUPONS, d); else store.save(COUPONS, d); } catch (DuplicateKeyException e) { throw OpsException.conflict("CODE_EXISTS", "That coupon code exists."); }
        return OpsStore.view(d);
    }

    public List<Map<String, Object>> coupons(OpsContext.Ctx c) { return OpsStore.views(store.list(c, COUPONS, null, Sort.by(Sort.Direction.DESC, "createdAt"), 500)); }

    // ───────────── pricing ─────────────
    /** The result of pricing a basket: lines with server prices, discount, shipping, tax, total, and the coupon that applied (if any). */
    record Priced(List<Document> lines, BigDecimal subtotal, BigDecimal discount, BigDecimal shipping, BigDecimal tax, BigDecimal total, List<String> applied, Document coupon) {}

    Priced price(Document shop, List<Map<String, Object>> items, String couponCode, String shippingCode) {
        if (items.isEmpty() || items.size() > 50) throw OpsException.invalid("EMPTY_CART", "Add between 1 and 50 items.");
        String org = shop.getString("organizationId"); List<Document> lines = new ArrayList<>(); BigDecimal subtotal = BigDecimal.ZERO; Set<String> seen = new HashSet<>();
        for (Map<String, Object> it : items) {
            String pid = str(it.get("productId")), vid = str(it.get("variantId"));
            Document p = store.mongo().findOne(Query.query(Criteria.where("_id").is(pid).and("organizationId").is(org).and("storeId").is(shop.getString("_id")).and("status").is("ACTIVE")), Document.class, PRODUCTS);
            if (p == null) throw OpsException.invalid("UNKNOWN_PRODUCT", "A product in your basket isn't available any more.");
            Document v = docs(p.get("variants")).stream().filter(x -> x.getString("id").equals(vid)).findFirst().orElse(null);
            if (v == null) throw OpsException.invalid("UNKNOWN_VARIANT", "That option isn't available.");
            if (!seen.add(vid)) throw OpsException.invalid("DUPLICATE_LINE", "The same item is in the basket twice.");
            int qty = num(it.get("quantity"), "Quantity", 0, false, true).intValue(); if (qty > 100) throw OpsException.invalid("INVALID_QUANTITY", "At most 100 of one item.");
            BigDecimal unit = bd(v.get("price")), line = money(unit.multiply(BigDecimal.valueOf(qty)));
            lines.add(new Document("productId", pid).append("variantId", vid).append("sku", v.getString("sku")).append("title", p.getString("title") + (v.getString("name") == null ? "" : " - " + v.getString("name"))).append("category", p.getString("category"))
                    .append("quantity", qty).append("unitPrice", dec(unit)).append("lineTotal", dec(line)).append("itemId", v.getString("itemId")));
            subtotal = subtotal.add(line);
        }
        // shipping
        BigDecimal shipping = BigDecimal.ZERO;
        if (shippingCode != null && !shippingCode.isBlank()) {
            Document m = docs(shop.get("shipping")).stream().filter(x -> x.getString("code").equals(shippingCode.toUpperCase(Locale.ROOT))).findFirst().orElseThrow(() -> OpsException.invalid("UNKNOWN_SHIPPING", "Choose one of the shipping methods."));
            shipping = bd(m.get("price")); if (m.get("freeOver") != null && subtotal.compareTo(bd(m.get("freeOver"))) >= 0) shipping = BigDecimal.ZERO;
        }
        // discounts: one coupon code, and the best automatic promotion
        List<String> applied = new ArrayList<>(); BigDecimal discount = BigDecimal.ZERO; Document used = null; boolean freeShip = false;
        List<Document> candidates = new ArrayList<>();
        for (Document a : store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("auto").is(true).and("active").is(true)), Document.class, COUPONS)) candidates.add(a);
        Document code = null;
        if (couponCode != null && !couponCode.isBlank()) {
            code = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(org).and("code").is(couponCode.trim().toUpperCase(Locale.ROOT)).and("auto").is(false).and("active").is(true)), Document.class, COUPONS);
            if (code == null) throw OpsException.invalid("BAD_COUPON", "That coupon code isn't valid.");
        }
        Document best = null; BigDecimal bestAmt = BigDecimal.ZERO;
        for (Document a : candidates) { BigDecimal amt = couponValue(a, shop, lines, subtotal); if (amt != null && amt.compareTo(bestAmt) > 0) { best = a; bestAmt = amt; } else if (amt != null && "FREE_SHIPPING".equals(a.getString("type")) && best == null && shipping.signum() > 0) { best = a; } }
        if (best != null) { discount = discount.add(bestAmt); applied.add(best.getString("label") == null ? best.getString("code") : best.getString("label")); freeShip |= "FREE_SHIPPING".equals(best.getString("type")); }
        if (code != null) {
            BigDecimal amt = couponValue(code, shop, lines, subtotal.subtract(discount));
            if (amt == null) throw OpsException.invalid("COUPON_NOT_APPLICABLE", "That coupon doesn't apply to this basket.");
            discount = discount.add(amt); applied.add(code.getString("code")); used = code; freeShip |= "FREE_SHIPPING".equals(code.getString("type"));
        }
        discount = money(discount.min(subtotal));
        if (freeShip) shipping = BigDecimal.ZERO;
        BigDecimal rate = bd(shop.get("taxPercent")), taxable = subtotal.subtract(discount), tax, total;
        if (Boolean.TRUE.equals(shop.getBoolean("taxInclusive"))) { tax = money(taxable.multiply(rate).divide(new BigDecimal("100").add(rate), 10, RoundingMode.HALF_UP)); total = money(taxable.add(shipping)); }
        else { tax = money(taxable.multiply(rate).divide(new BigDecimal("100"), 10, RoundingMode.HALF_UP)); total = money(taxable.add(tax).add(shipping)); }
        return new Priced(lines, money(subtotal), discount, money(shipping), tax, total, applied, used);
    }

    /** What a coupon takes off, or null if it doesn't apply (not started, ended, used up, store or minimum not met). Free-shipping coupons take off nothing here. */
    private BigDecimal couponValue(Document cp, Document shop, List<Document> lines, BigDecimal base) {
        LocalDate today = LocalDate.now();
        if (cp.getString("startsOn") != null && LocalDate.parse(cp.getString("startsOn")).isAfter(today)) return null;
        if (cp.getString("endsOn") != null && LocalDate.parse(cp.getString("endsOn")).isBefore(today)) return null;
        if (cp.getString("storeId") != null && !cp.getString("storeId").equals(shop.getString("_id"))) return null;
        if (cp.getInteger("usageLimit") != null && cp.getInteger("used", 0) >= cp.getInteger("usageLimit")) return null;
        BigDecimal eligible = base;
        if (cp.getString("category") != null) { eligible = BigDecimal.ZERO; for (Document l : lines) if (cp.getString("category").equalsIgnoreCase(str(l.get("category")))) eligible = eligible.add(bd(l.get("lineTotal"))); if (eligible.signum() == 0) return null; }
        if (bd(cp.get("minSubtotal")).compareTo(base) > 0) return null;
        return switch (cp.getString("type")) { case "PERCENT" -> money(eligible.multiply(bd(cp.get("value"))).divide(new BigDecimal("100"), 10, RoundingMode.HALF_UP)); case "FIXED" -> money(bd(cp.get("value")).min(eligible)); default -> BigDecimal.ZERO; };
    }

    // ───────────── public storefront ─────────────
    public Map<String, Object> publicStore(String slug) {
        Document s = storeBySlug(slug);
        Map<String, Object> v = new LinkedHashMap<>();
        for (String k : new String[]{"name", "slug", "currency", "theme", "primaryColor", "seoTitle", "seoDescription", "taxPercent", "taxInclusive", "paymentMethods"}) v.put(k, s.get(k) instanceof org.bson.types.Decimal128 d ? d.bigDecimalValue() : s.get(k));
        v.put("cardPayments", s.getString("cardGateway") != null && !"NONE".equals(s.getString("cardGateway")));
        List<Map<String, Object>> ship = new ArrayList<>(); for (Document m : docs(s.get("shipping"))) ship.add(OpsStore.view(m)); v.put("shipping", ship);
        v.put("pages", OpsStore.views(store.mongo().find(Query.query(Criteria.where("storeId").is(s.getString("_id")).and("status").is("PUBLISHED")).with(Sort.by("title")), Document.class, PAGES).stream().map(p -> new Document("slug", p.getString("slug")).append("title", p.getString("title")).append("kind", p.getString("kind"))).toList()));
        return v;
    }

    public Map<String, Object> publicPage(String slug, String page) {
        Document s = storeBySlug(slug);
        Document p = store.mongo().findOne(Query.query(Criteria.where("storeId").is(s.getString("_id")).and("slug").is(page).and("status").is("PUBLISHED")), Document.class, PAGES);
        if (p == null) throw OpsException.notFound("page");
        return OpsStore.view(p);
    }

    public List<Map<String, Object>> publicProducts(String slug, String q, String category) {
        Document s = storeBySlug(slug);
        Criteria cr = Criteria.where("storeId").is(s.getString("_id")).and("status").is("ACTIVE");
        if (category != null && !category.isBlank()) cr = cr.and("category").is(category);
        if (q != null && !q.isBlank()) cr = cr.and("title").regex(".*" + Pattern.quote(q.trim()) + ".*", "i");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document p : store.mongo().find(Query.query(cr).with(Sort.by("title")).limit(200), Document.class, PRODUCTS)) out.add(publicProductView(s, p));
        return out;
    }

    public Map<String, Object> publicProduct(String slug, String product) {
        Document s = storeBySlug(slug);
        Document p = store.mongo().findOne(Query.query(Criteria.where("storeId").is(s.getString("_id")).and("slug").is(product).and("status").is("ACTIVE")), Document.class, PRODUCTS);
        if (p == null) throw OpsException.notFound("product");
        return publicProductView(s, p);
    }

    private Map<String, Object> publicProductView(Document shop, Document p) {
        Map<String, Object> v = OpsStore.view(p); v.remove("createdBy");
        List<Map<String, Object>> vs = new ArrayList<>();
        for (Document x : docs(p.get("variants"))) { Map<String, Object> m = OpsStore.view(x); m.remove("itemId"); m.put("inStock", stockOf(shop, x) > 0 || x.getString("itemId") == null); vs.add(m); }
        v.put("variants", vs);
        return v;
    }

    /** Whole units available for a variant in the store's warehouse. A variant with no stock link is treated as always available. */
    private double stockOf(Document shop, Document variant) {
        if (variant.getString("itemId") == null || shop.getString("warehouseId") == null) return Double.MAX_VALUE;
        Document st = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(shop.getString("organizationId")).and("itemId").is(variant.getString("itemId")).and("warehouseId").is(shop.getString("warehouseId"))), Document.class, "inv_stock");
        if (st == null) return 0;
        return bd(st.get("onHand")).subtract(bd(st.get("reserved"))).doubleValue();
    }

    public Map<String, Object> quote(String slug, Map<String, Object> b) {
        Document s = storeBySlug(slug);
        Priced p = price(s, maps(b.get("items")), str(b.get("coupon")), str(b.get("shipping")));
        return pricedView(p);
    }

    private Map<String, Object> pricedView(Priced p) {
        Map<String, Object> v = new LinkedHashMap<>(); List<Map<String, Object>> ls = new ArrayList<>();
        for (Document l : p.lines()) { Map<String, Object> m = OpsStore.view(l); m.remove("itemId"); ls.add(m); }
        v.put("lines", ls); v.put("subtotal", p.subtotal()); v.put("discount", p.discount()); v.put("shipping", p.shipping()); v.put("tax", p.tax()); v.put("total", p.total()); v.put("applied", p.applied());
        return v;
    }

    /** Places an order from the public shop. Returns the order number and a tracking code that is shown only this once. */
    public Map<String, Object> checkout(String slug, Map<String, Object> b) {
        Document s = storeBySlug(slug);
        if (!str(b.get("website")).isEmpty()) return Map.of("ok", true);
        String org = s.getString("organizationId");
        String email = str(b.get("email")).toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(email).matches() || email.length() > 254) throw OpsException.invalid("INVALID_EMAIL", "Enter a valid email address.");
        Document customer = new Document("name", text(b, "name", 100, true)).append("email", email).append("phone", text(b, "phone", 30, false)).append("address", text(b, "address", 400, true));
        List<String> methods = new ArrayList<>(); for (Object o : (s.get("paymentMethods") instanceof List<?> l ? l : List.<Object>of())) methods.add(String.valueOf(o));
        String pay = oneOf(b, "paymentMethod", new HashSet<>(methods), null);
        if (docs(s.get("shipping")).isEmpty()) throw OpsException.invalid("NO_SHIPPING", "This shop isn't set up to take orders yet.");
        if (store.mongo().count(Query.query(Criteria.where("organizationId").is(org).and("storeId").is(s.getString("_id")).and("customer.email").is(email).and("status").is("PLACED").and("paymentStatus").is("UNPAID")), ORDERS) >= 5) throw OpsException.conflict("TOO_MANY_OPEN", "You already have several unpaid orders. Please wait for them to be handled.");
        Priced p = price(s, maps(b.get("items")), str(b.get("coupon")), text(b, "shipping", 20, true));
        // keep stock for the order (a failure part-way puts back what was kept)
        List<Document> kept = new ArrayList<>(); OpsContext.Ctx sys = system(org);
        try {
            for (Document l : p.lines()) {
                if (l.getString("itemId") == null || s.getString("warehouseId") == null) continue;
                inventory.reserve(sys, l.getString("itemId"), s.getString("warehouseId"), BigDecimal.valueOf(l.getInteger("quantity")), false); kept.add(l);
            }
            if (p.coupon() != null) {
                Query q = Query.query(Criteria.where("_id").is(p.coupon().getString("_id")));
                if (p.coupon().getInteger("usageLimit") != null) q.addCriteria(Criteria.where("used").lt(p.coupon().getInteger("usageLimit")));
                if (store.mongo().updateFirst(q, new Update().inc("used", 1), COUPONS).getModifiedCount() != 1) throw OpsException.conflict("COUPON_USED_UP", "That coupon has just been used up.");
            }
        } catch (RuntimeException e) {
            for (Document l : kept) { try { inventory.reserve(sys, l.getString("itemId"), s.getString("warehouseId"), BigDecimal.valueOf(l.getInteger("quantity")), true); } catch (RuntimeException ignored) { /* nothing more to do */ } }
            if (e instanceof OpsException oe && "INSUFFICIENT_STOCK".equals(oe.getCode())) throw OpsException.conflict("OUT_OF_STOCK", "Something in your basket just sold out. Please check your basket.");
            throw e;
        }
        String tracking = token();
        Document o = new Document("_id", UUID.randomUUID().toString()).append("organizationId", org).append("storeId", s.getString("_id")).append("channel", "WEB").append("customer", customer).append("lines", p.lines()).append("subtotal", dec(p.subtotal())).append("discount", dec(p.discount())).append("shipping", dec(p.shipping()))
                .append("tax", dec(p.tax())).append("total", dec(p.total())).append("currency", s.getString("currency")).append("coupons", p.applied()).append("couponId", p.coupon() == null ? null : p.coupon().getString("_id")).append("status", "PLACED").append("paymentMethod", pay).append("paymentStatus", "UNPAID").append("refunded", dec(BigDecimal.ZERO)).append("paid", dec(BigDecimal.ZERO))
                .append("shippingMethod", str(b.get("shipping")).toUpperCase(Locale.ROOT)).append("warehouseId", s.getString("warehouseId")).append("marketingConsent", Boolean.TRUE.equals(b.get("marketingConsent"))).append("_h_track", sha(tracking)).append("createdAt", new Date()).append("number", "W-" + String.format("%06d", store.next(system(org), "weborder")));
        String sessionTok = str(b.get("session"));
        if (!sessionTok.isEmpty()) {
            Document ses = store.mongo().findOne(Query.query(Criteria.where("_id").is(sha(sessionTok)).and("storeId").is(s.getString("_id")).and("expiresAt").gt(new Date())), Document.class, "cm_customer_sessions");
            if (ses != null) o.append("customerId", ses.getString("customerId"));
        }
        store.mongo().insert(o, ORDERS);
        if (b.get("cartId") != null) store.mongo().updateFirst(Query.query(Criteria.where("_id").is(str(b.get("cartId"))).and("organizationId").is(org)), new Update().set("converted", true), CARDS_COLL);
        Map<String, Object> out = new LinkedHashMap<>(); out.put("number", o.getString("number")); out.put("total", p.total()); out.put("currency", s.getString("currency")); out.put("trackingCode", tracking); out.put("paymentMethod", pay);
        out.put("message", "Keep the tracking code: it is shown only once and is needed to look up this order.");
        return out;
    }
    private static final String CARDS_COLL = CARTS;

    public Map<String, Object> track(String slug, String number, String email, String code) {
        Document s = storeBySlug(slug);
        Document o = store.mongo().findOne(Query.query(Criteria.where("storeId").is(s.getString("_id")).and("number").is(str(number)).and("_h_track").is(sha(str(code)))), Document.class, ORDERS);
        if (o == null || !str(email).toLowerCase(Locale.ROOT).equals(o.get("customer", Document.class).getString("email"))) throw OpsException.notFound("order");
        Map<String, Object> v = OpsStore.view(o); v.remove("couponId"); v.remove("warehouseId");
        return v;
    }

    /** A shopper who agrees may leave their email so a manager can follow up on a basket they left. Nothing is sent automatically. */
    public Map<String, Object> saveCart(String slug, Map<String, Object> b) {
        Document s = storeBySlug(slug);
        if (!Boolean.TRUE.equals(b.get("consent"))) throw OpsException.invalid("CONSENT_REQUIRED", "We can only keep your basket if you agree to be contacted about it.");
        String email = str(b.get("email")).toLowerCase(Locale.ROOT); if (!EMAIL.matcher(email).matches()) throw OpsException.invalid("INVALID_EMAIL", "Enter a valid email address.");
        Priced p = price(s, maps(b.get("items")), null, null);
        Document c = new Document("_id", s.getString("_id") + ":" + sha(email)).append("organizationId", s.getString("organizationId")).append("storeId", s.getString("_id")).append("email", email).append("total", dec(p.total())).append("itemCount", p.lines().size()).append("converted", false).append("consentAt", new Date()).append("updatedAt", new Date());
        store.mongo().save(c, CARTS);
        return Map.of("ok", true);
    }

    public List<Map<String, Object>> abandonedCarts(OpsContext.Ctx c) {
        c.requireManager();
        Date cutoff = Date.from(Instant.now().minusSeconds(7200));
        return OpsStore.views(store.list(c, CARTS, Criteria.where("converted").is(false).and("updatedAt").lt(cutoff), Sort.by(Sort.Direction.DESC, "updatedAt"), 500));
    }

    public String sitemap(String slug, String base) {
        Document s = storeBySlug(slug);
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        String root = base.replaceAll("[^A-Za-z0-9:/._-]", "") + "/shop/" + s.getString("slug");
        sb.append("<url><loc>").append(root).append("</loc></url>\n");
        for (Document p : store.mongo().find(Query.query(Criteria.where("storeId").is(s.getString("_id")).and("status").is("PUBLISHED")), Document.class, PAGES)) sb.append("<url><loc>").append(root).append("/page/").append(p.getString("slug")).append("</loc></url>\n");
        for (Document p : store.mongo().find(Query.query(Criteria.where("storeId").is(s.getString("_id")).and("status").is("ACTIVE")), Document.class, PRODUCTS)) sb.append("<url><loc>").append(root).append("/product/").append(p.getString("slug")).append("</loc></url>\n");
        return sb.append("</urlset>\n").toString();
    }

    // ───────────── orders (staff) ─────────────
    public List<Map<String, Object>> orders(OpsContext.Ctx c, String status, String channel) {
        c.requireManager();
        List<Criteria> all = new ArrayList<>(); if (status != null && !status.isBlank()) all.add(Criteria.where("status").is(status.toUpperCase(Locale.ROOT))); if (channel != null && !channel.isBlank()) all.add(Criteria.where("channel").is(channel.toUpperCase(Locale.ROOT)));
        return OpsStore.views(store.list(c, ORDERS, all.isEmpty() ? null : new Criteria().andOperator(all), Sort.by(Sort.Direction.DESC, "createdAt"), 500));
    }

    public Map<String, Object> recordPayment(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document o = store.get(c, ORDERS, id, "order");
        BigDecimal amt = num(b.get("amount"), "Amount", 2, false, true); String ref = text(b, "reference", 100, false);
        BigDecimal due = bd(o.get("total")).subtract(bd(o.get("paid")));
        if (amt.compareTo(due) > 0) throw OpsException.invalid("OVERPAYMENT", "That is more than the " + due.toPlainString() + " still owed.");
        boolean full = amt.compareTo(due) == 0;
        Update u = new Update().inc("paid", dec(amt)).set("paymentStatus", full ? "PAID" : "PARTIAL").push("payments", new Document("amount", dec(amt)).append("reference", ref).append("by", c.email()).append("at", new Date()));
        if (store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org()).and("status").nin("CANCELLED").and("paid").is(o.get("paid"))), u, ORDERS).getModifiedCount() != 1) throw OpsException.conflict("ALREADY_CHANGED", "That order changed, or is cancelled. Reload it.");
        store.audit(c, "commerce", "order", id, "PAYMENT_RECORDED", amt.toPlainString());
        return OpsStore.view(store.get(c, ORDERS, id, "order"));
    }

    /** Fulfilling takes the goods out of stock: the held stock is released and then issued. */
    public Map<String, Object> fulfil(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document o = store.get(c, ORDERS, id, "order");
        if (!"PLACED".equals(o.getString("status"))) throw OpsException.conflict("WRONG_STATE", "Only a new order can be fulfilled.");
        if (!store.claim(c, ORDERS, id, List.of("PLACED"), new Update().set("status", "FULFILLING"))) throw OpsException.conflict("ALREADY_CHANGED", "Someone else is fulfilling this order.");
        List<Document> done = new ArrayList<>();
        try {
            for (Document l : docs(o.get("lines"))) {
                if (l.getString("itemId") == null || o.getString("warehouseId") == null) continue;
                BigDecimal q = BigDecimal.valueOf(l.getInteger("quantity"));
                inventory.reserve(system(c.org()), l.getString("itemId"), o.getString("warehouseId"), q, true);
                try { inventory.issue(system(c.org()), l.getString("itemId"), o.getString("warehouseId"), q, o.getString("number"), "Online order"); }
                catch (RuntimeException e) { inventory.reserve(system(c.org()), l.getString("itemId"), o.getString("warehouseId"), q, false); throw e; }
                done.add(l);
            }
        } catch (RuntimeException e) {
            for (Document l : done) { try { inventory.receive(system(c.org()), l.getString("itemId"), o.getString("warehouseId"), BigDecimal.valueOf(l.getInteger("quantity")), BigDecimal.ZERO, o.getString("number"), "Fulfilment undone"); inventory.reserve(system(c.org()), l.getString("itemId"), o.getString("warehouseId"), BigDecimal.valueOf(l.getInteger("quantity")), false); } catch (RuntimeException ignored) { /* flagged below */ } }
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "PLACED").set("fulfilError", e.getMessage()), ORDERS);
            throw e;
        }
        store.claim(c, ORDERS, id, List.of("FULFILLING"), new Update().set("status", "FULFILLED").set("fulfilledAt", new Date()).set("carrier", text(b, "carrier", 60, false)).set("trackingNumber", text(b, "trackingNumber", 80, false)).set("stockIssued", true));
        store.audit(c, "commerce", "order", id, "FULFILLED", null);
        return OpsStore.view(store.get(c, ORDERS, id, "order"));
    }

    public Map<String, Object> setOrderStatus(OpsContext.Ctx c, String id, String to) {
        c.requireManager();
        Document o = store.get(c, ORDERS, id, "order");
        if (to.equals("CANCELLED")) {
            if (bd(o.get("paid")).signum() > 0 && bd(o.get("refunded")).compareTo(bd(o.get("paid"))) < 0) throw OpsException.conflict("REFUND_FIRST", "Refund what was paid before cancelling.");
            if (!store.claim(c, ORDERS, id, List.of("PLACED"), new Update().set("status", "CANCELLED"))) throw OpsException.conflict("WRONG_STATE", "Only a new order can be cancelled. For goods already sent, use a return.");
            for (Document l : docs(o.get("lines"))) if (l.getString("itemId") != null && o.getString("warehouseId") != null) { try { inventory.reserve(system(c.org()), l.getString("itemId"), o.getString("warehouseId"), BigDecimal.valueOf(l.getInteger("quantity")), true); } catch (RuntimeException ignored) { /* already released */ } }
            if (o.getString("couponId") != null) store.mongo().updateFirst(Query.query(Criteria.where("_id").is(o.getString("couponId")).and("used").gt(0)), new Update().inc("used", -1), COUPONS);
        } else if (to.equals("DELIVERED")) {
            if (!store.claim(c, ORDERS, id, List.of("FULFILLED"), new Update().set("status", "DELIVERED").set("deliveredAt", new Date()))) throw OpsException.conflict("WRONG_STATE", "Only a fulfilled order can be marked delivered.");
        } else throw OpsException.invalid("UNKNOWN_STATUS", "Use CANCELLED or DELIVERED.");
        store.audit(c, "commerce", "order", id, to, null);
        return OpsStore.view(store.get(c, ORDERS, id, "order"));
    }

    // ───────────── returns and refunds ─────────────
    public Map<String, Object> createReturn(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document o = store.get(c, ORDERS, id, "order");
        if (!Set.of("FULFILLED", "DELIVERED").contains(o.getString("status"))) throw OpsException.conflict("NOT_SENT", "Only goods that were sent can be returned.");
        List<Document> lines = new ArrayList<>(); BigDecimal value = BigDecimal.ZERO;
        for (Map<String, Object> r : maps(b.get("lines"))) {
            String vid = str(r.get("variantId")); int q = num(r.get("quantity"), "Quantity", 0, false, true).intValue();
            Document ol = docs(o.get("lines")).stream().filter(x -> x.getString("variantId").equals(vid)).findFirst().orElseThrow(() -> OpsException.invalid("NOT_IN_ORDER", "That item wasn't in the order."));
            int already = 0; for (Document rt : store.mongo().find(Query.query(Criteria.where("orderId").is(id).and("status").ne("REJECTED")), Document.class, RETURNS)) for (Document x : docs(rt.get("lines"))) if (x.getString("variantId").equals(vid)) already += x.getInteger("quantity");
            if (already + q > ol.getInteger("quantity")) throw OpsException.conflict("TOO_MANY", "Only " + (ol.getInteger("quantity") - already) + " of " + ol.getString("title") + " can still be returned.");
            BigDecimal each = bd(ol.get("lineTotal")).divide(BigDecimal.valueOf(ol.getInteger("quantity")), 4, RoundingMode.HALF_UP); // the discount is shared out across lines by value
            BigDecimal share = bd(o.get("subtotal")).signum() == 0 ? BigDecimal.ONE : bd(o.get("subtotal")).subtract(bd(o.get("discount"))).divide(bd(o.get("subtotal")), 6, RoundingMode.HALF_UP);
            BigDecimal lv = money(each.multiply(BigDecimal.valueOf(q)).multiply(share)); value = value.add(lv);
            lines.add(new Document("variantId", vid).append("title", ol.getString("title")).append("quantity", q).append("value", dec(lv)).append("itemId", ol.getString("itemId")));
        }
        if (lines.isEmpty()) throw OpsException.invalid("NO_LINES", "Choose what is coming back.");
        Document r = new Document("orderId", id).append("orderNumber", o.getString("number")).append("number", "RMA-" + String.format("%05d", store.next(c, "rma"))).append("lines", lines).append("value", dec(money(value))).append("reason", text(b, "reason", 300, true)).append("status", "REQUESTED").append("restock", !Boolean.FALSE.equals(b.get("restock")));
        store.insert(c, RETURNS, r);
        return OpsStore.view(r);
    }

    public List<Map<String, Object>> returns(OpsContext.Ctx c) { c.requireManager(); return OpsStore.views(store.list(c, RETURNS, null, Sort.by(Sort.Direction.DESC, "createdAt"), 500)); }

    public Map<String, Object> returnStep(OpsContext.Ctx c, String rid, String step, Map<String, Object> b) {
        c.requireManager();
        Document r = store.get(c, RETURNS, rid, "return");
        switch (step) {
            case "approve" -> { if (!store.claim(c, RETURNS, rid, List.of("REQUESTED"), new Update().set("status", "APPROVED").set("approvedBy", c.email()))) throw OpsException.conflict("WRONG_STATE", "That return can't be approved now."); }
            case "reject" -> { if (!store.claim(c, RETURNS, rid, List.of("REQUESTED"), new Update().set("status", "REJECTED").set("note", text(b, "note", 300, true)))) throw OpsException.conflict("WRONG_STATE", "That return can't be rejected now."); }
            case "receive" -> {
                if (!store.claim(c, RETURNS, rid, List.of("APPROVED"), new Update().set("status", "RECEIVED").set("receivedBy", c.email()))) throw OpsException.conflict("WRONG_STATE", "Approve the return first.");
                Document o = store.get(c, ORDERS, r.getString("orderId"), "order");
                if (Boolean.TRUE.equals(r.getBoolean("restock")) && o.getString("warehouseId") != null) for (Document l : docs(r.get("lines"))) if (l.getString("itemId") != null) inventory.receive(system(c.org()), l.getString("itemId"), o.getString("warehouseId"), BigDecimal.valueOf(l.getInteger("quantity")), unitCost(c, l.getString("itemId"), o.getString("warehouseId")), r.getString("number"), "Customer return");
            }
            case "refund" -> {
                BigDecimal amt = bd(r.get("value"));
                Document o = store.get(c, ORDERS, r.getString("orderId"), "order");
                BigDecimal room = bd(o.get("paid")).subtract(bd(o.get("refunded")));
                if (amt.compareTo(room) > 0) throw OpsException.conflict("REFUND_TOO_LARGE", "Only " + room.toPlainString() + " of this order is left to refund.");
                if (!store.claim(c, RETURNS, rid, List.of("RECEIVED"), new Update().set("status", "REFUNDED").set("refundedBy", c.email()).set("refundReference", text(b, "reference", 100, false)))) throw OpsException.conflict("WRONG_STATE", "Receive the goods before refunding.");
                if (store.mongo().updateFirst(Query.query(Criteria.where("_id").is(o.getString("_id")).and("refunded").is(o.get("refunded"))), new Update().inc("refunded", dec(amt)).set("paymentStatus", bd(o.get("refunded")).add(amt).compareTo(bd(o.get("paid"))) >= 0 ? "REFUNDED" : "PARTIAL_REFUND"), ORDERS).getModifiedCount() != 1) {
                    store.mongo().updateFirst(Query.query(Criteria.where("_id").is(rid)), new Update().set("status", "RECEIVED"), RETURNS); throw OpsException.conflict("ALREADY_CHANGED", "The order changed while refunding. Try again.");
                }
            }
            default -> throw OpsException.invalid("UNKNOWN_STEP", "Unknown step.");
        }
        store.audit(c, "commerce", "return", rid, step.toUpperCase(Locale.ROOT), null);
        return OpsStore.view(store.get(c, RETURNS, rid, "return"));
    }

    private BigDecimal unitCost(OpsContext.Ctx c, String itemId, String wh) {
        Document st = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("itemId").is(itemId).and("warehouseId").is(wh)), Document.class, "inv_stock");
        return st == null ? BigDecimal.ZERO : bd(st.get("avgCost"));
    }

    // ───────────── analytics ─────────────
    public Map<String, Object> analytics(OpsContext.Ctx c) {
        c.requireManager();
        Map<String, BigDecimal> byDay = new TreeMap<>(), byProduct = new TreeMap<>(), byChannel = new TreeMap<>(); BigDecimal revenue = BigDecimal.ZERO, refunds = BigDecimal.ZERO; int n = 0;
        for (Document o : store.list(c, ORDERS, Criteria.where("status").nin("CANCELLED"), null, 5000)) {
            n++; BigDecimal t = bd(o.get("total")); revenue = revenue.add(t); refunds = refunds.add(bd(o.get("refunded")));
            byDay.merge(((Date) o.get("createdAt")).toInstant().toString().substring(0, 10), t, BigDecimal::add); byChannel.merge(o.getString("channel"), t, BigDecimal::add);
            for (Document l : docs(o.get("lines"))) byProduct.merge(l.getString("title"), bd(l.get("lineTotal")), BigDecimal::add);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("orders", n); out.put("revenue", revenue); out.put("refunds", refunds); out.put("averageOrder", n == 0 ? BigDecimal.ZERO : revenue.divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP));
        out.put("byDay", byDay); out.put("byChannel", byChannel);
        out.put("topProducts", byProduct.entrySet().stream().sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed()).limit(10).collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b2) -> a, LinkedHashMap::new)));
        out.put("abandonedBaskets", abandonedCarts(c).size());
        return out;
    }
}
