import { useState } from "react";
import PageHeader from "../components/PageHeader";
import { Bars, Code39, Form, Gate, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";
import ScanInput from "../components/ScanInput";
import { OperatorsPanel, RateSnapshots, SubcontractPanel } from "../components/MfgFloorExtras";

const today = () => new Date().toISOString().slice(0, 10);

/** Manufacturing: bills of materials, production orders, work centres, material needs and capacity. Nothing is posted to accounting. */
export default function ManufacturingPage() {
  const [tab, setTab] = useState("orders");
  const [open, setOpen] = useState(null);
  const [state, reload] = usePage(async () => {
    const me = await api.mfMe();
    const [orders, boms, wcs, due] = await Promise.all([api.mfOrders(), api.mfBoms(), api.mfWcs(), api.mfPmDue()]);
    return { me, orders, boms, wcs, due };
  });
  const [run, busy] = useRun(reload);
  return (
    <Gate state={state} name="Manufacturing" flag="manufacturing" onRetry={reload}>{({ me, orders, boms, wcs, due }) => (
      <div className="acc-page">
        <PageHeader title="Manufacturing" description="Make products from components held in Inventory. Rates for labour, machines and overhead are the ones you type on each work centre; nothing is assumed. A manager can post a finished order's conversion cost to accounting." />
        {!me.manager && <p role="note">You can look but not change. Ask an admin to make you a manager of this module.</p>}
        {due.length > 0 && <p role="alert">Maintenance due: {due.map((d) => `${d.name} (${d.dueOn}${d.overdue ? ", overdue" : ""})`).join("; ")}</p>}
        <Tabs tabs={[["orders", "Production orders"], ["boms", "Bills of materials"], ["mrp", "Material needs"], ["floor", "Shop floor"], ["wcs", "Work centres"], ["suppliers", "With suppliers"], ["capacity", "Capacity"], ["reports", "Reports"]]} value={tab} onChange={setTab} />
        {tab === "orders" && <>
          {me.manager && <Form title="New production order" fields={[{ k: "bomId", label: "Active bill", type: "select", req: true, options: boms.filter((b) => b.status === "ACTIVE").map((b) => [b.id, `${b.productItemId} v${b.version}`]) }, { k: "quantity", label: "Quantity", type: "number", req: true }, { k: "warehouseId", label: "Warehouse id", req: true }, { k: "plannedStart", label: "Start", type: "date", req: true }, { k: "plannedEnd", label: "End", type: "date", req: true }, { k: "batchNo", label: "Batch number" }, { k: "trackSerials", label: "Track serial numbers", type: "checkbox" }]} submit="Create" busy={busy} onSubmit={(b) => run(() => api.mfCreate(b), "Order created as a draft.")} />}
          <Table rows={orders} cols={[["number", "Order"], ["productItemId", "Product"], ["quantity", "Qty"], ["status", "Status"], ["plannedStart", "Start"], ["plannedEnd", "End"], ["batchNo", "Batch"]]} actions={(o) => <button className="btn btn-secondary" type="button" onClick={() => setOpen(o.id)}>Open</button>} />
          {open && <OrderDetail id={open} manager={me.manager} close={() => { setOpen(null); reload(); }} />}
        </>}
        {tab === "boms" && <>
          {me.manager && <Form title="New bill of materials (draft)" fields={[{ k: "productItemId", label: "Product (inventory goods item id)", req: true }, { k: "outputQty", label: "Makes this many", type: "number", req: true, initial: "1" }, { k: "lines", label: "Components, one per line: itemId, quantity, scrap %", type: "textarea", req: true }, { k: "operations", label: "Operations, one per line: workCenterId, name, set-up min, run min per unit, [vendor if subcontracted]", type: "textarea" }, { k: "note", label: "Note" }]} submit="Save draft" busy={busy}
            onSubmit={(b) => run(() => api.mfAddBom({ productItemId: b.productItemId, outputQty: b.outputQty, note: b.note, lines: (b.lines || "").split("\n").filter(Boolean).map((l) => { const [itemId, quantity, scrapPercent] = l.split(",").map((x) => x.trim()); return { itemId, quantity, scrapPercent: scrapPercent || "0" }; }), operations: (b.operations || "").split("\n").filter(Boolean).map((l) => { const [workCenterId, name, setupMinutes, runMinutesPerUnit, vendor] = l.split(",").map((x) => x.trim()); return { workCenterId, name, setupMinutes: setupMinutes || "0", runMinutesPerUnit, ...(vendor ? { subcontract: true, vendor } : {}) }; }) }), "Draft saved.")} />}
          <Table rows={boms} cols={[["productItemId", "Product"], ["version", "Version"], ["status", "Status"], ["lines", "Components", (b) => (b.lines || []).map((l) => `${l.itemId}×${l.quantity}`).join(", ")], ["operations", "Operations", (b) => (b.operations || []).map((o) => o.name).join(" → ")]]} actions={(b) => me.manager && b.status === "DRAFT" && <button className="btn" type="button" onClick={() => run(() => api.mfActivate(b.id), "Active. Older versions are archived.")}>Activate</button>} />
        </>}
        {tab === "mrp" && <Mrp />}
        {tab === "floor" && <ShopFloor wcs={wcs} />}
        {tab === "suppliers" && <AtSuppliers manager={me.manager} />}
        {tab === "wcs" && <>
          {me.manager && <Form title="New work centre" fields={[{ k: "code", label: "Code", req: true }, { k: "name", label: "Name", req: true }, { k: "machines", label: "Machines", type: "number" }, { k: "hoursPerDay", label: "Hours per day", type: "number" }, { k: "laborCostPerHour", label: "Labour cost per hour", type: "number" }, { k: "machineCostPerHour", label: "Machine cost per hour", type: "number" }, { k: "overheadPercent", label: "Overhead % of labour and machine cost", type: "number" }, { k: "pmEveryDays", label: "Maintenance every (days)", type: "number" }]} submit="Add" busy={busy} onSubmit={(b) => run(() => api.mfSaveWc(null, b), "Added.")} />}
          {me.manager && <RateHelp wcs={wcs} onApplied={reload} />}
          {me.manager && <RateSnapshots wcs={wcs} />}
          {me.manager && <OperatorsPanel />}
          <Table rows={wcs} cols={[["code", "Code"], ["name", "Name"], ["machines", "Machines"], ["hoursPerDay", "Hours/day"], ["laborCostPerHour", "Labour/h"], ["machineCostPerHour", "Machine/h"], ["overheadPercent", "Overhead %"], ["lastPmOn", "Last maintained"]]} actions={(w) => me.manager && <button className="btn btn-secondary" type="button" onClick={() => { const cost = window.prompt("Maintenance cost (0 if none)", "0"); if (cost !== null) run(() => api.mfPm(w.id, { cost, note: window.prompt("Note (optional)") || undefined }), "Maintenance recorded."); }}>Maintenance done</button>} />
        </>}
        {tab === "capacity" && <Capacity />}
        {tab === "reports" && <MfReports />}
      </div>
    )}</Gate>
  );
}

export function OrderDetail({ id, manager, close }) {
  const [state, reload] = usePage(() => api.mfOrder(id), [id]);
  const [run, busy] = useRun(reload);
  const o = state.data;
  if (!o) return <p role="status">Loading…</p>;
  const c = o.costing || {};
  return (
    <div className="crm-panel">
      <h3>{o.number}: {o.quantity} × {o.productItemId} ({o.status})</h3><Code39 value={String(o.number)} />
      <button className="btn btn-secondary" type="button" onClick={close}>Close</button>
      {manager && <p>
        {o.status === "DRAFT" && <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.mfOrderAct(id, "release"), "Released. Components are held.")}>Release (hold components)</button>}
        {o.status === "DONE" && (o.postedEntryId ? <span className="muted">Conversion cost posted: {o.postedEntryLabel}. </span> : <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.mfOrderAct(id, "post"), "Conversion cost posted to accounting.")}>Post cost to accounting</button>)}
        {["DRAFT", "RELEASED"].includes(o.status) && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.mfOrderAct(id, "cancel"), "Cancelled.")}>Cancel</button>}
        {o.status === "IN_PROGRESS" && <button className="btn" type="button" disabled={busy} onClick={() => { let body = {}; if (o.trackSerials) { const s = window.prompt("Serial numbers, separated by commas"); if (!s) return; body = { serials: s.split(",").map((x) => x.trim()).filter(Boolean) }; } run(() => api.mfOrderAct(id, "complete", body), "Completed. Finished goods are in stock."); }}>Complete</button>}
      </p>}
      <Table title="Components" rows={(o.components || []).map((x) => ({ ...x, id: x.itemId }))} cols={[["itemId", "Item"], ["standardQty", "Planned"], ["consumed", "Used"], ["reserved", "Held"], ["consumedCost", "Cost used"]]}
        actions={(x) => manager && ["RELEASED", "IN_PROGRESS"].includes(o.status) && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const q = window.prompt(`Quantity of ${x.itemId} used`); if (q) run(() => api.mfOrderAct(id, "consume", { itemId: x.itemId, quantity: q }), "Recorded."); }}>Use material</button>} />
      <Table title="Operations" rows={(o.workOrders || []).map((w) => ({ ...w, id: w.seq }))} cols={[["seq", "#"], ["name", "Operation"], ["workCenterId", "Work centre"], ["stdMinutes", "Planned min"], ["actualMinutes", "Actual min"], ["scheduledStart", "Scheduled"], ["status", "Status"]]}
        actions={(w) => manager && <>
          {w.status === "PENDING" && ["RELEASED", "IN_PROGRESS", "DRAFT"].includes(o.status) && <button className="btn btn-secondary" type="button" onClick={() => { const start = window.prompt("Start (YYYY-MM-DDTHH:MM)", `${today()}T09:00`), end = start && window.prompt("End (YYYY-MM-DDTHH:MM)", `${today()}T17:00`); if (end) run(() => api.mfOp(id, w.seq, "schedule", { start, end }), "Scheduled."); }}>Schedule</button>}
          {w.status === "PENDING" && !w.subcontract && <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.mfOp(id, w.seq, "start"), "Started.")}>Start</button>}
          {w.status === "PENDING" && w.subcontract && ["RELEASED", "IN_PROGRESS"].includes(o.status) && <button className="btn" type="button" disabled={busy} onClick={() => { const expectedBack = window.prompt(`Send to ${w.vendor}. Expected back (YYYY-MM-DD)`, today()); if (!expectedBack) return; const poNumber = window.prompt("Purchase order number (optional)") || undefined; run(() => api.mfOp(id, w.seq, "send-out", { expectedBack, poNumber }), "Sent out."); }}>Send out</button>}
          {w.status === "AT_SUPPLIER" && <button className="btn" type="button" disabled={busy} onClick={() => { const quantity = window.prompt(`Quantity back from ${w.vendor} now (sent ${w.sentQty}, already back ${w.receivedQty || 0})`); if (quantity === null) return; const cost = window.prompt("Supplier's charge for this delivery (0 if none)", "0"); if (cost === null) return; const closeShort = window.confirm("Is this the last delivery, even if some units are missing? OK = close it and write the missing units off as scrap."); const reason = closeShort ? window.prompt("Why are units missing? (needed only if some are)") || undefined : undefined; run(() => api.mfOp(id, w.seq, "receive-back", { quantity, cost, closeShort, reason }), "Recorded."); }}>Receive back</button>}
          {w.status === "RUNNING" && <button className="btn" type="button" disabled={busy} onClick={() => { const actualMinutes = window.prompt("Minutes it took"); if (!actualMinutes) return; const body = { actualMinutes, laborMinutes: window.prompt("Labour minutes (blank = same)") || undefined, operator: window.prompt("Operator (optional)") || undefined }; if (w.subcontract) body.subcontractCost = window.prompt(`Cost charged by ${w.vendor}`) || "0"; run(() => api.mfOp(id, w.seq, "finish", body), "Finished."); }}>Finish</button>}
        </>} />
      {manager && ["RELEASED", "IN_PROGRESS"].includes(o.status) && <>
        <Form title="Quality check" fields={[{ k: "checkpoint", label: "Checkpoint", req: true }, { k: "result", label: "Result", type: "select", req: true, options: [["PASS", "Pass"], ["FAIL", "Fail"]] }, { k: "measured", label: "Measured" }, { k: "disposition", label: "If failed", type: "select", options: [["REWORK", "Rework"], ["SCRAP", "Scrap"], ["ACCEPT_AS_IS", "Accept as it is (give a reason)"]] }, { k: "scrapQty", label: "Scrap quantity", type: "number" }, { k: "reworkMinutes", label: "Rework minutes", type: "number" }, { k: "notes", label: "Notes", type: "textarea" }]} submit="Record check" busy={busy} onSubmit={(b) => run(() => api.mfOrderAct(id, "inspections", b), "Recorded.")} />
        <Form title="Other cost" fields={[{ k: "label", label: "What", req: true }, { k: "amount", label: "Amount", type: "number", req: true }]} submit="Add" busy={busy} onSubmit={(b) => run(() => api.mfOrderAct(id, "costs", b), "Added.")} />
      </>}
      <Table title="Quality checks" rows={o.inspections || []} cols={[["checkpoint", "Checkpoint"], ["result", "Result"], ["disposition", "Action"], ["scrapQty", "Scrap"], ["notes", "Notes"]]} />
      <Kv data={c} labels={{ material: "Material", labor: "Labour", machine: "Machine", overhead: "Overhead", subcontract: "Subcontract", other: "Other", total: "Total cost", goodQuantity: "Good units", unitCost: "Cost per good unit", materialVariance: "Material variance (actual minus planned)", timeVariance: "Time and rate variance (actual minus planned)" }} />
    </div>
  );
}

function Mrp() {
  const [rows, setRows] = useState(null);
  const [err, setErr] = useState("");
  return (
    <div>
      <Form title="What do I need to make this?" fields={[{ k: "productItemId", label: "Product item id", req: true }, { k: "quantity", label: "Quantity", type: "number", req: true }, { k: "warehouseId", label: "Warehouse id (blank = all)" }, { k: "expand", label: "Break sub-assemblies down to raw materials", type: "checkbox", initial: true }]} submit="Calculate" resetOnOk={false}
        onSubmit={async (b) => { try { setRows(await api.mfMrp({ productItemId: b.productItemId, quantity: b.quantity, warehouseId: b.warehouseId || undefined, expand: b.expand !== false })); setErr(""); return true; } catch (e) { setErr(e?.response?.data?.message || "Couldn't calculate."); return false; } }} />
      {err && <p role="alert">{err}</p>}
      {rows && <Table rows={rows.map((r) => ({ ...r, id: r.itemId }))} cols={[["itemId", "Item"], ["name", "Name"], ["required", "Needed"], ["available", "Available"], ["shortage", "Short by"]]} />}
    </div>
  );
}

function Capacity() {
  const [rows, setRows] = useState(null);
  return (
    <div>
      <Form title="Work centre load" fields={[{ k: "from", label: "From", type: "date", req: true }, { k: "to", label: "To", type: "date", req: true }]} submit="Show" resetOnOk={false} onSubmit={async (b) => { try { setRows(await api.mfCapacity(b.from, b.to)); return true; } catch { return false; } }} />
      {rows && <Table rows={rows} cols={[["code", "Code"], ["name", "Name"], ["capacityMinutes", "Capacity (min, weekdays)"], ["loadMinutes", "Booked (min)"], ["loadPercent", "Load %"], ["overloaded", "Over capacity", (r) => (r.overloaded ? "Yes" : "")]]} />}
    </div>
  );
}

function MfReports() {
  const [s] = usePage(() => api.mfAnalytics());
  if (!s.data) return <p>Loading…</p>;
  return <div><Kv data={s.data} labels={{ completedOrders: "Orders completed", onTimePercent: "Finished on time %", scrapPercent: "Scrap %" }} /><Bars title="Good units by product" data={s.data.goodByProduct} /><Bars title="Cost by product" data={s.data.costByProduct} /></div>;
}

/** The operator's screen: pick the work centre, see what can be worked on now, start it and finish it. Big buttons, no typing needed. */
export function ShopFloor({ wcs }) {
  const [wc, setWc] = useState("");
  const [state, reload] = usePage(() => (wc ? api.mfTerminalQueue(wc) : Promise.resolve([])), [wc]);
  const [run, busy] = useRun(reload);
  const [minutes, setMinutes] = useState({});
  const [scan, setScan] = useState("");
  const [op, setOp] = useState(null);                  // { session, operator } once someone has signed in with badge and PIN
  const [badge, setBadge] = useState(""), [pin, setPin] = useState(""), [newPin, setNewPin] = useState(""), [opErr, setOpErr] = useState(""), [opMsg, setOpMsg] = useState("");
  const session = op?.session;
  async function signIn(e) {
    e.preventDefault(); setOpErr(""); setOpMsg("");
    try { const r = await api.mfOperatorSignIn({ badge, pin }); setOp({ session: r.session, operator: r.operator }); setPin(""); setBadge(""); }
    catch (x) { setOpErr(x?.response?.data?.message || "Couldn't sign in."); setPin(""); }
  }
  async function choosePin(e) {
    e.preventDefault(); setOpErr(""); setOpMsg("");
    try { await api.mfSetPin({ badge, newPin, currentPin: pin }); setOpMsg("PIN saved. Now sign in with it."); setNewPin(""); setPin(""); }
    catch (x) { setOpErr(x?.response?.data?.message || "Couldn't save the PIN."); }
  }
  async function signOut() { try { await api.mfOperatorSignOut(session); } catch { /* the session ends by itself when idle */ } setOp(null); }
  const op3 = (id, seq, act, b) => (session ? api.mfTerminalOp(id, seq, act, b, session) : b === undefined ? api.mfTerminalOp(id, seq, act) : api.mfTerminalOp(id, seq, act, b));
  const key = (j) => `${j.orderId}:${j.seq}`;
  // a handheld scanner types the barcode and presses Enter, so a scan is just typing: the list narrows to that order
  const q = scan.trim().toUpperCase(), all = state.data || [];
  const exact = q ? all.filter((j) => String(j.number).toUpperCase() === q) : [];
  const shown = !q ? all : exact.length ? exact : all.filter((j) => String(j.number).toUpperCase().includes(q));
  return (
    <div>
      <section aria-label="Operator">
        {op ? <p>Signed in: <strong>{op.operator}</strong> <button className="btn btn-secondary" type="button" onClick={signOut}>Sign out</button></p> : <>
          <p className="muted">Scan your badge, then enter your own PIN. A PIN on its own opens nothing. If you have no PIN yet, scan your badge and choose one below.</p>
          <ScanInput label="Scan your badge" onScan={(v) => setBadge(v)} />
          <form aria-label="Operator sign-in" onSubmit={signIn}>
            <label>Badge<input aria-label="Badge" autoComplete="off" value={badge} onChange={(e) => setBadge(e.target.value.trim())} /></label>
            <label>PIN<input aria-label="PIN" type="password" inputMode="numeric" autoComplete="off" value={pin} onChange={(e) => setPin(e.target.value)} /></label>
            <button className="btn" type="submit" disabled={!badge || !pin}>Sign in</button>
          </form>
          <details><summary>Choose or change my PIN</summary>
            <form aria-label="Choose a PIN" onSubmit={choosePin}>
              <label>New PIN (6 to 10 digits)<input aria-label="New PIN" type="password" inputMode="numeric" autoComplete="off" value={newPin} onChange={(e) => setNewPin(e.target.value)} /></label>
              <p className="muted">Changing an existing PIN needs the current one in the PIN box above.</p>
              <button className="btn" type="submit" disabled={!badge || !newPin}>Save my PIN</button>
            </form>
          </details>
          {opErr && <p role="alert" className="crm-error">{opErr}</p>}{opMsg && <p role="status">{opMsg}</p>}
        </>}
      </section>
      <label>Work centre<select value={wc} onChange={(e) => { setWc(e.target.value); setScan(""); }}><option value="">Choose…</option>{wcs.map((w) => <option key={w.id} value={w.id}>{w.code} {w.name}</option>)}</select></label>
      {wc && <label>Scan or type an order number<input value={scan} onChange={(e) => setScan(e.target.value)} onKeyDown={(e) => { if (e.key === "Enter") { e.preventDefault(); e.target.select(); } }} autoComplete="off" /></label>}
      {!wc ? <p>Choose where you are working.</p> : !state.data || state.data.length === 0 ? <p>Nothing is waiting at this work centre.</p> : shown.length === 0 ? <p>No job for order "{scan.trim()}" is waiting at this work centre.</p> : (
        <ul style={{ listStyle: "none", padding: 0, display: "grid", gap: 12 }}>
          {shown.map((j) => (
            <li key={key(j)} className="crm-panel" style={{ padding: 16 }}>
              <h3 style={{ margin: 0 }}>{j.number}: {j.operation}</h3>
              <p>Quantity {j.quantity}. Planned {j.standardMinutes} min.{j.scheduledStart ? ` Scheduled ${j.scheduledStart.replace("T", " ")}.` : ""}{j.status === "RUNNING" ? ` Running${j.operator ? ` (${j.operator})` : ""}.` : ""}</p>
              {j.status === "PENDING"
                ? <button className="btn btn-primary" type="button" style={{ fontSize: 20, padding: "14px 28px" }} disabled={busy} onClick={() => run(() => op3(j.orderId, j.seq, "start"), "Started.")}>Start</button>
                : <>
                  <label>Minutes (leave empty to use the time since start)<input type="number" min={1} value={minutes[key(j)] || ""} onChange={(e) => setMinutes({ ...minutes, [key(j)]: e.target.value })} /></label>{" "}
                  <button className="btn btn-primary" type="button" style={{ fontSize: 20, padding: "14px 28px" }} disabled={busy} onClick={() => run(() => op3(j.orderId, j.seq, "finish", minutes[key(j)] ? { actualMinutes: minutes[key(j)] } : {}), "Finished.")}>Finish</button>
                </>}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

/** Operations that are with a supplier, and whether they are late. */
export function AtSuppliers({ manager }) {
  const [state] = usePage(() => api.mfAtSuppliers(), []);
  const [pick, setPick] = useState(null);
  const rows = state.data || [];
  return <>
    <Table title="With suppliers" rows={(state.data || []).map((r) => ({ ...r, id: `${r.orderId}:${r.seq}`, lateText: r.late ? "Late" : "" }))} empty="Nothing is out with a supplier." cols={[["number", "Order"], ["operation", "Operation"], ["vendor", "Supplier"], ["poNumber", "Purchase order"], ["sentQty", "Sent"], ["expectedBack", "Expected back"], ["lateText", ""]]} />
    {manager && rows.length > 0 && <label>Materials and charges for<select aria-label="Supplier job" value={pick || ""} onChange={(e) => setPick(e.target.value || null)}><option value="">Choose…</option>{rows.map((r) => <option key={`${r.orderId}:${r.seq}`} value={`${r.orderId}:${r.seq}`}>{r.number} {r.operation} at {r.vendor}</option>)}</select></label>}
    {manager && pick && <SubcontractPanel key={pick} orderId={pick.split(":")[0]} seq={Number(pick.split(":")[1])} />}
  </>;
}

/** Works out suggested labour, machine and overhead rates from yearly figures and shows each step. Nothing is saved. */
export function RateHelp({ wcs = [], onApplied }) {
  const [target, setTarget] = useState(""), [applied, setApplied] = useState("");
  const [f, setF] = useState({ people: "1", hoursPerYear: "1800", machineHoursPerYear: "3600", utilisationPercent: "80", yearlyPayAndOnCosts: "", machines: "1", yearlyMachineCosts: "", yearlyOverhead: "" });
  const [res, setRes] = useState(null), [err, setErr] = useState("");
  const set = (k) => (e) => setF({ ...f, [k]: e.target.value });
  async function apply() {
    setErr(""); setApplied("");
    const w = wcs.find((x) => x.id === target);
    try { await api.mfSaveWc(w.id, { code: w.code, name: w.name, machines: w.machines, hoursPerDay: w.hoursPerDay, pmEveryDays: w.pmEveryDays, laborCostPerHour: res.laborCostPerHour, machineCostPerHour: res.machineCostPerHour, overheadPercent: res.overheadPercent }); setApplied(`Rates saved on ${w.name}.`); onApplied?.(); }
    catch (x) { setErr(x?.response?.data?.message || "The rates weren't saved."); }
  }
  async function go(e) { e.preventDefault(); setErr(""); try { setRes(await api.mfRateHelp(f)); } catch (x) { setRes(null); setErr(x?.response?.data?.message || "Couldn't work out the rates."); } }
  const field = (k, label) => <label>{label}<input type="number" min="0" step="any" value={f[k]} onChange={set(k)} required={["people", "hoursPerYear", "machineHoursPerYear", "utilisationPercent", "machines"].includes(k)} /></label>;
  return (
    <details>
      <summary>Help me set the rates</summary>
      <form aria-label="Rate help" onSubmit={go}>
        <p className="muted">Type yearly figures for one work centre. You get suggested rates and the working; copy them into the work centre.</p>
        {field("people", "People working there")}{field("hoursPerYear", "Hours per person per year")}{field("machineHoursPerYear", "Hours per machine per year (two shifts is about double one)")}{field("utilisationPercent", "Share of that time that is productive (%)")}
        {field("yearlyPayAndOnCosts", "Yearly pay and on-costs")}{field("machines", "Machines")}{field("yearlyMachineCosts", "Yearly machine cost (depreciation, upkeep, energy, space)")}{field("yearlyOverhead", "Yearly shared overhead")}
        <button className="btn" type="submit">Work out the rates</button>
      </form>
      {err && <p role="alert" className="crm-error">{err}</p>}
      {res && <div role="status"><p>Labour {res.laborCostPerHour} per hour, machine {res.machineCostPerHour} per hour, overhead {res.overheadPercent}%.</p><ul>{res.steps.map((x, i) => <li key={i}>{x}</li>)}</ul><p className="muted">{res.note}</p>
        {wcs.length > 0 && <p><label>Copy these into work centre<select value={target} onChange={(e) => setTarget(e.target.value)}><option value="">Choose…</option>{wcs.map((w) => <option key={w.id} value={w.id}>{w.code} {w.name}</option>)}</select></label>{" "}
          <button type="button" className="btn" disabled={!target} onClick={apply}>Apply the rates</button></p>}
        {applied && <p role="status">{applied}</p>}</div>}
    </details>
  );
}
