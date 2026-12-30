import { useCallback, useEffect, useState } from "react";
import { getInvItems, getInvWarehouses, mfAddOperator, mfApplyRates, mfOperatorAct, mfOperatorSettings, mfOperators, mfReconciliation, mfRateSnapshots, mfReleaseRates, mfSaveOperatorSettings, mfSubMaterial } from "../api/ops";
import { useToast } from "./ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Managers: who may sign in at the terminal. A badge is shown once, when it is made. PINs are chosen by the operators themselves, never here. */
export function OperatorsPanel() {
  const { show } = useToast();
  const [list, setList] = useState(null);
  const [required, setRequired] = useState(false);
  const [name, setName] = useState("");
  const [shown, setShown] = useState(null);
  const load = useCallback(async () => { try { const [l, s] = await Promise.all([mfOperators(), mfOperatorSettings()]); setList(l); setRequired(!!s.requireOperator); } catch { setList(null); } }, []);
  useEffect(() => { load(); }, [load]);
  const act = async (fn, ok) => { try { const r = await fn(); show(ok, "success"); load(); return r; } catch (e) { show(errText(e, "That didn't work."), "error"); return null; } };
  if (!list) return null;
  return <section aria-label="Shop-floor operators">
    <h3>Shop-floor operators</h3>
    <p className="muted">Each operator has their own badge and chooses their own PIN at the terminal. A PIN on its own opens nothing, and nobody shares one. Print the badge code as a barcode or QR.</p>
    <label><input type="checkbox" checked={required} onChange={async (e) => { const v = e.target.checked; if (await act(() => mfSaveOperatorSettings({ requireOperator: v }), "Saved.")) setRequired(v); }} /> Operators must sign in with badge and PIN to start or finish a job</label>
    <form className="crm-panel" aria-label="New operator" onSubmit={async (e) => { e.preventDefault(); const r = await act(() => mfAddOperator({ name }), "Operator added."); if (r) { setShown(r); setName(""); } }}>
      <label>Operator's name<input required minLength={2} maxLength={80} value={name} onChange={(e) => setName(e.target.value)} /></label>
      <button className="btn" type="submit">Add operator</button>
    </form>
    {shown && <p role="status">Badge for {shown.name}: <code>{shown.badge}</code>. It can't be shown again.</p>}
    {list.length > 0 && <table className="crm-table" aria-label="Operators"><thead><tr><th>Name</th><th>Status</th><th>Last sign-in</th><th /></tr></thead>
      <tbody>{list.map((o) => <tr key={o.id}><td>{o.name}</td><td>{o.status === "PIN_PENDING" ? "Waiting for their PIN" : o.status}</td><td>{o.lastSeenAt ? String(o.lastSeenAt).slice(0, 16).replace("T", " ") : "—"}</td>
        <td><button className="btn btn-secondary" type="button" onClick={async () => { const r = await act(() => mfOperatorAct(o.id, "reissue-badge"), "New badge made."); if (r) setShown({ name: o.name, badge: r.badge }); }}>New badge</button>{" "}
          {o.status === "DISABLED" ? <button className="btn btn-secondary" type="button" onClick={() => act(() => mfOperatorAct(o.id, "enable"), "Switched on.")}>Switch on</button> : <button className="btn btn-secondary" type="button" onClick={() => act(() => mfOperatorAct(o.id, "disable"), "Switched off.")}>Switch off</button>}</td></tr>)}</tbody></table>}
  </section>;
}

/** Material at a supplier for one operation, and the sums that tie it to the purchase order. */
export function SubcontractPanel({ orderId, seq }) {
  const { show } = useToast();
  const [rec, setRec] = useState(null);
  const [items, setItems] = useState([]);
  const [whs, setWhs] = useState([]);
  const [f, setF] = useState({ type: "issue", itemId: "", quantity: "", warehouseId: "", reason: "", overPo: "" });
  const load = useCallback(async () => { try { setRec(await mfReconciliation(orderId, seq)); } catch (e) { show(errText(e, "Couldn't load."), "error"); } }, [orderId, seq, show]);
  useEffect(() => { load(); Promise.all([getInvItems(), getInvWarehouses()]).then(([i, w]) => { setItems(i); setWhs(w); }).catch(() => {}); }, [load]);
  if (!rec) return null;
  const iname = (id) => items.find((i) => i.id === id)?.name || id;
  async function submit(e) {
    e.preventDefault();
    const body = { itemId: f.itemId, quantity: f.quantity, reason: f.reason, ...(f.type === "issue" ? { fromWarehouseId: f.warehouseId } : {}), ...(f.type === "return" ? { toWarehouseId: f.warehouseId } : {}) };
    try { setRec(await mfSubMaterial(orderId, seq, f.type, body)); show("Recorded.", "success"); setF({ ...f, quantity: "", reason: "" }); } catch (x) { show(errText(x, "That didn't work."), "error"); }
  }
  return <section aria-label={`Supplier work for ${rec.order} step ${seq}`} className="crm-panel">
    <h4>{rec.order}: {rec.operation} at {rec.vendor}</h4>
    <p>Sent {rec.quantitySent}, back {rec.quantityBack}{Number(rec.shortBy) > 0 ? `, short by ${rec.shortBy}` : ""}. Charges so far {rec.charges}.{rec.poNumber ? ` Purchase order ${rec.poNumber}${rec.poTotal !== undefined ? `: total ${rec.poTotal}, charged on all orders ${rec.chargedOnAllOrders}, left ${rec.poRemaining}` : ""}.` : " No purchase order is linked."}{rec.settled ? " Settled." : ""}</p>
    {rec.materials.length > 0 && <table className="crm-table" aria-label="Material at the supplier"><thead><tr><th>Item</th><th>Sent</th><th>Returned</th><th>Scrapped</th><th>At the supplier</th></tr></thead>
      <tbody>{rec.materials.map((m) => <tr key={m.itemId}><td>{iname(m.itemId)}</td><td>{m.issued}</td><td>{m.returned}</td><td>{m.scrapped}</td><td>{m.atSupplier}</td></tr>)}</tbody></table>}
    {rec.materials.length > 0 && <p className="muted">Value sent {rec.materialValueOut}, returned {rec.materialValueBack}, scrapped {rec.materialValueScrapped}, still there {rec.materialValueAtSupplier}.</p>}
    {rec.status !== "DONE" && <form aria-label="Material movement" className="acc-form-grid" onSubmit={submit}>
      <label>Movement<select value={f.type} onChange={(e) => setF({ ...f, type: e.target.value })}><option value="issue">Send material to the supplier</option><option value="return">Material back from the supplier</option><option value="scrap">Scrapped at the supplier</option></select></label>
      <label>Item<select required value={f.itemId} onChange={(e) => setF({ ...f, itemId: e.target.value })}><option value="">Choose…</option>{items.filter((i) => i.kind === "GOODS").map((i) => <option key={i.id} value={i.id}>{i.sku} {i.name}</option>)}</select></label>
      <label>Quantity<input required inputMode="decimal" value={f.quantity} onChange={(e) => setF({ ...f, quantity: e.target.value })} /></label>
      {f.type !== "scrap" && <label>{f.type === "issue" ? "From warehouse" : "Back to warehouse"}<select required value={f.warehouseId} onChange={(e) => setF({ ...f, warehouseId: e.target.value })}><option value="">Choose…</option>{whs.filter((w) => w.active).map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}</select></label>}
      {f.type === "scrap" && <label>What and why<input required minLength={5} value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} /></label>}
      <button className="btn" type="submit">Record</button>
    </form>}
  </section>;
}

/** Labour and machine rates taken from payroll and the asset register in two steps: the owner of the data releases a snapshot, a manager applies it. No one's pay is shown. */
export function RateSnapshots({ wcs = [] }) {
  const { show } = useToast();
  const [snaps, setSnaps] = useState(null);
  const [f, setF] = useState({ workCenterId: "", hoursPerMonth: "160", employeeIds: "", onCostPercent: "0", assetIds: "" });
  const load = useCallback(async () => { try { setSnaps(await mfRateSnapshots()); } catch { setSnaps(null); } }, []);
  useEffect(() => { load(); }, [load]);
  const act = async (fn, ok) => { try { await fn(); show(ok, "success"); load(); return true; } catch (e) { show(errText(e, "That didn't work."), "error"); return false; } };
  const split = (s) => s.split(/[\s,;]+/).filter(Boolean);
  if (!snaps) return null;
  const wname = (id) => wcs.find((w) => w.id === id)?.name || id;
  return <section aria-label="Authorised rates">
    <h3>Rates from payroll and the asset register</h3>
    <p className="muted">A payroll administrator releases a labour rate (at least 3 people; only the resulting hourly rate is kept, never anyone's pay). An assets manager releases a machine rate. A manufacturing manager then applies it to the work centre as a separate step. Labour uses current basic pay plus the on-cost percentage; machine uses straight-line depreciation per machine-hour. Orders already completed keep their cost.</p>
    <form className="crm-panel acc-form-grid" aria-label="Release rates" onSubmit={async (e) => { e.preventDefault(); await act(() => mfReleaseRates({ workCenterId: f.workCenterId, hoursPerMonth: f.hoursPerMonth, onCostPercent: f.onCostPercent, ...(split(f.employeeIds).length ? { employeeIds: split(f.employeeIds) } : {}), ...(split(f.assetIds).length ? { assetIds: split(f.assetIds) } : {}) }), "Snapshot released. A manager can now apply it."); }}>
      <label>Work centre<select required value={f.workCenterId} onChange={(e) => setF({ ...f, workCenterId: e.target.value })}><option value="">Choose…</option>{wcs.map((w) => <option key={w.id} value={w.id}>{w.code} {w.name}</option>)}</select></label>
      <label>Productive hours per month<input required inputMode="decimal" value={f.hoursPerMonth} onChange={(e) => setF({ ...f, hoursPerMonth: e.target.value })} /></label>
      <label>Employee ids (payroll administrators only)<input value={f.employeeIds} onChange={(e) => setF({ ...f, employeeIds: e.target.value })} /></label>
      <label>On-cost percentage<input inputMode="decimal" value={f.onCostPercent} onChange={(e) => setF({ ...f, onCostPercent: e.target.value })} /></label>
      <label>Asset ids (assets managers only)<input value={f.assetIds} onChange={(e) => setF({ ...f, assetIds: e.target.value })} /></label>
      <button className="btn" type="submit">Release snapshot</button>
    </form>
    {snaps.length > 0 && <table className="crm-table" aria-label="Rate snapshots"><thead><tr><th>Work centre</th><th>Labour / h</th><th>Machine / h</th><th>Released by</th><th>Status</th><th /></tr></thead>
      <tbody>{snaps.map((s) => <tr key={s.id}><td>{wname(s.workCenterId)}</td><td>{s.laborCostPerHour ?? "—"}</td><td>{s.machineCostPerHour ?? "—"}</td><td>{s.releasedBy}</td><td>{s.status}</td>
        <td>{s.status === "RELEASED" && <button className="btn" type="button" onClick={() => act(() => mfApplyRates(s.id), "Applied to the work centre.")}>Apply</button>}</td></tr>)}</tbody></table>}
  </section>;
}
