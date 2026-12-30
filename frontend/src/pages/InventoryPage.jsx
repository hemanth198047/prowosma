import { useCallback, useEffect, useState } from "react";
import { getInvItems, getInvLots, getInvMovements, getInvOverview, getInvStock, getInvWarehouses, invAction, invMe, saveInvItem, saveInvWarehouse } from "../api/ops";
import StockPosting from "../components/StockPosting";
import { PickLists, ValuationPanel } from "../components/InventoryFulfilment";
import PageHeader from "../components/PageHeader";
import { useToast } from "../components/ToastContext";
import "../styles/pages/crm.css";
import "../styles/pages/accounting.css";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Items, warehouses and stock, with receipts, issues, counts, transfers and reservations. Anyone in the workspace can look; managers change things. */
export default function InventoryPage() {
  const { show } = useToast();
  const [state, setState] = useState({ loading: true });
  const [f, setF] = useState({ sku: "", name: "", uom: "pcs", reorderLevel: "0", reorderQuantity: "0", tracking: "NONE", expiryRequired: false });
  const [lots, setLots] = useState([]);
  const [w, setW] = useState({ code: "", name: "" });
  const [mv, setMv] = useState({ action: "receive", itemId: "", warehouseId: "", toWarehouseId: "", quantity: "", unitCost: "", landedCost: "", lotNo: "", expiryDate: "", serials: "", allowExpired: false, reason: "" });
  const [q, setQ] = useState("");
  const load = useCallback(async () => {
    try {
      const [me, items, warehouses, stock, overview, movements] = await Promise.all([invMe(), getInvItems(q), getInvWarehouses(), getInvStock(), getInvOverview(90), getInvMovements()]);
      try { setLots(await getInvLots()); } catch { setLots([]); }
      setState({ me, items, warehouses, stock, overview, movements });
    } catch (e) { setState({ error: e?.response?.status === 404 ? "off" : "failed" }); }
  }, [q]);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { await fn(); show(ok, "success"); load(); return true; } catch (x) { show(errText(x, "That didn't work."), "error"); return false; } }

  if (state.loading) return <div className="crm-page" role="status">Loading…</div>;
  if (state.error === "off") return <div className="crm-page"><div className="empty-state"><h2>Inventory isn't turned on</h2><p>An admin can turn it on under Admin Centre → Feature flags (inventory).</p></div></div>;
  if (state.error) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load inventory.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  const { me, items, warehouses, stock, overview, movements } = state;
  const name = (id) => items.find((i) => i.id === id)?.name || id;
  const wname = (id) => warehouses.find((x) => x.id === id)?.name || id;
  const body = () => {
    const b = { itemId: mv.itemId, warehouseId: mv.warehouseId, quantity: mv.quantity };
    const it = items.find((i) => i.id === mv.itemId);
    if (it && it.tracking === "BATCH" && mv.lotNo) b.lotNo = mv.lotNo;
    if (it && it.tracking === "BATCH" && mv.action === "receive" && mv.expiryDate) b.expiryDate = mv.expiryDate;
    if (it && it.tracking === "SERIAL" && mv.serials.trim()) b.serials = mv.serials.split(/[\s,]+/).filter(Boolean);
    if (mv.action === "issue" && mv.allowExpired) b.allowExpired = true;
    if (mv.action === "receive") { b.unitCost = mv.unitCost; if (mv.landedCost) b.landedCost = mv.landedCost; }
    if (mv.action === "count") { delete b.quantity; b.counted = mv.quantity; b.reason = mv.reason; }
    if (mv.action === "transfer") { delete b.warehouseId; b.fromWarehouseId = mv.warehouseId; b.toWarehouseId = mv.toWarehouseId; }
    return b;
  };
  return (
    <div className="acc-page">
      <PageHeader title="Inventory" description="Items, warehouses and stock. Stock value uses the valuation method set below (weighted average unless changed). Managers can post each finished month to accounting." />
      <p className="muted">Stock value {overview.stockValue}. {(overview.lowStock || []).length} item(s) at or under their reorder level.</p>
      {(overview.lowStock || []).length > 0 && <ul>{(overview.lowStock || []).map((l) => <li key={l.itemId}>{l.sku} {l.name}: {l.onHand} on hand, reorder at {l.reorderLevel}{Number(l.suggestedOrder) > 0 ? `, suggest ordering ${l.suggestedOrder}` : ""}</li>)}</ul>}
      {me.manager && <>
        <StockPosting />
        <ValuationPanel />
        <PickLists items={items} warehouses={warehouses} />
        <form className="crm-panel acc-form-grid" aria-label="Move stock" onSubmit={async (e) => { e.preventDefault(); if (await run(() => invAction(mv.action, body()), "Done.")) setMv({ ...mv, quantity: "", reason: "" }); }}>
          <label>Action<select value={mv.action} onChange={(e) => setMv({ ...mv, action: e.target.value })}><option value="receive">Receive stock</option><option value="issue">Issue stock</option><option value="count">Physical count</option><option value="transfer">Transfer</option><option value="reserve">Reserve</option><option value="release">Release reservation</option></select></label>
          <label>Item<select required value={mv.itemId} onChange={(e) => setMv({ ...mv, itemId: e.target.value })}><option value="">Choose…</option>{items.filter((i) => i.kind === "GOODS").map((i) => <option key={i.id} value={i.id}>{i.sku} {i.name}</option>)}</select></label>
          <label>{mv.action === "transfer" ? "From" : "Warehouse"}<select required value={mv.warehouseId} onChange={(e) => setMv({ ...mv, warehouseId: e.target.value })}><option value="">Choose…</option>{warehouses.filter((x) => x.active).map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}</select></label>
          {mv.action === "transfer" && <label>To<select required value={mv.toWarehouseId} onChange={(e) => setMv({ ...mv, toWarehouseId: e.target.value })}><option value="">Choose…</option>{warehouses.filter((x) => x.active).map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}</select></label>}
          <label>{mv.action === "count" ? "Counted quantity" : "Quantity"}<input required inputMode="decimal" value={mv.quantity} onChange={(e) => setMv({ ...mv, quantity: e.target.value })} /></label>
          {(() => { const it = items.find((i) => i.id === mv.itemId); const tr = it?.tracking; return <>
            {tr === "BATCH" && <label>Batch number{mv.action === "issue" || mv.action === "transfer" ? " (blank = first to expire)" : ""}<input value={mv.lotNo} onChange={(e) => setMv({ ...mv, lotNo: e.target.value })} /></label>}
            {tr === "BATCH" && mv.action === "receive" && <label>Expiry date{it.expiryRequired ? "" : " (optional)"}<input type="date" required={it.expiryRequired} value={mv.expiryDate} onChange={(e) => setMv({ ...mv, expiryDate: e.target.value })} /></label>}
            {tr === "SERIAL" && mv.action !== "count" && mv.action !== "reserve" && mv.action !== "release" && <label>Serial numbers (separated by spaces or commas)<input value={mv.serials} onChange={(e) => setMv({ ...mv, serials: e.target.value })} /></label>}
            {mv.action === "issue" && tr === "BATCH" && <label><input type="checkbox" checked={mv.allowExpired} onChange={(e) => setMv({ ...mv, allowExpired: e.target.checked })} /> Allow an expired batch</label>}
          </>; })()}
          {mv.action === "receive" && <label>Landed cost for the whole receipt (optional)<input inputMode="decimal" value={mv.landedCost} onChange={(e) => setMv({ ...mv, landedCost: e.target.value })} /></label>}
          {mv.action === "receive" && <label>Unit cost<input required inputMode="decimal" value={mv.unitCost} onChange={(e) => setMv({ ...mv, unitCost: e.target.value })} /></label>}
          {mv.action === "count" && <label>Reason<input required maxLength={300} value={mv.reason} onChange={(e) => setMv({ ...mv, reason: e.target.value })} /></label>}
          <button className="btn" type="submit">Apply</button>
        </form>
        <form className="crm-panel acc-form-grid" aria-label="New item" onSubmit={async (e) => { e.preventDefault(); if (await run(() => saveInvItem(null, f), "Item added.")) setF({ sku: "", name: "", uom: "pcs", reorderLevel: "0", reorderQuantity: "0", tracking: "NONE", expiryRequired: false }); }}>
          <label>SKU<input required value={f.sku} onChange={(e) => setF({ ...f, sku: e.target.value })} /></label>
          <label>Name<input required maxLength={150} value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></label>
          <label>Unit<input required maxLength={15} value={f.uom} onChange={(e) => setF({ ...f, uom: e.target.value })} /></label>
          <label>Tracking<select aria-label="Tracking" value={f.tracking} onChange={(e) => setF({ ...f, tracking: e.target.value, expiryRequired: e.target.value === "BATCH" ? f.expiryRequired : false })}><option value="NONE">None</option><option value="BATCH">By batch</option><option value="SERIAL">By serial number</option></select></label>
          {f.tracking === "BATCH" && <label><input type="checkbox" checked={f.expiryRequired} onChange={(e) => setF({ ...f, expiryRequired: e.target.checked })} /> Every batch needs an expiry date</label>}
          <label>Reorder at<input inputMode="decimal" value={f.reorderLevel} onChange={(e) => setF({ ...f, reorderLevel: e.target.value })} /></label>
          <label>Reorder quantity<input inputMode="decimal" value={f.reorderQuantity} onChange={(e) => setF({ ...f, reorderQuantity: e.target.value })} /></label>
          <button className="btn" type="submit">Add item</button>
        </form>
        <form className="crm-panel acc-form-grid" aria-label="New warehouse" onSubmit={async (e) => { e.preventDefault(); if (await run(() => saveInvWarehouse(null, w), "Warehouse added.")) setW({ code: "", name: "" }); }}>
          <label>Code<input required value={w.code} onChange={(e) => setW({ ...w, code: e.target.value })} /></label>
          <label>Name<input required maxLength={100} value={w.name} onChange={(e) => setW({ ...w, name: e.target.value })} /></label>
          <button className="btn" type="submit">Add warehouse</button>
        </form>
      </>}
      <section>
        <h3>Stock</h3>
        <label>Search items<input value={q} onChange={(e) => setQ(e.target.value)} placeholder="SKU, name or barcode" /></label>
        <table className="crm-table"><thead><tr><th>Item</th><th>Warehouse</th><th className="acc-num">On hand</th><th className="acc-num">Reserved</th><th className="acc-num">Available</th><th className="acc-num">Avg cost</th><th className="acc-num">Value</th></tr></thead>
          <tbody>{stock.map((s) => <tr key={`${s.itemId}${s.warehouseId}`}><td>{name(s.itemId)}</td><td>{wname(s.warehouseId)}</td><td className="acc-num">{s.onHand}</td><td className="acc-num">{s.reserved}</td><td className="acc-num">{s.available}</td><td className="acc-num">{s.avgCost}</td><td className="acc-num">{s.value}</td></tr>)}</tbody></table>
      </section>
      {lots.length > 0 && <section aria-label="Batches and serial numbers">
        <h3>Batches and serial numbers</h3>
        <table className="crm-table"><thead><tr><th>Item</th><th>Warehouse</th><th>Batch or serial</th><th>Expiry</th><th className="acc-num">On hand</th></tr></thead>
          <tbody>{lots.map((l) => <tr key={`${l.itemId}${l.warehouseId}${l.lotNo}`}><td>{name(l.itemId)}</td><td>{wname(l.warehouseId)}</td><td>{l.lotNo}</td><td>{l.expiryDate || ""}{l.expired ? " (expired)" : ""}</td><td className="acc-num">{l.onHand}</td></tr>)}</tbody></table>
      </section>}
      <section>
        <h3>Recent movements</h3>
        <table className="crm-table"><thead><tr><th>When</th><th>Item</th><th>Warehouse</th><th>Type</th><th className="acc-num">Quantity</th><th>By</th></tr></thead>
          <tbody>{movements.slice(0, 50).map((m) => <tr key={m.id}><td>{new Date(m.at).toLocaleString()}</td><td>{name(m.itemId)}</td><td>{wname(m.warehouseId)}</td><td>{m.type}{m.note ? `: ${m.note}` : ""}</td><td className="acc-num">{m.quantity}</td><td>{m.by}</td></tr>)}</tbody></table>
      </section>
      {(overview.noRecentIssues || []).length > 0 && <section><h3>Nothing issued in {overview.deadStockDays} days</h3><ul>{(overview.noRecentIssues || []).map((d) => <li key={d.itemId}>{d.sku} {d.name}: {d.onHand} on hand</li>)}</ul></section>}
    </div>
  );
}
