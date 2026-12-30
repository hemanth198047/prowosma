import { useCallback, useEffect, useState } from "react";
import { createInvPick, getInvPicks, getInvValuation, invMethodAction, invPickAction, proposeInvMethod } from "../api/ops";
import ScanInput from "./ScanInput";
import { useToast } from "./ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const METHOD_NAMES = { WEIGHTED_AVERAGE: "Weighted average", FIFO: "First in, first out (FIFO)", SPECIFIC: "Specific identification (batch or serial)" };

/** How stock is valued: the policy, and the controlled way to change it (proposal, a second manager, then apply). */
export function ValuationPanel() {
  const { show } = useToast();
  const [v, setV] = useState(null);
  const [f, setF] = useState({ scope: "COMPANY", category: "", toMethod: "FIFO", reason: "", accountantName: "", approvalRef: "" });
  const load = useCallback(async () => { try { setV(await getInvValuation()); } catch { setV(null); } }, []);
  useEffect(() => { load(); }, [load]);
  const act = async (fn, ok) => { try { await fn(); show(ok, "success"); load(); } catch (e) { show(errText(e, "That didn't work."), "error"); } };
  if (!v) return null;
  return <section aria-label="Valuation method">
    <h3>Valuation method</h3>
    <p className="muted">Company default: <strong>{METHOD_NAMES[v.default] || v.default}</strong>{Object.keys(v.byCategory || {}).length > 0 && <> · {Object.entries(v.byCategory).map(([k, m]) => `${k}: ${METHOD_NAMES[m] || m}`).join(", ")}</>}. Each stock line keeps the method it was created with. Changing it needs the accountant's or auditor's approval on record, a different manager to approve, and every finished month posted to accounting first.</p>
    <form className="crm-panel acc-form-grid" aria-label="Propose a valuation change" onSubmit={(e) => { e.preventDefault(); act(() => proposeInvMethod(f), "Proposed. A different manager must approve it."); }}>
      <label>Applies to<select aria-label="Scope" value={f.scope} onChange={(e) => setF({ ...f, scope: e.target.value })}><option value="COMPANY">Whole company</option><option value="CATEGORY">One item category</option></select></label>
      {f.scope === "CATEGORY" && <label>Category<input aria-label="Category" required value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })} /></label>}
      <label>New method<select aria-label="New method" value={f.toMethod} onChange={(e) => setF({ ...f, toMethod: e.target.value })}>{Object.entries(METHOD_NAMES).map(([k, n]) => <option key={k} value={k}>{n}</option>)}</select></label>
      <label>Why<input aria-label="Why" required minLength={10} maxLength={400} value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} /></label>
      <label>Approved by (accountant or auditor)<input aria-label="Approved by" required value={f.accountantName} onChange={(e) => setF({ ...f, accountantName: e.target.value })} /></label>
      <label>Reference of their approval<input aria-label="Approval reference" required value={f.approvalRef} onChange={(e) => setF({ ...f, approvalRef: e.target.value })} /></label>
      <button className="btn" type="submit">Propose</button>
    </form>
    {(v.changes || []).length > 0 && <table className="crm-table" aria-label="Method changes"><thead><tr><th>To</th><th>For</th><th>Status</th><th>Value before → after</th><th /></tr></thead>
      <tbody>{v.changes.map((c) => <tr key={c.id}><td>{METHOD_NAMES[c.toMethod] || c.toMethod}</td><td>{c.scope === "CATEGORY" ? c.category : "Whole company"}</td><td>{c.status}{(c.errors || []).length > 0 ? ` (${c.errors.length} line(s) need attention: ${c.errors[0]})` : ""}</td><td>{c.valueBefore ? `${c.valueBefore} → ${c.valueAfter}` : ""}</td>
        <td>{c.status === "PROPOSED" && <button className="btn btn-secondary" type="button" onClick={() => act(() => invMethodAction(c.id, "approve"), "Approved.")}>Approve</button>}
          {["APPROVED", "APPLYING"].includes(c.status) && <button className="btn" type="button" onClick={() => act(() => invMethodAction(c.id, "apply"), "Applied.")}>{c.status === "APPLYING" ? "Continue applying" : "Apply"}</button>}
          {["PROPOSED", "APPROVED"].includes(c.status) && <button className="btn btn-secondary" type="button" onClick={() => act(() => invMethodAction(c.id, "cancel"), "Cancelled.")}>Cancel</button>}</td></tr>)}</tbody></table>}
  </section>;
}

/** Pick lists: hold stock, scan what is picked, pack, dispatch. Dispatch is the only step that moves stock. */
export function PickLists({ items, warehouses }) {
  const { show } = useToast();
  const [picks, setPicks] = useState([]);
  const [open, setOpen] = useState(null);
  const [f, setF] = useState({ warehouseId: "", reference: "", itemId: "", quantity: "" });
  const [lines, setLines] = useState([]);
  const [pk, setPk] = useState({ packages: "1", carrier: "", trackingRef: "" });
  const load = useCallback(async () => { try { setPicks(await getInvPicks()); } catch { setPicks([]); } }, []);
  useEffect(() => { load(); }, [load]);
  const act = async (fn, ok) => { try { const r = await fn(); if (ok) show(ok, "success"); await load(); return r; } catch (e) { show(errText(e, "That didn't work."), "error"); return null; } };
  const cur = picks.find((p) => p.id === open);
  const nameOf = (id) => items.find((i) => i.id === id)?.name || id;
  return <section aria-label="Pick lists">
    <h3>Pick, pack and dispatch</h3>
    <form className="crm-panel acc-form-grid" aria-label="New pick list" onSubmit={async (e) => { e.preventDefault(); const r = await act(() => createInvPick({ warehouseId: f.warehouseId, reference: f.reference, lines }), "Pick list created."); if (r) { setLines([]); setOpen(r.id); } }}>
      <label>Pick from warehouse<select aria-label="Pick warehouse" required value={f.warehouseId} onChange={(e) => setF({ ...f, warehouseId: e.target.value })}><option value="">Choose…</option>{warehouses.map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}</select></label>
      <label>Reference (order or customer)<input aria-label="Pick reference" value={f.reference} onChange={(e) => setF({ ...f, reference: e.target.value })} /></label>
      <label>Item to pick<select aria-label="Pick item" value={f.itemId} onChange={(e) => setF({ ...f, itemId: e.target.value })}><option value="">Choose…</option>{items.filter((i) => i.kind === "GOODS").map((i) => <option key={i.id} value={i.id}>{i.sku} {i.name}</option>)}</select></label>
      <label>Quantity to pick<input aria-label="Pick quantity" inputMode="decimal" value={f.quantity} onChange={(e) => setF({ ...f, quantity: e.target.value })} /></label>
      <button className="btn btn-secondary" type="button" onClick={() => { if (f.itemId && f.quantity) { setLines([...lines, { itemId: f.itemId, quantity: f.quantity }]); setF({ ...f, itemId: "", quantity: "" }); } }}>Add line</button>
      {lines.length > 0 && <ul>{lines.map((l, i) => <li key={i}>{nameOf(l.itemId)} × {l.quantity}</li>)}</ul>}
      <button className="btn" type="submit" disabled={!lines.length}>Create pick list</button>
    </form>
    {picks.length > 0 && <table className="crm-table" aria-label="Pick lists"><thead><tr><th>Number</th><th>Reference</th><th>Status</th><th /></tr></thead>
      <tbody>{picks.map((p) => <tr key={p.id}><td>{p.number}</td><td>{p.reference || ""}</td><td>{p.status}</td><td><button className="btn btn-secondary" type="button" onClick={() => setOpen(p.id)}>Open</button></td></tr>)}</tbody></table>}
    {cur && <div className="crm-panel" aria-label={`Pick list ${cur.number}`}>
      <h4>{cur.number} · {cur.status}</h4>
      <table className="crm-table"><thead><tr><th>Item</th><th>Wanted</th><th>Picked</th><th>Issued</th></tr></thead>
        <tbody>{(cur.lines || []).map((l) => <tr key={l.lineId}><td>{nameOf(l.itemId)}</td><td>{l.quantity}</td><td>{l.picked}</td><td>{l.issued ? "Yes" : "No"}</td></tr>)}</tbody></table>
      {cur.status === "DRAFT" && <button className="btn" type="button" onClick={() => act(() => invPickAction(cur.id, "release"), "Stock is held for this list.")}>Release (hold the stock)</button>}
      {["RELEASED", "PICKING"].includes(cur.status) && <ScanInput label="Scan an item, batch or serial" onScan={(code) => act(() => invPickAction(cur.id, "scan", { code }), null)} />}
      {cur.status === "PICKED" && <form aria-label="Pack" onSubmit={(e) => { e.preventDefault(); act(() => invPickAction(cur.id, "pack", { packages: pk.packages }), "Packed."); }}><label>Packages<input aria-label="Packages" inputMode="numeric" value={pk.packages} onChange={(e) => setPk({ ...pk, packages: e.target.value })} /></label><button className="btn" type="submit">Pack</button></form>}
      {["PACKED", "DISPATCHING"].includes(cur.status) && <form aria-label="Dispatch" onSubmit={(e) => { e.preventDefault(); act(() => invPickAction(cur.id, "dispatch", { carrier: pk.carrier, trackingRef: pk.trackingRef }), "Dispatched. Stock has left."); }}>
        <label>Carrier<input aria-label="Carrier" value={pk.carrier} onChange={(e) => setPk({ ...pk, carrier: e.target.value })} /></label><label>Tracking reference<input aria-label="Tracking reference" value={pk.trackingRef} onChange={(e) => setPk({ ...pk, trackingRef: e.target.value })} /></label>
        <button className="btn" type="submit">{cur.status === "DISPATCHING" ? "Continue dispatch" : "Dispatch"}</button>{cur.dispatchError && <p role="alert">{cur.dispatchError}</p>}</form>}
      {["DRAFT", "RELEASED", "PICKING", "PICKED", "PACKED"].includes(cur.status) && <button className="btn btn-secondary" type="button" onClick={() => act(() => invPickAction(cur.id, "cancel"), "Cancelled.")}>Cancel</button>}
    </div>}
  </section>;
}
