import { useEffect, useRef, useState } from "react";
import PageHeader from "../components/PageHeader";
import { Bars, Form, Gate, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";

const today = () => new Date().toISOString().slice(0, 10);
const lines = (s) => (s || "").split("\n").map((x) => x.trim()).filter(Boolean);

/** Field service: dispatch for managers, a my-jobs view for technicians, contracts, deliveries and results. Route optimisation and map providers are not connected. */
export default function FieldServicePage() {
  const [state, reload] = usePage(async () => { const me = await api.fsMe(); const jobs = await api.fsJobs(); return { me, jobs }; });
  const [run, busy] = useRun(reload);
  const [tab, setTab] = useState("jobs");
  return (
    <Gate state={state} name="Field service" flag="fieldservice" onRetry={reload}>{({ me, jobs }) => (
      <div className="acc-page">
        <PageHeader title="Field service and deliveries" description="Jobs, technicians, dispatch, parts, customer sign-off, contracts and deliveries. A customer signs off by typing their name. Location is shared only when a technician turns it on, and only during a job. Charges are drafts for your billing; nothing is posted." />
        <Tabs tabs={me.manager ? [["jobs", "Jobs"], ["today", "My day"], ["techs", "Technicians"], ["contracts", "Contracts"], ["deliveries", "Deliveries"], ["map", "Locations"], ["reports", "Results"]] : [["jobs", "My jobs"], ["today", "My day"], ["deliveries", "My deliveries"]]} value={tab} onChange={setTab} />
        {tab === "jobs" && <Jobs jobs={jobs} manager={me.manager} run={run} busy={busy} reload={reload} />}
        {tab === "today" && <Day manager={me.manager} />}
        {tab === "techs" && <Techs run={run} busy={busy} />}
        {tab === "contracts" && <Contracts run={run} busy={busy} reload={reload} />}
        {tab === "deliveries" && <Deliveries manager={me.manager} run={run} busy={busy} />}
        {tab === "map" && <Locations />}
        {tab === "reports" && <Results />}
      </div>
    )}</Gate>
  );
}

function Jobs({ jobs, manager, run, busy, reload }) {
  const [sel, setSel] = useState(null);
  return (
    <div>
      {manager && <Form title="New job" fields={[{ k: "title", label: "What needs doing", req: true }, { k: "customerName", label: "Customer", req: true }, { k: "customerPhone", label: "Phone" }, { k: "address", label: "Address", req: true }, { k: "area", label: "Area or postcode (matches a territory)" }, { k: "kind", label: "Kind", type: "select", options: [["REPAIR", "Repair"], ["INSTALL", "Install"], ["INSPECTION", "Inspection"], ["PREVENTIVE", "Preventive"]] }, { k: "priority", label: "Priority", type: "select", options: [["NORMAL", "Normal"], ["LOW", "Low"], ["HIGH", "High"], ["URGENT", "Urgent"]] }, { k: "requiredSkills", label: "Skills needed (comma separated)" }, { k: "estimatedMinutes", label: "Estimated minutes", type: "number" }, { k: "checklist", label: "Checklist, one per line", type: "textarea" }, { k: "description", label: "Details", type: "textarea" }]} submit="Create job" busy={busy} onSubmit={(b) => run(() => api.fsCreateJob({ ...b, checklist: lines(b.checklist).join(",") }), "Job created.")} />}
      <Table rows={jobs} cols={[["number", "Job"], ["title", "Title"], ["customerName", "Customer"], ["priority", "Priority"], ["status", "Status"], ["technicianName", "Technician"], ["scheduledStart", "When"]]} actions={(j) => <button className="btn btn-secondary" type="button" onClick={() => setSel(j.id)}>Open</button>} empty="No jobs." />
      {sel && <JobDetail id={sel} manager={manager} close={() => { setSel(null); reload(); }} />}
    </div>
  );
}

function JobDetail({ id, manager, close }) {
  const [state, reload] = usePage(() => api.fsJob(id), [id]);
  const [run, busy] = useRun(reload);
  const [sug, setSug] = useState(null);
  const j = state.data;
  if (!j) return <p role="status">Loading…</p>;
  const f = j.cost || {};
  return (
    <div className="crm-panel">
      <h3>{j.number}: {j.title} ({j.status})</h3>
      <button className="btn btn-secondary" type="button" onClick={close}>Close</button>
      <p>{j.customerName} {j.customerPhone} · {j.address} · {j.kind}, {j.priority}. Skills: {(j.requiredSkills || []).join(", ") || "none"}. {j.description}</p>
      {manager && ["NEW", "SCHEDULED"].includes(j.status) && <div>
        <Form title="Schedule" fields={[{ k: "start", label: "Start (YYYY-MM-DDTHH:MM)", req: true, initial: `${today()}T09:00` }, { k: "technicianEmail", label: "Technician email" }]} submit="Find who's free" resetOnOk={false} onSubmit={async (b) => { try { setSug({ start: b.start, rows: await api.fsSuggest(id, b.start), email: b.technicianEmail }); if (b.technicianEmail) await run(() => api.fsJobAct(id, "assign", { start: b.start, technicianEmail: b.technicianEmail }), "Assigned."); return true; } catch { return false; } }} />
        {sug && <Table title="Technicians" rows={sug.rows.map((r) => ({ ...r, id: r.email }))} cols={[["name", "Name"], ["email", "Email"], ["available", "Free", (r) => (r.available ? "Yes" : "No")], ["inTerritory", "In territory", (r) => (r.inTerritory ? "Yes" : "No")], ["reason", "Note"]]} actions={(r) => r.available && <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.fsJobAct(id, "assign", { start: sug.start, technicianEmail: r.email }), "Assigned.")}>Assign</button>} />}
      </div>}
      <p>
        {manager && j.status === "SCHEDULED" && <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.fsJobAct(id, "dispatch"), "Dispatched.")}>Dispatch</button>}
        {j.status === "DISPATCHED" && <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.fsJobAct(id, "en-route"), "On the way.")}>I'm on my way</button>}
        {j.status === "EN_ROUTE" && <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.fsJobAct(id, "on-site"), "Arrived.")}>I've arrived</button>}
        {manager && !["DONE", "CANCELLED"].includes(j.status) && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const reason = window.prompt("Why cancel?"); if (reason) run(() => api.fsJobAct(id, "cancel", { reason }), "Cancelled."); }}>Cancel job</button>}
      </p>
      {(j.checklist || []).length > 0 && <fieldset><legend>Checklist</legend>{j.checklist.map((i, n) => <label key={n} style={{ display: "block" }}><input type="checkbox" checked={!!i.done} disabled={j.status !== "ON_SITE" || busy} onChange={(e) => run(() => api.fsJobAct(id, `checklist/${n}`, { done: e.target.checked }))} /> {i.label}</label>)}</fieldset>}
      <Table title="Parts used" rows={(j.parts || []).map((p, n) => ({ ...p, id: n }))} cols={[["name", "Part"], ["quantity", "Qty"], ["sellPrice", "Price each"]]} />
      {j.status === "ON_SITE" && <>
        <Form title="Use a part" fields={[{ k: "itemId", label: "Inventory item id", req: true }, { k: "warehouseId", label: "Warehouse id", req: true }, { k: "quantity", label: "Quantity", type: "number", req: true }, { k: "sellPrice", label: "Price to charge each", type: "number" }]} submit="Record" busy={busy} onSubmit={(b) => run(() => api.fsJobAct(id, "parts", b), "Recorded. Stock reduced.")} />
        <Form title="Finish and get the customer's sign-off" fields={[{ k: "laborMinutes", label: "Minutes worked", type: "number", req: true }, { k: "report", label: "Service report", type: "textarea", req: true }, { k: "customerName", label: "Customer types their name to accept the work", req: true }]} submit="Complete job" busy={busy} onSubmit={(b) => run(() => api.fsJobAct(id, "complete", b), "Job completed.")} />
      </>}
      {j.status === "DONE" && <>
        <p><strong>Report:</strong> {j.report} — accepted by {j.acknowledgedBy}. Travel {j.travelMinutes ?? 0} min, work {j.laborMinutes} min.</p>
        {manager && <><Kv data={f} labels={{ laborCost: "Labour cost", partsCost: "Parts cost", partsPrice: "Parts price", labourCharge: "Labour charge", billable: "To bill", margin: "Margin", covered: "Under a contract" }} />
          {j.invoiceStatus !== "INVOICED" ? <>
            <button className="btn" type="button" disabled={busy} onClick={async () => { const labourCharge = window.prompt("Labour charge for the customer (0 if covered)", "0"); if (labourCharge === null) return; const d = await run(() => api.fsJobAct(id, "invoice-draft", { labourCharge })); if (d) window.alert(`${d.lines.map((l) => `${l.description}: ${l.amount}`).join("\n")}\nTotal ${d.total}\n${d.note}`); }}>Invoice draft</button>
            <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const reference = window.prompt("Invoice number you used"); if (reference) run(() => api.fsJobAct(id, "invoiced", { reference }), "Marked invoiced."); }}>Mark invoiced</button></> : <p>Invoiced as {j.invoiceRef}.</p>}</>}
      </>}
    </div>
  );
}

function Day({ manager }) {
  const [day, setDay] = useState(today());
  const [email, setEmail] = useState("");
  const [s] = usePage(() => api.fsRoute(day, manager && email ? email : undefined), [day, email]);
  const [sharing, setSharing] = useState(false);
  const timer = useRef(null);
  useEffect(() => () => clearInterval(timer.current), []);
  const share = async (on) => {
    try { await api.fsSharing(on); setSharing(on); clearInterval(timer.current); if (on && navigator.geolocation) { const send = () => navigator.geolocation.getCurrentPosition((p) => api.fsPing(p.coords.latitude, p.coords.longitude).catch(() => {}), () => {}); send(); timer.current = setInterval(send, 60000); } } catch { /* not a technician */ }
  };
  return (
    <div>
      <label>Day <input type="date" value={day} onChange={(e) => setDay(e.target.value)} /></label>
      {manager && <label>Technician email <input value={email} onChange={(e) => setEmail(e.target.value)} /></label>}
      <p><label><input type="checkbox" checked={sharing} onChange={(e) => share(e.target.checked)} /> Share my location with dispatch while I'm on a job (you can stop any time)</label></p>
      <Table title="Stops in time order" rows={s.data || []} cols={[["time", "Time"], ["number", "Job"], ["customer", "Customer"], ["address", "Address"], ["status", "Status"], ["mapLink", "Map", (r) => <a href={r.mapLink} target="_blank" rel="noreferrer">Open map</a>]]} empty="Nothing scheduled." />
      <p>Stops are listed in time order. Shortest-route planning is not built.</p>
    </div>
  );
}

function Techs({ run, busy }) {
  const [t, reload] = usePage(async () => ({ techs: await api.fsTechs(), terr: await api.fsTerritories() }));
  const [r2] = useRun(reload);
  if (!t.data) return <p>Loading…</p>;
  const { techs, terr } = t.data;
  return (
    <div>
      <Form title="New territory" fields={[{ k: "name", label: "Name", req: true }, { k: "areas", label: "Areas or postcodes (comma separated)" }]} submit="Add" busy={busy} onSubmit={(b) => r2(() => api.fsAddTerritory(b), "Added.")} />
      <Form title="New technician" fields={[{ k: "email", label: "Their login email", type: "email", req: true }, { k: "name", label: "Name", req: true }, { k: "skills", label: "Skills (comma separated)" }, { k: "territoryIds", label: "Territories", type: "select", options: terr.map((x) => [x.id, x.name]) }, { k: "hourlyCost", label: "Cost per hour", type: "number" }, { k: "workStart", label: "Starts work (HH:MM)", initial: "09:00" }, { k: "workEnd", label: "Ends work (HH:MM)", initial: "17:00" }]} submit="Add" busy={busy} onSubmit={(b) => r2(() => api.fsSaveTech(null, { ...b, territoryIds: b.territoryIds ? [b.territoryIds] : [] }), "Added.")} />
      <Table rows={techs} cols={[["name", "Name"], ["email", "Email"], ["skills", "Skills", (x) => (x.skills || []).join(", ")], ["hourlyCost", "Cost/h"], ["workStart", "From"], ["workEnd", "To"], ["shareLocation", "Sharing location", (x) => (x.shareLocation ? "Yes" : "No")]]} actions={(x) => <button className="btn btn-secondary" type="button" onClick={() => { const from = window.prompt("Time off from (YYYY-MM-DD)"), to = from && window.prompt("To (YYYY-MM-DD)", from); if (to) r2(() => api.fsTimeOff(x.id, { from, to }), "Recorded."); }}>Time off</button>} />
    </div>
  );
}

function Contracts({ run, busy, reload }) {
  const [s, rel] = usePage(() => api.fsContracts());
  const [r2] = useRun(() => { rel(); reload(); });
  return (
    <div>
      <Form title="New service contract" fields={[{ k: "title", label: "What is serviced", req: true }, { k: "customerName", label: "Customer", req: true }, { k: "address", label: "Address", req: true }, { k: "everyDays", label: "Visit every (days)", type: "number", req: true }, { k: "startsOn", label: "Starts", type: "date", req: true }, { k: "endsOn", label: "Ends", type: "date", req: true }, { k: "requiredSkills", label: "Skills" }, { k: "checklist", label: "Checklist, one per line", type: "textarea" }]} submit="Add" busy={busy} onSubmit={(b) => r2(() => api.fsSaveContract(null, { ...b, checklist: lines(b.checklist) }), "Contract added.")} />
      <button className="btn" type="button" disabled={busy} onClick={() => r2(() => api.fsGenerate(14), "Preventive visits within 14 days have been created.")}>Create due preventive visits</button>
      <Table rows={s.data || []} cols={[["customerName", "Customer"], ["title", "Service"], ["everyDays", "Every (days)"], ["startsOn", "From"], ["endsOn", "To"], ["lastServiceOn", "Last visit"], ["active", "Active", (c) => (c.active ? "Yes" : "No")]]} />
    </div>
  );
}

function Deliveries({ manager, run, busy }) {
  const [s, reload] = usePage(() => api.fsDeliveries());
  const [r2] = useRun(reload);
  return (
    <div>
      {manager && <Form title="New delivery" fields={[{ k: "customerName", label: "Customer", req: true }, { k: "address", label: "Address", req: true }, { k: "description", label: "What is being delivered", req: true }, { k: "reference", label: "Reference (order number)" }, { k: "driverEmail", label: "Driver email" }, { k: "plannedOn", label: "Date", type: "date", req: true }]} submit="Add" busy={busy} onSubmit={(b) => r2(() => api.fsAddDelivery(b), "Added.")} />}
      <Table rows={s.data || []} cols={[["number", "Delivery"], ["customerName", "Customer"], ["address", "Address"], ["plannedOn", "Date"], ["status", "Status"], ["receivedBy", "Received by"]]} actions={(d) => <>
        {d.status === "PLANNED" && <button className="btn" type="button" onClick={() => r2(() => api.fsDeliveryAct(d.id, "out"), "Out for delivery.")}>Out for delivery</button>}
        {d.status === "OUT_FOR_DELIVERY" && <><button className="btn" type="button" onClick={() => { const receivedBy = window.prompt("Name of the person who received it"); if (receivedBy) r2(() => api.fsDeliveryAct(d.id, "delivered", { receivedBy, note: window.prompt("Note (optional)") || undefined }), "Delivered."); }}>Delivered (proof)</button><button className="btn btn-secondary" type="button" onClick={() => { const note = window.prompt("What went wrong?"); if (note) r2(() => api.fsDeliveryAct(d.id, "failed", { note }), "Recorded."); }}>Couldn't deliver</button></>}
        {manager && d.status === "FAILED" && <button className="btn btn-secondary" type="button" onClick={() => r2(() => api.fsDeliveryAct(d.id, "retry"), "Planned again.")}>Try again</button>}</>} />
    </div>
  );
}

function Locations() {
  const [s, reload] = usePage(() => api.fsLocations());
  return <div><button className="btn btn-secondary" type="button" onClick={reload}>Refresh</button><Table title="Technicians who are sharing their location now" rows={(s.data || []).map((x) => ({ ...x, id: x.email }))} cols={[["name", "Name"], ["at", "Last seen"], ["lat", "Latitude"], ["lng", "Longitude"], ["map", "Map", (x) => <a href={`https://www.openstreetmap.org/?mlat=${x.lat}&mlon=${x.lng}#map=15/${x.lat}/${x.lng}`} target="_blank" rel="noreferrer">Open</a>]]} empty="Nobody is sharing." /></div>;
}

function Results() {
  const [s] = usePage(() => api.fsAnalytics());
  if (!s.data) return <p>Loading…</p>;
  const d = s.data;
  return <div><Kv data={d} labels={{ jobs: "Jobs", open: "Open now", billable: "To bill", cost: "Cost", margin: "Margin" }} /><Bars title="Jobs done by technician" data={d.doneByTechnician} /><Bars title="Minutes worked" data={d.minutesByTechnician} /><Bars title="Margin by technician" data={d.marginByTechnician} /></div>;
}
