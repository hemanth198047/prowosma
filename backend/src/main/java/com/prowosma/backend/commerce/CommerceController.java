package com.prowosma.backend.commerce;

import com.prowosma.backend.ops.OpsContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Shop and point of sale. Staff routes are under /api/commerce; the public storefront is under /api/public/shop/{slug}. */
@RestController
public class CommerceController {
    private final OpsContext context;
    private final ShopService shop;
    private final PosService pos;
    private final ShopAccounts accounts;
    private final ShopCardPayments cards;
    private final ShopPosting posting;

    public CommerceController(OpsContext context, ShopService shop, PosService pos, ShopAccounts accounts, ShopCardPayments cards, ShopPosting posting) { this.context = context; this.shop = shop; this.pos = pos; this.accounts = accounts; this.cards = cards; this.posting = posting; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.COMMERCE); }
    private static String note(Map<String, Object> b) { return b == null ? null : (b.get("note") == null ? null : String.valueOf(b.get("note"))); }

    @GetMapping("/api/commerce/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/api/commerce/stores") public List<Map<String, Object>> stores(Authentication a) { return shop.stores(ctx(a)); }
    @PostMapping("/api/commerce/stores") public ResponseEntity<Map<String, Object>> addStore(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(shop.saveStore(ctx(a), null, b)); }
    @PutMapping("/api/commerce/stores/{id}") public Map<String, Object> editStore(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return shop.saveStore(ctx(a), id, b); }
    @GetMapping("/api/commerce/products") public List<Map<String, Object>> products(Authentication a, @RequestParam(required = false) String storeId) { return shop.products(ctx(a), storeId); }
    @PostMapping("/api/commerce/products") public ResponseEntity<Map<String, Object>> addProduct(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(shop.saveProduct(ctx(a), null, b)); }
    @PutMapping("/api/commerce/products/{id}") public Map<String, Object> editProduct(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return shop.saveProduct(ctx(a), id, b); }
    @GetMapping("/api/commerce/pages") public List<Map<String, Object>> pages(Authentication a, @RequestParam(required = false) String storeId) { return shop.pages(ctx(a), storeId); }
    @PostMapping("/api/commerce/pages") public ResponseEntity<Map<String, Object>> addPage(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(shop.savePage(ctx(a), null, b)); }
    @PutMapping("/api/commerce/pages/{id}") public Map<String, Object> editPage(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return shop.savePage(ctx(a), id, b); }
    @GetMapping("/api/commerce/coupons") public List<Map<String, Object>> coupons(Authentication a) { return shop.coupons(ctx(a)); }
    @PostMapping("/api/commerce/coupons") public ResponseEntity<Map<String, Object>> addCoupon(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(shop.saveCoupon(ctx(a), null, b)); }
    @PutMapping("/api/commerce/coupons/{id}") public Map<String, Object> editCoupon(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return shop.saveCoupon(ctx(a), id, b); }
    @GetMapping("/api/commerce/orders") public List<Map<String, Object>> orders(Authentication a, @RequestParam(required = false) String status, @RequestParam(required = false) String channel) { return shop.orders(ctx(a), status, channel); }
    @PostMapping("/api/commerce/orders/{id}/payment") public Map<String, Object> pay(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return shop.recordPayment(ctx(a), id, b); }
    @PostMapping("/api/commerce/orders/{id}/fulfil") public Map<String, Object> fulfil(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return shop.fulfil(ctx(a), id, b == null ? Map.of() : b); }
    @PostMapping("/api/commerce/orders/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id) { return shop.setOrderStatus(ctx(a), id, "CANCELLED"); }
    @PostMapping("/api/commerce/orders/{id}/delivered") public Map<String, Object> delivered(Authentication a, @PathVariable String id) { return shop.setOrderStatus(ctx(a), id, "DELIVERED"); }
    @PostMapping("/api/commerce/orders/{id}/returns") public ResponseEntity<Map<String, Object>> newReturn(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(shop.createReturn(ctx(a), id, b)); }
    @GetMapping("/api/commerce/returns") public List<Map<String, Object>> returns(Authentication a) { return shop.returns(ctx(a)); }
    @PostMapping("/api/commerce/returns/{rid}/{step}") public Map<String, Object> returnStep(Authentication a, @PathVariable String rid, @PathVariable String step, @RequestBody(required = false) Map<String, Object> b) { return shop.returnStep(ctx(a), rid, step, b == null ? Map.of() : b); }
    @GetMapping("/api/commerce/abandoned-carts") public List<Map<String, Object>> carts(Authentication a) { return shop.abandonedCarts(ctx(a)); }
    @GetMapping("/api/commerce/analytics") public Map<String, Object> analytics(Authentication a) { return shop.analytics(ctx(a)); }

    // point of sale
    @GetMapping("/api/commerce/pos/registers") public List<Map<String, Object>> registers(Authentication a) { return pos.registers(ctx(a)); }
    @PostMapping("/api/commerce/pos/registers") public ResponseEntity<Map<String, Object>> addRegister(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pos.saveRegister(ctx(a), null, b)); }
    @PostMapping("/api/commerce/pos/registers/{id}/open") public Map<String, Object> openShift(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pos.openShift(ctx(a), id, b); }
    @GetMapping("/api/commerce/pos/shifts") public List<Map<String, Object>> shifts(Authentication a) { return pos.shifts(ctx(a)); }
    @GetMapping("/api/commerce/pos/shifts/{id}") public Map<String, Object> shift(Authentication a, @PathVariable String id) { return pos.shiftReport(ctx(a), id); }
    @PostMapping("/api/commerce/pos/shifts/{id}/cash") public Map<String, Object> cash(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pos.cashMovement(ctx(a), id, b); }
    @PostMapping("/api/commerce/pos/shifts/{id}/close") public Map<String, Object> closeShift(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pos.closeShift(ctx(a), id, b); }
    @GetMapping("/api/commerce/pos/lookup") public List<Map<String, Object>> lookup(Authentication a, @RequestParam String registerId, @RequestParam String q) { return pos.lookup(ctx(a), registerId, q); }
    @PostMapping("/api/commerce/pos/sales") public Map<String, Object> sale(Authentication a, @RequestBody Map<String, Object> b) { return pos.sale(ctx(a), b); }
    @GetMapping("/api/commerce/pos/sales") public List<Map<String, Object>> sales(Authentication a, @RequestParam(required = false) String sessionId, @RequestParam(defaultValue = "false") boolean review) { return pos.sales(ctx(a), sessionId, review); }
    @PostMapping("/api/commerce/pos/sales/{id}/return") public Map<String, Object> returnSale(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pos.returnSale(ctx(a), id, b); }
    @GetMapping("/api/commerce/pos/sales/{id}/receipt") public Map<String, Object> receipt(Authentication a, @PathVariable String id) { return pos.receipt(ctx(a), id); }
    @PostMapping("/api/commerce/pos/giftcards") public Map<String, Object> issueGift(Authentication a, @RequestBody Map<String, Object> b) { return pos.issueGiftCard(ctx(a), b); }
    @PostMapping("/api/commerce/pos/giftcards/balance") public Map<String, Object> giftBalance(Authentication a, @RequestBody Map<String, Object> b) { return pos.giftCardBalance(ctx(a), String.valueOf(b.get("code"))); }
    @GetMapping("/api/commerce/pos/customer") public Map<String, Object> customer(Authentication a, @RequestParam String email) { return pos.customer(ctx(a), email); }

    // public storefront: no sign-in
    @GetMapping("/api/public/shop/{slug}") public Map<String, Object> publicStore(@PathVariable String slug) { return shop.publicStore(slug); }
    @GetMapping("/api/public/shop/{slug}/page/{page}") public Map<String, Object> publicPage(@PathVariable String slug, @PathVariable String page) { return shop.publicPage(slug, page); }
    @GetMapping("/api/public/shop/{slug}/products") public List<Map<String, Object>> publicProducts(@PathVariable String slug, @RequestParam(required = false) String q, @RequestParam(required = false) String category) { return shop.publicProducts(slug, q, category); }
    @GetMapping("/api/public/shop/{slug}/product/{product}") public Map<String, Object> publicProduct(@PathVariable String slug, @PathVariable String product) { return shop.publicProduct(slug, product); }
    @PostMapping("/api/public/shop/{slug}/quote") public Map<String, Object> quote(@PathVariable String slug, @RequestBody Map<String, Object> b) { return shop.quote(slug, b); }
    @PostMapping("/api/public/shop/{slug}/checkout") public Map<String, Object> checkout(@PathVariable String slug, @RequestBody Map<String, Object> b) { return shop.checkout(slug, b); }
    @PostMapping("/api/public/shop/{slug}/cart") public Map<String, Object> cart(@PathVariable String slug, @RequestBody Map<String, Object> b) { return shop.saveCart(slug, b); }
    @PostMapping("/api/public/shop/{slug}/track") public Map<String, Object> track(@PathVariable String slug, @RequestBody Map<String, Object> b) { return shop.track(slug, String.valueOf(b.get("number")), String.valueOf(b.get("email")), String.valueOf(b.get("code"))); }
    @GetMapping(value = "/api/public/shop/{slug}/sitemap.xml", produces = MediaType.APPLICATION_XML_VALUE) public String sitemap(@PathVariable String slug, HttpServletRequest req) { return shop.sitemap(slug, req.getScheme() + "://" + req.getServerName()); }

    // card payments, posting, printing
    @PutMapping("/api/commerce/stores/{id}/card-gateway") public Map<String, Object> cardGateway(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return cards.setCardGateway(ctx(a), id, String.valueOf(b.get("gateway"))); }
    @PostMapping("/api/commerce/orders/expire-unpaid") public Map<String, Object> expire(Authentication a, @RequestBody Map<String, Object> b) { return cards.expireUnpaid(ctx(a), Integer.parseInt(String.valueOf(b.getOrDefault("minutes", 60)))); }
    @PostMapping("/api/commerce/orders/{id}/draft-sales-invoice") public Map<String, Object> draftInvoice(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return posting.draftInvoice(ctx(a), id, b); }
    @PostMapping("/api/commerce/orders/{id}/to-crm") public Map<String, Object> toCrm(Authentication a, @PathVariable String id) { return posting.toCrm(ctx(a), id); }
    @GetMapping(value = "/api/commerce/pos/sales/{id}/receipt.escpos", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE) public byte[] escpos(Authentication a, @PathVariable String id) { return pos.receiptBytes(ctx(a), id); }

    // public shopper accounts
    private static final String SES = "X-Shop-Session";
    @PostMapping("/api/public/shop/{slug}/pay") public Map<String, Object> payOrder(@PathVariable String slug, @RequestBody Map<String, Object> b) { return cards.pay(slug, b); }
    @PostMapping("/api/public/shop/{slug}/account/register") public Map<String, Object> register(@PathVariable String slug, @RequestBody Map<String, Object> b) { return accounts.register(slug, b); }
    @PostMapping("/api/public/shop/{slug}/account/login") public Map<String, Object> login(@PathVariable String slug, @RequestBody Map<String, Object> b) { return accounts.login(slug, b); }
    @PostMapping("/api/public/shop/{slug}/account/logout") public Map<String, Object> logout(@PathVariable String slug, @RequestHeader(value = SES, required = false) String t) { return accounts.logout(slug, t); }
    @GetMapping("/api/public/shop/{slug}/account") public Map<String, Object> me(@PathVariable String slug, @RequestHeader(value = SES, required = false) String t) { return accounts.me(slug, t); }
    @PutMapping("/api/public/shop/{slug}/account") public Map<String, Object> updateMe(@PathVariable String slug, @RequestHeader(value = SES, required = false) String t, @RequestBody Map<String, Object> b) { return accounts.update(slug, t, b); }
    @GetMapping("/api/public/shop/{slug}/account/orders") public List<Map<String, Object>> myOrders(@PathVariable String slug, @RequestHeader(value = SES, required = false) String t) { return accounts.orders(slug, t); }
    @PostMapping("/api/public/shop/{slug}/account/wishlist/{productId}") public Map<String, Object> wishAdd(@PathVariable String slug, @PathVariable String productId, @RequestHeader(value = SES, required = false) String t) { return accounts.wishlist(slug, t, productId, true); }
    @DeleteMapping("/api/public/shop/{slug}/account/wishlist/{productId}") public Map<String, Object> wishRemove(@PathVariable String slug, @PathVariable String productId, @RequestHeader(value = SES, required = false) String t) { return accounts.wishlist(slug, t, productId, false); }
    @PostMapping("/api/public/shop/{slug}/account/forgot") public Map<String, Object> forgot(@PathVariable String slug, @RequestBody Map<String, Object> b) { return accounts.forgot(slug, String.valueOf(b.get("email"))); }
    @PostMapping("/api/public/shop/{slug}/account/reset") public Map<String, Object> resetPw(@PathVariable String slug, @RequestBody Map<String, Object> b) { return accounts.reset(slug, String.valueOf(b.get("token")), String.valueOf(b.get("password"))); }
    @PutMapping("/api/commerce/pos/registers/{id}/terminal") public Map<String, Object> terminal(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pos.saveRegister(ctx(a), id, Map.of("name", pos.registerName(ctx(a), id), "terminal", b.get("terminal"))); }
}
