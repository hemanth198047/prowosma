package com.prowosma.backend.mfg;

import com.prowosma.backend.accounting.app.AccContext;
import com.prowosma.backend.accounting.app.AccJournals;
import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.accounting.core.JournalRules;
import com.prowosma.backend.inventory.InvPosting;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneOffset;
import java.util.*;

/**
 * MFG-010: books the conversion cost of a COMPLETED production order (labour, machine time, overhead, subcontracting and other costs) as
 * Dr work in progress / Cr production costs applied, once per order. Materials and finished goods are posted by the monthly stock posting,
 * which routes production movements through the same work-in-progress account, so WIP ends at the order's total cost less the finished goods value
 * (only the rounding of the unit cost is left).
 */
@Service
public class MfgPosting {
    private final OpsStore store;
    private final InvPosting inv;
    private final AccContext accCtx;
    private final AccJournals journals;

    public MfgPosting(OpsStore store, InvPosting inv, AccContext accCtx, AccJournals journals) { this.store = store; this.inv = inv; this.accCtx = accCtx; this.journals = journals; }

    private static BigDecimal bd(Object o) { return o == null ? BigDecimal.ZERO : o instanceof org.bson.types.Decimal128 d ? d.bigDecimalValue() : new BigDecimal(String.valueOf(o)); }

    public Map<String, Object> postConversion(OpsContext.Ctx c, String orderId) {
        c.requireManager();
        Document d = store.get(c, MfgService.MOS, orderId, "production order");
        if (!"DONE".equals(d.getString("status"))) throw OpsException.conflict("NOT_COMPLETED", "Only a completed order can be posted.");
        if (d.getString("postedEntryId") != null) return Map.of("posted", false, "alreadyPosted", true, "entryId", d.getString("postedEntryId"));
        Map<String, Object> acc = inv.accounts(c);
        String wip = (String) acc.get("wipAccountId"), conv = (String) acc.get("conversionAccountId");
        if (wip == null || conv == null) throw OpsException.conflict("ACCOUNTS_MISSING", "Choose the work-in-progress and production costs applied accounts first.");
        Document cost = (Document) d.get("finalCost");
        if (cost == null) throw OpsException.conflict("NO_COST", "This order has no final cost recorded.");
        BigDecimal amount = bd(cost.get("labor")).add(bd(cost.get("machine"))).add(bd(cost.get("overhead"))).add(bd(cost.get("subcontract"))).add(bd(cost.get("other"))).setScale(2, RoundingMode.HALF_UP);
        if (amount.signum() <= 0) throw OpsException.conflict("NOTHING_TO_POST", "This order has no labour, machine, overhead or other cost to post.");
        Date done = d.getDate("completedAt");
        String date = (done == null ? new Date() : done).toInstant().atZone(ZoneOffset.UTC).toLocalDate().toString();
        String label = "Production " + d.getString("number") + " conversion cost";
        try {
            var e = journals.postSystem(accCtx.of(c.email()), "MANUFACTURING", date, label, d.getString("number"), "mfg-post:" + c.org() + ":" + orderId,
                    List.of(new JournalRules.LineIn(wip, amount, BigDecimal.ZERO, label), new JournalRules.LineIn(conv, BigDecimal.ZERO, amount, label)));
            d.put("postedEntryId", e.getId()); d.put("postedEntryLabel", e.getLabel()); d.put("postedBy", c.email()); d.put("postedAt", new Date());
            store.save(MfgService.MOS, d);
            store.audit(c, "manufacturing", "order", orderId, "POSTED", amount.toPlainString());
            return Map.of("posted", true, "alreadyPosted", false, "entryId", e.getId(), "amount", amount);
        } catch (AccException ex) {
            throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage());
        }
    }
}
