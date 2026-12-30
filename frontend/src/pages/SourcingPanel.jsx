import { useCallback, useEffect, useState } from "react";
import { awardRfq, createRequisition, createRfq, getRequisitions, getRfqComparison, getRfqs, recordRfqQuote, requisitionAction } from "../api/ops";
import { useToast } from "../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Requisitions (asked for by anyone, decided by a different manager, checked against the published budget) and requests for quotation with a side-by-side comparison. Nothing is sent to a supplier. */
export default function SourcingPanel({ me: meIn, items: itemsIn, suppliers: suppliersIn, warehouses: warehousesIn }) {
  const me = meIn || {};
  const items = Array.isArray(itemsIn) ? itemsIn : [];
  const suppliers = Array.isArray(suppliersIn) ? suppliersIn : [];
  const warehouses = Array.isArray(warehousesIn) ? warehousesIn : [];
  const { show } = useToast();
  const [reqs, setReqs] = useState([]);
  const [rfqs, setRfqs] = useState([]);
  const [form, setForm] = useState({ title: "", currency: "INR", neededBy: "", itemId: "", quantity: "", estimatedPrice: "" });
  const [cmp, setCmp] = useState(null);
  const [quote, setQuote] = useState({ rfqId: "", supplierId: "", currency: "INR", validUntil: "", unitPrice: "", prices: {} });
  const [award, setAward] = useState({ warehouseId: "", reason: "" });
  const load = useCallback(async () => {
    try { const r = await getRequisitions(); setReqs(Array.isArray(r) ? r : []); } catch { setReqs([]); }
    if (me.manager) { try { const r = await getRfqs(); setRfqs(Array.isArray(r) ? r : []); } catch { setRfqs([]); } }
  }, [me.manager]);
  useEffect(() => { load(); }, [load]);
  const run = async (fn, ok) => { try { await fn(); show(ok, "success"); load(); return true; } catch (x) { show(errText(x, "That didn't work."), "error"); return false; } };
  const itemName = (id) => items.find((i) => i.id === id)?.name || id;
  const supName = (id) => suppliers.find((s) => s.id === id)?.name || id;
  return (
    <section aria-label="Requisitions and quotations">
      <h3>Requisitions</h3>
      <p className="muted">Ask for something to be bought. A different manager decides, after a check against the published budget for the month it is needed.</p>
      <form className="crm-panel acc-form-grid" aria-label="New requisition" onSubmit={async (e) => { e.preventDefault(); if (await run(() => createRequisition({ title: form.title, currency: form.currency, neededBy: form.neededBy, lines: [{ itemId: form.itemId, quantity: form.quantity, ...(form.estimatedPrice ? { estimatedPrice: form.estimatedPrice } : {}) }] }), "Requisition saved as a draft.")) setForm({ ...form, title: "", quantity: "", estimatedPrice: "" }); }}>
        <label>What for<input required maxLength={150} value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} /></label>
        <label>Currency<input required maxLength={3} value={form.currency} onChange={(e) => setForm({ ...form, currency: e.target.value })} /></label>
        <label>Needed by<input type="date" required value={form.neededBy} onChange={(e) => setForm({ ...form, neededBy: e.target.value })} /></label>
        <label>Item<select required value={form.itemId} onChange={(e) => setForm({ ...form, itemId: e.target.value })}><option value="">Choose…</option>{items.filter((i) => i.kind === "GOODS").map((i) => <option key={i.id} value={i.id}>{i.sku} {i.name}</option>)}</select></label>
        <label>Quantity<input required inputMode="decimal" value={form.quantity} onChange={(e) => setForm({ ...form, quantity: e.target.value })} /></label>
        <label>Estimated unit price<input inputMode="decimal" value={form.estimatedPrice} onChange={(e) => setForm({ ...form, estimatedPrice: e.target.value })} /></label>
        <button className="btn" type="submit">Save draft</button>
      </form>
      {reqs.length > 0 && <table className="crm-table" aria-label="Requisitions"><thead><tr><th>Number</th><th>For</th><th>Needed</th><th className="acc-num">Estimate</th><th>Budget</th><th>Status</th><th /></tr></thead><tbody>{reqs.map((r) => <tr key={r.id}>
        <td>{r.number}</td><td>{r.title}</td><td>{r.neededBy}</td><td className="acc-num">{r.estimatedTotal}</td>
        <td>{r.budgetCheck ? `${r.budgetCheck.status}${r.budgetCheck.remaining != null ? `, ${r.budgetCheck.remaining} left` : ""}` : ""}</td><td>{r.status}</td>
        <td>
          {r.status === "DRAFT" && <button className="btn" type="button" onClick={() => run(() => requisitionAction(r.id, "submit"), "Sent for a decision.")}>Submit</button>}
          {r.status === "PENDING" && me.manager && <><button className="btn" type="button" onClick={() => { const note = r.budgetCheck?.status === "OVER" ? window.prompt("This is over the budget left. Why approve it?") : ""; if (r.budgetCheck?.status === "OVER" && !note) return; run(() => requisitionAction(r.id, "approve", note ? { note } : {}), "Approved."); }}>Approve</button> <button className="btn" type="button" onClick={() => { const note = window.prompt("Why is it rejected?"); if (note) run(() => requisitionAction(r.id, "reject", { note }), "Rejected."); }}>Reject</button></>}
          {["DRAFT", "PENDING", "APPROVED"].includes(r.status) && <button className="btn" type="button" onClick={() => run(() => requisitionAction(r.id, "cancel"), "Cancelled.")}>Cancel</button>}
          {r.status === "APPROVED" && me.manager && <button className="btn" type="button" onClick={() => { const ids = suppliers.filter((s) => s.status === "APPROVED").map((s) => s.id); run(() => createRfq({ title: r.title, requisitionId: r.id, supplierIds: ids }), "Request for quotation opened with every approved supplier."); }}>Ask suppliers for quotes</button>}
        </td></tr>)}</tbody></table>}
      {me.manager && rfqs.length > 0 && <>
        <h3>Requests for quotation</h3>
        <table className="crm-table" aria-label="Requests for quotation"><thead><tr><th>Number</th><th>Title</th><th>Suppliers</th><th>Status</th><th /></tr></thead><tbody>{rfqs.map((q) => <tr key={q.id}><td>{q.number}</td><td>{q.title}</td><td>{(q.supplierIds || []).map(supName).join(", ")}</td><td>{q.status}{q.orderNumber ? ` → ${q.orderNumber}` : ""}</td>
          <td><button className="btn" type="button" onClick={async () => { try { setCmp(await getRfqComparison(q.id)); setQuote({ ...quote, rfqId: q.id }); } catch (x) { show(errText(x, "Couldn't load the comparison."), "error"); } }}>Compare</button></td></tr>)}</tbody></table>
      </>}
      {cmp && <div className="crm-panel" aria-label="Quote comparison">
        <h4>{cmp.number}</h4><p className="muted">{cmp.note}</p>
        {cmp.quotes.length > 0 && <table className="crm-table"><thead><tr><th>Supplier</th><th>Total</th><th>Valid until</th><th>Lead days</th><th /></tr></thead><tbody>{cmp.quotes.map((r) => <tr key={r.supplierId}><td>{supName(r.supplierId)}{r.lowest ? " (lowest)" : ""}</td><td>{r.complete ? `${r.total} ${r.currency}` : "Doesn't cover every line"}</td><td>{r.validUntil}{r.expired ? " (expired)" : ""}</td><td>{r.leadDays ?? ""}</td>
          <td>{cmp.status === "OPEN" && <button className="btn" type="button" onClick={() => run(() => awardRfq(cmp.rfqId, { supplierId: r.supplierId, warehouseId: award.warehouseId, ...(award.reason ? { reason: award.reason } : {}) }), "Awarded. A draft purchase order was made.")}>Award</button>}</td></tr>)}</tbody></table>}
        {cmp.status === "OPEN" && <>
          <label>Deliver to<select value={award.warehouseId} onChange={(e) => setAward({ ...award, warehouseId: e.target.value })}><option value="">Choose…</option>{warehouses.filter((w) => w.active).map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}</select></label>
          <label>Why not the lowest (if it isn't)<input maxLength={300} value={award.reason} onChange={(e) => setAward({ ...award, reason: e.target.value })} /></label>
          <form className="acc-form-grid" aria-label="Record a quote" onSubmit={async (e) => { e.preventDefault(); const rfq = rfqs.find((x) => x.id === quote.rfqId); const first = rfq?.lines?.[0]; if (!first) return; if (await run(() => recordRfqQuote(quote.rfqId, { supplierId: quote.supplierId, currency: quote.currency, validUntil: quote.validUntil, lines: rfq.lines.map((l) => ({ itemId: l.itemId, unitPrice: quote.prices[l.itemId] || quote.unitPrice })) }), "Quote recorded.")) setCmp(await getRfqComparison(quote.rfqId)); }}>
            <label>Supplier<select required value={quote.supplierId} onChange={(e) => setQuote({ ...quote, supplierId: e.target.value })}><option value="">Choose…</option>{(rfqs.find((x) => x.id === quote.rfqId)?.supplierIds || []).map((id) => <option key={id} value={id}>{supName(id)}</option>)}</select></label>
            <label>Currency<input required maxLength={3} value={quote.currency} onChange={(e) => setQuote({ ...quote, currency: e.target.value })} /></label>
            <label>Valid until<input type="date" required value={quote.validUntil} onChange={(e) => setQuote({ ...quote, validUntil: e.target.value })} /></label>
            {(rfqs.find((x) => x.id === quote.rfqId)?.lines || []).map((l) => <label key={l.itemId}>Unit price: {l.name || l.itemId}<input required inputMode="decimal" value={quote.prices[l.itemId] || ""} onChange={(e) => setQuote({ ...quote, prices: { ...quote.prices, [l.itemId]: e.target.value } })} /></label>)}
            <button className="btn" type="submit">Record quote</button>
          </form>
          <p className="muted">Each line has its own price.</p>
        </>}
      </div>}
    </section>
  );
}
