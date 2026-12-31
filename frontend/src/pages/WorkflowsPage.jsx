import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import PageHeader from "../components/PageHeader";
import { Form, Gate, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";

const label = (t) => String(t ?? "").replace(/_/g, " ").toLowerCase().replace(/^./, (c) => c.toUpperCase());

/** Business processes as ordered step lists, one per anchor. Most steps are ticked by people; two real links between modules exist (shop order to delivery, incident to bug). */
export default function WorkflowsPage() {
  const [tab, setTab] = useState("active");
  const [state, reload] = usePage(async () => ({ me: await api.flMe(), defs: await api.flDefs() }));
  return (
    <Gate state={state} name="Business workflows" flag="flows" onRetry={reload}>{({ me, defs }) => (
      <div className="acc-page">
        <PageHeader title="Business workflows" description="Follow a process from first step to last. Each process can be started only once for the same order, deal or purchase. Steps marked as checked are proven by a record in recruitment, payroll, performance, the service desk, quotes or contracts. The other steps are ticked by a person; steps without a page in this product are done elsewhere and recorded here. Nothing posts to accounting." />
        <Tabs tabs={[["active", "Processes"], ["links", "Links between modules"], ["limits", "Limits"]]} value={tab} onChange={setTab} />
        {tab === "active" && <Processes defs={defs} manager={me.manager} />}
        {tab === "links" && <Links manager={me.manager} />}
        {tab === "limits" && <Limits />}
      </div>
    )}</Gate>
  );
}

const REF_LABELS = [["requisitionId", "Requisition"], ["applicationId", "Application"], ["employeeId", "Employee"], ["ticketId", "Ticket"], ["quoteId", "Quote"], ["contractId", "Contract"], ["purchaseOrderId", "Purchase order"], ["expenseClaimId", "Expense claim"], ["salesOrderId", "Shop order"], ["productionOrderId", "Production order"], ["meetingId", "Meeting"], ["goalId", "Goal"], ["projectId", "Project"], ["invoiceId", "Invoice"]];
const KIND_OF = { requisitionId: "requisition", applicationId: "application", employeeId: "employee", ticketId: "ticket", quoteId: "quote", contractId: "contract", purchaseOrderId: "purchase_order", expenseClaimId: "expense_claim", salesOrderId: "sales_order", productionOrderId: "production_order", meetingId: "meeting", goalId: "goal", projectId: "project", invoiceId: "invoice" };
const RESULT_TEXT = {  FOUND: "Found", NOT_FOUND: "Not yet", NEEDS_REF: "Needs a linked record", NO_ACCESS: "No access" };

/** Records in other modules that prove steps of this process: link them, see what each module says, and tick what is proven. Nothing is created or changed in those modules. */
function Evidence({ open, setOpen, manager, run, busy }) {
  const [checks, setChecks] = useState(null);
  const [refs, setRefs] = useState({});
  const [options, setOptions] = useState({});
  useEffect(() => {
    let live = true;
    (async () => { const next = {}; for (const [k] of REF_LABELS) { try { next[k] = await api.flRecords(KIND_OF[k]); } catch (e) { next[k] = null; } } if (live) setOptions(next); })();
    return () => { live = false; };
  }, [open.id]);
  const load = async () => { try { const c = await api.flChecks(open.id); setChecks(c); setRefs(c.refs || {}); } catch (e) { setChecks({ checks: [], refs: {} }); } };
  useEffect(() => { load(); }, [open.id, open.stages]);
  if (!checks || checks.checks.length === 0 && Object.keys(checks.refs || {}).length === 0 && !["HIRE_TO_RETIRE", "SUPPORT_TO_RESOLUTION", "LEAD_TO_CASH"].includes(open.type)) return null;
  const used = REF_LABELS.filter(([k]) => ({ HIRE_TO_RETIRE: ["requisitionId", "applicationId", "employeeId"], SUPPORT_TO_RESOLUTION: ["ticketId"], LEAD_TO_CASH: ["quoteId", "contractId", "projectId", "invoiceId"], PROCURE_TO_PAY: ["purchaseOrderId"], EXPENSE_TO_REIMBURSEMENT: ["expenseClaimId"], ORDER_TO_DELIVERY: ["salesOrderId", "invoiceId"], MANUFACTURING: ["productionOrderId"], MEETING_TO_EXECUTION: ["meetingId"], GOAL_TO_RESULT: ["goalId", "projectId"] }[open.type] || []).includes(k));
  return (
    <section aria-label="Linked records">
      <h4>Linked records</h4>
      <p className="muted">Some steps are proven by a record in another module. Link the record, then tick what the module confirms. This only reads; nothing is created or changed there.</p>
      {open.status === "ACTIVE" && <form onSubmit={async (e) => { e.preventDefault(); const r = await run(() => api.flSetRefs(open.id, refs), "Linked."); if (r) { setOpen(r); load(); } }}>
        {used.map(([k, l]) => <label key={k}>{l} {options[k] === null ? <span className="muted">You can't list these records.</span> : <select value={refs[k] || ""} onChange={(e) => setRefs({ ...refs, [k]: e.target.value })}><option value="">Not linked</option>{(options[k] || []).map((o) => <option key={o.id} value={o.id}>{o.label}</option>)}{refs[k] && !(options[k] || []).some((o) => o.id === refs[k]) && <option value={refs[k]}>Linked record</option>}</select>}</label>)}
        <button className="btn btn-secondary" type="submit" disabled={busy}>Save links</button>
        <button className="btn btn-secondary" type="button" disabled={busy} onClick={async () => { const r = await run(() => api.flSync(open.id), "Checked."); if (r) { setOpen(r.process); load(); } }}>Tick what the modules prove</button>
      </form>}
      <Table rows={(checks.checks || []).map((c) => ({ ...c, id: c.index, shown: RESULT_TEXT[c.result] || c.result }))} cols={[["name", "Step"], ["shown", "Module says"], ["detail", "Detail"]]}
        actions={(c) => manager && open.status === "ACTIVE" && c.stepState === "PENDING" && c.result !== "FOUND" ? <button className="btn btn-secondary" type="button" disabled={busy} onClick={async () => { const note = window.prompt("Why is this step done without its record?"); if (!note) return; const r = await run(() => api.flStep(open.id, c.index, { override: true, note }), "Step done."); if (r) setOpen(r); }}>Done without the record</button> : null} />
    </section>
  );
}

function Processes({ defs, manager }) {
  const [f, setF] = useState({ type: "", status: "ACTIVE" });
  const [s, reload] = usePage(() => api.flList(f.type, f.status), [f.type, f.status]);
  const [run, busy] = useRun(reload);
  const [open, setOpen] = useState(null);
  const show = async (id) => setOpen(await api.flGet(id));
  return (
    <div>
      <Form title="Start a process" fields={[{ k: "type", label: "Process", type: "select", req: true, options: defs.map((d) => [d.type, label(d.type)]) }, { k: "anchor", label: "Order, deal or PO reference", req: true }, { k: "title", label: "Title" }]} submit="Start" busy={busy} onSubmit={async (b) => { const r = await run(() => api.flStart(b), "Started."); if (r) setOpen(r); }} />
      <p><label>Process <select value={f.type} onChange={(e) => setF({ ...f, type: e.target.value })}><option value="">All</option>{defs.map((d) => <option key={d.type} value={d.type}>{label(d.type)}</option>)}</select></label> <label>Status <select value={f.status} onChange={(e) => setF({ ...f, status: e.target.value })}><option value="">All</option><option>ACTIVE</option><option>COMPLETE</option><option>CANCELLED</option></select></label></p>
      <Table rows={s.data || []} cols={[["type", "Process"], ["anchor", "Reference"], ["title", "Title"], ["progress", "Steps done"], ["status", "Status"], ["owner", "Owner"]]} actions={(i) => <button className="btn btn-secondary" type="button" onClick={() => show(i.id)}>Open</button>} />
      {open && <div className="crm-panel"><h3>{label(open.type)}: {open.anchor} ({open.status})</h3>
        {open.autoSyncError && <p role="alert" style={{ color: "#b45309" }}>The automatic catch-up could not finish: {open.autoSyncError}. It tries again on its own; you can also press "Tick what the modules prove".</p>}
        <Table rows={(open.stages || []).map((st, n) => ({ ...st, by: st.auto ? `${st.by} (automatic)` : st.by, id: n, n }))} cols={[["name", "Step"], ["state", "State"], ["by", "By"], ["note", "Note"], ["evidence", "Proof"]]}
          actions={(st) => <>{st.page && <Link className="btn btn-secondary" to={st.page}>Go to page</Link>}{open.status === "ACTIVE" && st.state === "PENDING" && <><button className="btn btn-secondary" type="button" disabled={busy} onClick={async () => { const note = window.prompt("Note (optional)") || undefined; const r = await run(() => api.flStep(open.id, st.n, { note }), "Step done."); if (r) setOpen(r); }}>Done</button> <button className="btn btn-secondary" type="button" disabled={busy} onClick={async () => { const note = window.prompt("Why is it skipped?"); if (!note) return; const r = await run(() => api.flStep(open.id, st.n, { skip: true, note }), "Skipped."); if (r) setOpen(r); }}>Skip</button></>}</>} />
        <Evidence open={open} setOpen={setOpen} manager={manager} run={run} busy={busy} />
        {(open.links || []).map((l, n) => <p key={n}>{l.text} {l.page && <Link to={l.page}>Open</Link>}</p>)}
        {open.status === "ACTIVE" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={async () => { const reason = window.prompt("Reason for cancelling"); if (reason) { const r = await run(() => api.flCancel(open.id, reason), "Cancelled."); if (r) setOpen(r); } }}>Cancel process</button>} <button className="btn btn-secondary" type="button" onClick={() => setOpen(null)}>Close</button></div>}
    </div>
  );
}

function Links({ manager }) {
  const [s, reload] = usePage(() => (manager ? api.flBridges() : []));
  const [run, busy] = useRun(reload);
  if (!manager) return <p>Only managers can create these.</p>;
  return (
    <div>
      <Form title="Shop order to delivery (creates one delivery per order)" fields={[{ k: "orderId", label: "Order id", req: true }, { k: "plannedOn", label: "Planned date", type: "date", req: true }, { k: "driverEmail", label: "Driver email" }]} submit="Create delivery" busy={busy} onSubmit={({ orderId, ...b }) => run(() => api.flOrderToDelivery(orderId, b), "Delivery created.")} />
      <Form title="Incident to bug (raises one bug per incident)" fields={[{ k: "incidentId", label: "Incident id", req: true }, { k: "projectId", label: "Project id", req: true }]} submit="Raise bug" busy={busy} onSubmit={(b) => run(() => api.flIncidentToBug(b.incidentId, b.projectId), "Bug raised.")} />
      <Table title="Links made" rows={s.data || []} cols={[["kind", "Kind"], ["source", "From"], ["targetNumber", "Created"], ["by", "By"]]} />
    </div>
  );
}

function Limits() {
  const [s] = usePage(() => api.flLimits());
  return <Table rows={(s.data || []).map((x, n) => ({ ...x, id: n }))} cols={[["item", "Item"], ["note", "Note"]]} />;
}
