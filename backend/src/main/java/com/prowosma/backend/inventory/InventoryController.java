package com.prowosma.backend.inventory;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Inventory under /api/inventory. */
@RestController
@RequestMapping("/api/inventory")
public class InventoryController {
    private final OpsContext context;
    private final InventoryService inv;
    private final InvPosting posting;

    public InventoryController(OpsContext context, InventoryService inv, InvPosting posting) { this.context = context; this.inv = inv; this.posting = posting; }

    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.INVENTORY); }
    private static String s(Map<String, Object> b, String k) { return b.get(k) == null ? null : String.valueOf(b.get(k)); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { OpsContext.Ctx c = ctx(a); return Map.of("manager", c.manager()); }
    @GetMapping("/items") public List<Map<String, Object>> items(Authentication a, @RequestParam(required = false) String q, @RequestParam(defaultValue = "false") boolean includeInactive) { return inv.items(ctx(a), q, includeInactive); }
    @PostMapping("/items") public ResponseEntity<Map<String, Object>> addItem(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(inv.saveItem(ctx(a), null, b)); }
    @PutMapping("/items/{id}") public Map<String, Object> editItem(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return inv.saveItem(ctx(a), id, b); }
    @GetMapping("/warehouses") public List<Map<String, Object>> warehouses(Authentication a) { return inv.warehouses(ctx(a)); }
    @PostMapping("/warehouses") public ResponseEntity<Map<String, Object>> addWarehouse(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(inv.saveWarehouse(ctx(a), null, b)); }
    @PutMapping("/warehouses/{id}") public Map<String, Object> editWarehouse(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return inv.saveWarehouse(ctx(a), id, b); }

    @GetMapping("/stock") public List<Map<String, Object>> stock(Authentication a, @RequestParam(required = false) String itemId, @RequestParam(required = false) String warehouseId) { return inv.stock(ctx(a), itemId, warehouseId); }
    @GetMapping("/movements") public List<Map<String, Object>> movements(Authentication a, @RequestParam(required = false) String itemId, @RequestParam(defaultValue = "100") int limit) { return inv.movements(ctx(a), itemId, limit); }
    @GetMapping("/overview") public Map<String, Object> overview(Authentication a, @RequestParam(defaultValue = "90") int deadDays) { return inv.overview(ctx(a), deadDays); }

    @PostMapping("/receive") public Map<String, Object> receive(Authentication a, @RequestBody Map<String, Object> b) { return inv.receive(ctx(a), s(b, "itemId"), s(b, "warehouseId"), InventoryService.qty(b.get("quantity"), "The quantity", false), InventoryService.cost(b.get("unitCost"), "The unit cost"), b.get("landedCost") == null || String.valueOf(b.get("landedCost")).isBlank() ? null : InventoryService.cost(b.get("landedCost"), "The landed cost"), lots(b), s(b, "reference"), s(b, "note")); }
    @PostMapping("/issue") public Map<String, Object> issue(Authentication a, @RequestBody Map<String, Object> b) { return inv.issue(ctx(a), s(b, "itemId"), s(b, "warehouseId"), InventoryService.qty(b.get("quantity"), "The quantity", false), lots(b), s(b, "reference"), s(b, "note")); }
    @PostMapping("/count") public Map<String, Object> count(Authentication a, @RequestBody Map<String, Object> b) { return inv.count(ctx(a), s(b, "itemId"), s(b, "warehouseId"), InventoryService.qty(b.get("counted"), "The counted quantity", true), b.get("lotNo") == null ? null : s(b, "lotNo"), s(b, "reason")); }
    @PostMapping("/transfer") public Map<String, Object> transfer(Authentication a, @RequestBody Map<String, Object> b) { return inv.transfer(ctx(a), s(b, "itemId"), s(b, "fromWarehouseId"), s(b, "toWarehouseId"), InventoryService.qty(b.get("quantity"), "The quantity", false), lots(b), s(b, "note")); }
    @GetMapping("/lots") public List<Map<String, Object>> lots(Authentication a, @RequestParam(required = false) String itemId, @RequestParam(required = false) String warehouseId, @RequestParam(required = false) Integer expiringWithinDays) { return inv.lots(ctx(a), itemId, warehouseId, expiringWithinDays); }
    @PostMapping("/reserve") public Map<String, Object> reserve(Authentication a, @RequestBody Map<String, Object> b) { return inv.reserve(ctx(a), s(b, "itemId"), s(b, "warehouseId"), InventoryService.qty(b.get("quantity"), "The quantity", false), false); }
    @PostMapping("/release") public Map<String, Object> release(Authentication a, @RequestBody Map<String, Object> b) { return inv.reserve(ctx(a), s(b, "itemId"), s(b, "warehouseId"), InventoryService.qty(b.get("quantity"), "The quantity", false), true); }

    @GetMapping("/posting/accounts") public Map<String, Object> postingAccounts(Authentication a) { return posting.accounts(ctx(a)); }
    @PutMapping("/posting/accounts") public Map<String, Object> savePostingAccounts(Authentication a, @RequestBody Map<String, Object> b) { return posting.saveAccounts(ctx(a), b); }
    @GetMapping("/posting/stock-accounts") public Map<String, Object> stockAccounts(Authentication a) { return posting.stockAccounts(ctx(a)); }
    @PutMapping("/posting/stock-accounts") public Map<String, Object> saveStockAccounts(Authentication a, @RequestBody Map<String, Object> b) { return posting.saveStockAccounts(ctx(a), b); }
    @PostMapping("/posting/reverse") public Map<String, Object> reversePosting(Authentication a, @RequestBody Map<String, Object> b) { return posting.reverse(ctx(a), s(b, "month"), s(b, "date"), s(b, "reason")); }
    @GetMapping("/posting") public List<Map<String, Object>> postingHistory(Authentication a) { return posting.history(ctx(a)); }
    @PostMapping("/posting/run") public Map<String, Object> runPosting(Authentication a, @RequestBody Map<String, Object> b) { return posting.post(ctx(a), s(b, "month")); }

    @SuppressWarnings("unchecked")
    private static InventoryService.Lots lots(Map<String, Object> b) {
        List<String> serials = new java.util.ArrayList<>();
        if (b.get("serials") != null) { if (!(b.get("serials") instanceof List<?> l)) throw com.prowosma.backend.ops.OpsException.invalid("INVALID_SERIALS", "Serial numbers are a list."); for (Object o : l) serials.add(String.valueOf(o).trim()); }
        String lot = b.get("lotNo") == null || String.valueOf(b.get("lotNo")).isBlank() ? null : String.valueOf(b.get("lotNo")).trim();
        String exp = b.get("expiryDate") == null || String.valueOf(b.get("expiryDate")).isBlank() ? null : String.valueOf(b.get("expiryDate")).trim();
        return new InventoryService.Lots(lot, exp, serials, Boolean.parseBoolean(String.valueOf(b.get("allowExpired"))));
    }
}
