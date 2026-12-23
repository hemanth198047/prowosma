import { useState } from "react";
import { Link } from "react-router-dom";
import PageHeader from "../components/PageHeader";
import { Form, Gate, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";

const label = (t) => t.replace(/_/g, " ").toLowerCase().replace(/^./, (c) => c.toUpperCase());

/** Business processes as ordered step lists, one per anchor. Most steps are ticked by people; two real links between modules exist (shop order to delivery, incident to bug). */
export default function WorkflowsPage() {
  const [tab, setTab] = useState("active");
  const [state, reload] = usePage(async () => ({ me: await api.flMe(), defs: await api.flDefs() }));
  return (
    <Gate state={state} name="Business workflows" flag="flows" onRetry={reload}>{({ me, defs }) => (
      <div className="acc-page">
        <PageHeader title="Business workflows" description="Follow a process from first step to last. Each process can be started only once for the same order, deal or purchase. Most steps are ticked by a person; steps without a page in this product are done elsewhere and recorded here. Nothing posts to accounting." />
        <Tabs tabs={[["active", "Processes"], ["links", "Links between modules"], ["limits", "Limits"]]} value={tab} onChange={setTab} />
        {tab === "active" && <Processes defs={defs} />}
        {tab === "links" && <Links manager={me.manager} />}
        {tab === "limits" && <Limits />}
      </div>
    )}</Gate>
  );
}

function Processes({ defs }) {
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
        <Table rows={(open.stages || []).map((st, n) => ({ ...st, id: n, n }))} cols={[["name", "Step"], ["state", "State"], ["by", "By"], ["note", "Note"]]}
          actions={(st) => <>{st.page && <Link className="btn btn-secondary" to={st.page}>Go to page</Link>}{open.status === "ACTIVE" && st.state === "PENDING" && <><button className="btn btn-secondary" type="button" disabled={busy} onClick={async () => { const note = window.prompt("Note (optional)") || undefined; const r = await run(() => api.flStep(open.id, st.n, { note }), "Step done."); if (r) setOpen(r); }}>Done</button> <button className="btn btn-secondary" type="button" disabled={busy} onClick={async () => { const note = window.prompt("Why is it skipped?"); if (!note) return; const r = await run(() => api.flStep(open.id, st.n, { skip: true, note }), "Skipped."); if (r) setOpen(r); }}>Skip</button></>}</>} />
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
