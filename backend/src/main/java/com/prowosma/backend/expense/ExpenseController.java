package com.prowosma.backend.expense;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Expenses and travel under /api/expense. Any workspace member files their own; managers of the module approve and pay. */
@RestController
@RequestMapping("/api/expense")
public class ExpenseController {
    private final OpsContext context;
    private final ExpenseService svc;

    private final ExpenseReceipts receipts;

    public ExpenseController(OpsContext context, ExpenseService svc, ExpenseReceipts receipts) { this.context = context; this.svc = svc; this.receipts = receipts; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.EXPENSE); }
    private static String note(Map<String, Object> b) { return b == null || b.get("note") == null ? null : String.valueOf(b.get("note")); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/policy") public Map<String, Object> policy(Authentication a) { return svc.policy(ctx(a)); }
    @PutMapping("/policy") public Map<String, Object> savePolicy(Authentication a, @RequestBody Map<String, Object> b) { return svc.savePolicy(ctx(a), b); }

    @GetMapping("/claims") public List<Map<String, Object>> claims(Authentication a, @RequestParam(defaultValue = "mine") String scope, @RequestParam(required = false) String status) { return svc.claims(ctx(a), scope, status); }
    @PostMapping("/claims") public ResponseEntity<Map<String, Object>> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.createClaim(ctx(a), b)); }
    @GetMapping("/claims/{id}") public Map<String, Object> get(Authentication a, @PathVariable String id) { return svc.getClaim(ctx(a), id); }
    @PostMapping("/claims/{id}/lines") public Map<String, Object> addLine(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.addLine(ctx(a), id, b); }
    @DeleteMapping("/claims/{id}/lines/{lineId}") public Map<String, Object> removeLine(Authentication a, @PathVariable String id, @PathVariable String lineId) { return svc.removeLine(ctx(a), id, lineId); }
    @PostMapping("/claims/{id}/submit") public Map<String, Object> submit(Authentication a, @PathVariable String id) { return svc.submit(ctx(a), id); }
    @PostMapping("/claims/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id) { return svc.cancel(ctx(a), id); }
    @PostMapping("/claims/{id}/approve") public Map<String, Object> approve(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.decide(ctx(a), id, "APPROVE", note(b)); }
    @PostMapping("/claims/{id}/reject") public Map<String, Object> reject(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.decide(ctx(a), id, "REJECT", note(b)); }
    @PostMapping("/claims/{id}/return") public Map<String, Object> ret(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.decide(ctx(a), id, "RETURN", note(b)); }
    @PostMapping("/claims/{id}/paid") public Map<String, Object> paid(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.markPaid(ctx(a), id, b); }
    @PostMapping("/claims/{id}/post") public Map<String, Object> postToAccounting(Authentication a, @PathVariable String id) { return svc.postToAccounting(ctx(a), id); }
    @PostMapping("/claims/{id}/unpost") public Map<String, Object> unpost(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.unpostFromAccounting(ctx(a), id, b); }
    @GetMapping("/employee-payables") public List<Map<String, Object>> employeePayables(Authentication a) { return svc.employeePayables(ctx(a)); }
    @GetMapping(value = "/payable.csv", produces = MediaType.TEXT_PLAIN_VALUE) public void payable(Authentication a, jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException { response.setContentType("text/plain"); response.setCharacterEncoding("UTF-8"); java.io.Writer w = response.getWriter(); svc.payableCsv(ctx(a), w); w.flush(); }

    @PostMapping("/receipts/{fileId}/read") public Map<String, Object> readReceipt(Authentication a, @PathVariable String fileId) { return receipts.read(ctx(a), fileId); }
    @GetMapping("/advances") public List<Map<String, Object>> advances(Authentication a, @RequestParam(defaultValue = "mine") String scope) { return svc.advances(ctx(a), scope); }
    @PostMapping("/advances") public ResponseEntity<Map<String, Object>> requestAdvance(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.requestAdvance(ctx(a), b)); }
    @PostMapping("/advances/{id}/{step}") public Map<String, Object> advanceStep(Authentication a, @PathVariable String id, @PathVariable String step, @RequestBody(required = false) Map<String, Object> b) { return svc.advanceStep(ctx(a), id, step, b == null ? Map.of() : b); }
    @PostMapping("/advances/{id}/settle") public Map<String, Object> settle(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.settleAdvance(ctx(a), id, b); }

    @GetMapping("/budgets") public List<Map<String, Object>> budgets(Authentication a) { return svc.budgets(ctx(a)); }
    @PostMapping("/budgets") public ResponseEntity<Map<String, Object>> addBudget(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.saveBudget(ctx(a), b)); }
    @GetMapping("/trips") public List<Map<String, Object>> trips(Authentication a, @RequestParam(defaultValue = "mine") String scope) { return svc.trips(ctx(a), scope); }
    @PostMapping("/trips") public ResponseEntity<Map<String, Object>> requestTrip(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.requestTrip(ctx(a), b)); }
    @PostMapping("/trips/{id}/approve") public Map<String, Object> approveTrip(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.decideTrip(ctx(a), id, "APPROVED", b == null ? Map.of() : b); }
    @PostMapping("/trips/{id}/reject") public Map<String, Object> rejectTrip(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.decideTrip(ctx(a), id, "REJECTED", b == null ? Map.of() : b); }
    @PostMapping("/trips/{id}/booking") public Map<String, Object> bookTrip(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.recordBooking(ctx(a), id, b); }
    @PostMapping("/trips/{id}/complete") public Map<String, Object> completeTrip(Authentication a, @PathVariable String id) { return svc.completeTrip(ctx(a), id); }

    @PostMapping("/card-lines/import") public Map<String, Object> importCard(Authentication a, @RequestBody Map<String, Object> b) { return svc.importCard(ctx(a), String.valueOf(b.get("csv"))); }
    @GetMapping("/card-lines") public List<Map<String, Object>> cardLines(Authentication a, @RequestParam(required = false) String status) { return svc.cardLines(ctx(a), status); }
    @PostMapping("/card-lines/{id}") public Map<String, Object> matchCard(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.matchCard(ctx(a), id, b); }

    @GetMapping("/analytics") public Map<String, Object> analytics(Authentication a, @RequestParam(defaultValue = "") String from, @RequestParam(defaultValue = "") String to) { return svc.analytics(ctx(a), from, to); }
    @GetMapping("/billable") public List<Map<String, Object>> billable(Authentication a) { return svc.billable(ctx(a)); }
}
