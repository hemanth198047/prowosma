import { useCallback, useEffect, useState } from "react";
import { closeOrderShort, createPurchaseOrder, getInvItems, getInvWarehouses, getPurchaseOrders, getSupplierPerformance, getSuppliers, poAction, prcMe, saveSupplier } from "../api/ops";
import PageHeader from "../components/PageHeader";
import OrderBilling from "./OrderBilling";
import SourcingPanel from "./SourcingPanel";
import { BudgetPanel, PortalPanel } from "../components/ProcurementBudgets";
import { useToast } from "../components/ToastContext";
import "../styles/pages/crm.css";
import "../styles/pages/accounting.css";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Suppliers and purchase orders: prepare, a different manager approves, receive goods into inventory. */
export default function ProcurementPage() {
  const { show } = useToast();
  const [state, setState] = useState({ loading: true });
  const [sup, setSup] = useState({ code: "", name: "", email: "", paymentTerms: "" });
  const [po, setPo] = useState({ supplierId: "", warehouseId: "", currency: "INR", expectedDate: "", department: "", costCentre: "", project: "", itemId: "", quantity: "", unitPrice: "" });
  const [lines, setLines] = useState([]);
  const [recv, setRecv] = useState({});
  const load = useCallback(async () => {
    try {
      const [me, suppliers, orders, items, warehouses, perf] = await Promise.all([prcMe(), getSuppliers(), getPurchaseOrders(), getInvItems(), getInvWarehouses(), getSupplierPerformance()]);
      setState({ me, suppliers, orders, items, warehouses, perf });
    } catch (e) { setState({ error: e?.response?.status === 404 ? "off" : "failed" }); }
  }, []);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { await fn(); show(ok, "success"); load(); return true; } catch (x) { show(errText(x, "That didn't work."), "error"); return false; } }

  if (state.loading) return <div className="crm-page" role="status">Loading…</div>;
  if (state.error === "off") return <div className="crm-page"><div className="empty-state"><h2>Procurement isn't turned on</h2><p>An admin can turn it on under Admin Centre → Feature flags (procurement).</p></div></div>;
  if (state.error) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load procurement.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  const { me, suppliers, orders, items, warehouses, perf } = state;
  const sname = (id) => suppliers.find((s) => s.id === id)?.name || id;
  const iname = (id) => items.find((i) => i.id === id)?.name || id;
  return (
    <div className="acc-page">
      <PageHeader title="Procurement" description="Suppliers and purchase orders. Receiving goods adds stock to inventory at the order price. Supplier bills, the three-way match, tolerance and recording payments are under each received order. Requisitions, bidding and supplier portals aren't built." />
      {me.manager && <>
        <form className="crm-panel acc-form-grid" aria-label="New supplier" onSubmit={async (e) => { e.preventDefault(); if (await run(() => saveSupplier(null, sup), "Supplier added. Approve it before ordering.")) setSup({ code: "", name: "", email: "", paymentTerms: "" }); }}>
          <label>Code<input required value={sup.code} onChange={(e) => setSup({ ...sup, code: e.target.value })} /></label>
          <label>Name<input required maxLength={150} value={sup.name} onChange={(e) => setSup({ ...sup, name: e.target.value })} /></label>
          <label>Email<input type="email" value={sup.email} onChange={(e) => setSup({ ...sup, email: e.target.value })} /></label>
          <label>Payment terms<input maxLength={100} value={sup.paymentTerms} onChange={(e) => setSup({ ...sup, paymentTerms: e.target.value })} /></label>
          <button className="btn" type="submit">Add supplier</button>
        </form>
        <form className="crm-panel acc-form-grid" aria-label="New purchase order" onSubmit={async (e) => {
          e.preventDefault();
          if (!lines.length) { show("Add at least one line.", "error"); return; }
          if (await run(() => createPurchaseOrder({ supplierId: po.supplierId, warehouseId: po.warehouseId, currency: po.currency, expectedDate: po.expectedDate, department: po.department, costCentre: po.costCentre, project: po.project, lines }), "Order created as a draft.")) setLines([]);
        }}>
          <label>Supplier<select required value={po.supplierId} onChange={(e) => setPo({ ...po, supplierId: e.target.value })}><option value="">Choose…</option>{suppliers.filter((s) => s.status === "APPROVED").map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</select></label>
          <label>Deliver to<select required value={po.warehouseId} onChange={(e) => setPo({ ...po, warehouseId: e.target.value })}><option value="">Choose…</option>{warehouses.filter((w) => w.active).map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}</select></label>
          <label>Currency<input required maxLength={3} value={po.currency} onChange={(e) => setPo({ ...po, currency: e.target.value })} /></label>
          <label>Expected by<input type="date" value={po.expectedDate} onChange={(e) => setPo({ ...po, expectedDate: e.target.value })} /></label>
          <label>Department<input maxLength={100} value={po.department} onChange={(e) => setPo({ ...po, department: e.target.value })} /></label>
          <label>Cost centre<input maxLength={100} value={po.costCentre} onChange={(e) => setPo({ ...po, costCentre: e.target.value })} /></label>
          <label>Project<input maxLength={100} value={po.project} onChange={(e) => setPo({ ...po, project: e.target.value })} /></label>
          <label>Item<select value={po.itemId} onChange={(e) => setPo({ ...po, itemId: e.target.value })}><option value="">Choose…</option>{items.filter((i) => i.kind === "GOODS").map((i) => <option key={i.id} value={i.id}>{i.sku} {i.name}</option>)}</select></label>
          <label>Quantity<input inputMode="decimal" value={po.quantity} onChange={(e) => setPo({ ...po, quantity: e.target.value })} /></label>
          <label>Unit price<input inputMode="decimal" value={po.unitPrice} onChange={(e) => setPo({ ...po, unitPrice: e.target.value })} /></label>
          <button className="btn" type="button" onClick={() => { if (!po.itemId || !po.quantity || !po.unitPrice) { show("Choose an item, quantity and price.", "error"); return; } setLines([...lines, { itemId: po.itemId, quantity: po.quantity, unitPrice: po.unitPrice }]); setPo({ ...po, itemId: "", quantity: "", unitPrice: "" }); }}>Add line</button>
          {lines.length > 0 && <ul>{lines.map((l, i) => <li key={i}>{iname(l.itemId)}: {l.quantity} at {l.unitPrice} <button type="button" className="btn" onClick={() => setLines(lines.filter((_, j) => j !== i))}>Remove</button></li>)}</ul>}
          <button className="btn" type="submit">Create order</button>
        </form>
      </>}
      <section>
        <h3>Suppliers</h3>
        <table className="crm-table"><thead><tr><th>Code</th><th>Name</th><th>Status</th><th>Terms</th><th /></tr></thead>
          <tbody>{suppliers.map((s) => <tr key={s.id}><td>{s.code}</td><td>{s.name}</td><td>{s.status}</td><td>{s.paymentTerms || "—"}</td>
            <td>{me.manager && <select aria-label={`Status of ${s.name}`} value={s.status} onChange={(e) => run(() => saveSupplier(s.id, { name: s.name, status: e.target.value }), "Supplier updated.")}><option>ONBOARDING</option><option>APPROVED</option><option>BLOCKED</option></select>}</td></tr>)}</tbody></table>
      </section>
      <section>
        <h3>Purchase orders</h3>
        {orders.length === 0 ? <p className="muted">No purchase orders yet.</p> : orders.map((o) => (
          <div key={o.id} className="crm-panel">
            <strong>{o.number}</strong> · {sname(o.supplierId)} · {String(o.status ?? "").replace("_", " ")} · {o.total} {o.currency}{o.expectedDate ? ` · expected ${o.expectedDate}` : ""}
            <ul>{(o.lines || []).map((l) => <li key={l.itemId}>{iname(l.itemId)}: ordered {l.quantity}, received {l.received}, price {l.unitPrice}</li>)}</ul>
            {o.decisionNote && <p className="muted">Note: {o.decisionNote}</p>}
            {me.manager && ["PARTIALLY_RECEIVED", "RECEIVED"].includes(o.status) && <OrderBilling order={o} />}
            {me.manager && <div>
              {o.status === "DRAFT" && <button className="btn" type="button" onClick={() => run(() => poAction(o.id, "submit"), "Sent for approval.")}>Submit for approval</button>}
              {o.status === "PENDING_APPROVAL" && <>
                <button className="btn" type="button" onClick={async () => { try { await poAction(o.id, "approve"); show("Approved.", "success"); load(); } catch (x) { if (x?.response?.data?.code === "OVER_BUDGET") { const overBudgetReason = window.prompt(`${errText(x, "Over budget.")}\n\nA finance approver can approve it anyway. Why?`); if (overBudgetReason) run(() => poAction(o.id, "approve", { overBudgetReason }), "Approved over budget."); } else show(errText(x, "That didn't work."), "error"); } }}>Approve</button>{" "}
                <button className="btn" type="button" onClick={() => { const note = window.prompt("Why is it rejected?"); if (note) run(() => poAction(o.id, "reject", { note }), "Rejected."); }}>Reject</button>
              </>}
              {["DRAFT", "PENDING_APPROVAL", "APPROVED"].includes(o.status) && <> <button className="btn" type="button" onClick={() => run(() => poAction(o.id, "cancel"), "Cancelled.")}>Cancel</button></>}
              {o.status === "PARTIALLY_RECEIVED" && <> <button className="btn btn-secondary" type="button" onClick={() => { const reason = window.prompt("Why will the rest never arrive?"); if (reason) run(() => closeOrderShort(o.id, reason), "Closed short. The unused budget is released."); }}>Close short</button></>}
              {["APPROVED", "PARTIALLY_RECEIVED"].includes(o.status) && <form aria-label={`Receive ${o.number}`} onSubmit={async (e) => {
                e.preventDefault();
                const got = o.lines.map((l) => ({ itemId: l.itemId, quantity: recv[`${o.id}${l.itemId}`] })).filter((l) => l.quantity);
                if (!got.length) { show("Enter what arrived.", "error"); return; }
                if (await run(() => poAction(o.id, "receive", { lines: got }), "Goods received into stock.")) setRecv({});
              }}>
                {o.lines.filter((l) => Number(l.remaining) > 0).map((l) => <label key={l.itemId}>{iname(l.itemId)} arrived (up to {l.remaining})<input inputMode="decimal" value={recv[`${o.id}${l.itemId}`] || ""} onChange={(e) => setRecv({ ...recv, [`${o.id}${l.itemId}`]: e.target.value })} /></label>)}
                <button className="btn" type="submit">Receive</button>
              </form>}
            </div>}
          </div>
        ))}
      </section>
      <section>
        <h3>Supplier delivery record</h3>
        <table className="crm-table"><thead><tr><th>Supplier</th><th className="acc-num">Orders</th><th className="acc-num">Received in full</th><th className="acc-num">On time</th></tr></thead>
          <tbody>{perf.map((p) => <tr key={p.supplierId}><td>{p.supplier}</td><td className="acc-num">{p.orders}</td><td className="acc-num">{p.receivedInFull}</td><td className="acc-num">{p.onTime} of {p.receiptsWithDate}</td></tr>)}</tbody></table>
      </section>
      {me.manager && <BudgetPanel />}
      {me.manager && <PortalPanel suppliers={suppliers} />}
      <SourcingPanel me={me} items={items} suppliers={suppliers} warehouses={warehouses} />
    </div>
  );
}
