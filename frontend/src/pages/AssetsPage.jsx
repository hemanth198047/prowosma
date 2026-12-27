import { useEffect, useState } from "react";
import PageHeader from "../components/PageHeader";
import { Bars, Code39, Form, Gate, Kv, Table, Tabs, asCsvDownload, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";
import { AssetQr, AssetRelations, DiscoveryTab, PurchaseOrdersTab } from "../components/AssetLinksPanels";
import { getAccounts } from "../api/accounting";

const TYPES = [["HARDWARE", "Hardware"], ["LICENSE", "Software licence"], ["ACCESSORY", "Accessory"], ["CONSUMABLE", "Consumable"]];

/** Asset register, check-out and return, maintenance, audits, disposal and IT service requests. Depreciation is shown and a manager can post it to accounting by month. */
export default function AssetsPage() {
  const [tab, setTab] = useState("register");
  const [filter, setFilter] = useState({ type: "", status: "", q: "" });
  const [openId, setOpenId] = useState(null);
  const [state, reload] = usePage(async () => {
    const me = await api.astMe();
    const [items, requests] = await Promise.all([api.astList(filter), api.astRequests(me.manager ? "all" : "mine")]);
    return { me, items, requests };
  }, [filter.type, filter.status, filter.q]);
  const [run, busy] = useRun(reload);
  return (
    <Gate state={state} name="Assets" flag="assets" onRetry={reload}>{({ me, items, requests }) => (
      <div className="acc-page">
        <PageHeader title="Assets and IT service" description="Register, check-out, maintenance, audits and requests. Managers can post depreciation and disposals to accounting. Discovery works from an export of your own scanning tool; Prowosma does not scan your network." />
        <Tabs tabs={[["register", "Register"], ["requests", "Service requests"], ...(me.manager ? [["audits", "Audits"], ["depreciation", "Depreciation"], ["discovery", "Discovery"], ["orders", "Purchase orders"], ["report", "Reports"]] : [])]} value={tab} onChange={setTab} />
        {tab === "register" && <>
          <div className="crm-panel" style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
            <input aria-label="Search" placeholder="Search name, tag or serial" value={filter.q} onChange={(e) => setFilter({ ...filter, q: e.target.value })} />
            <select aria-label="Type" value={filter.type} onChange={(e) => setFilter({ ...filter, type: e.target.value })}><option value="">All types</option>{TYPES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select>
            <select aria-label="Status" value={filter.status} onChange={(e) => setFilter({ ...filter, status: e.target.value })}><option value="">Any status</option>{["IN_STOCK", "ASSIGNED", "IN_REPAIR", "RETIRED", "DISPOSAL_PENDING", "DISPOSED", "LOST"].map((s) => <option key={s} value={s}>{s}</option>)}</select>
            {me.manager && <button className="btn btn-secondary" type="button" onClick={async () => asCsvDownload("assets.csv", await api.astCsv())}>Download CSV</button>}
          </div>
          {me.manager && <Form title="New asset" fields={[{ k: "type", label: "Type", type: "select", req: true, options: TYPES }, { k: "name", label: "Name", req: true }, { k: "tag", label: "Tag (blank = automatic)" }, { k: "category", label: "Category" }, { k: "serial", label: "Serial" }, { k: "location", label: "Location" }, { k: "purchaseDate", label: "Purchased", type: "date" }, { k: "purchaseCost", label: "Cost", type: "number" }, { k: "salvageValue", label: "Salvage value", type: "number" }, { k: "usefulLifeMonths", label: "Useful life (months)", type: "number" }, { k: "depreciationMethod", label: "Depreciation method", type: "select", options: [["STRAIGHT_LINE", "Straight line"], ["DECLINING_BALANCE", "Declining balance"]] }, { k: "decliningRatePct", label: "Yearly rate % (declining balance only)", type: "number" }, { k: "openingAccumulated", label: "Depreciation already charged before your books began (optional)", type: "number" }, { k: "openingThrough", label: "…up to this month (YYYY-MM)" }, { k: "warrantyEnds", label: "Warranty ends", type: "date" }, { k: "poNumber", label: "Purchase order number" }, { k: "totalSeats", label: "Seats (licences)", type: "number" }, { k: "renewalDate", label: "Renewal (licences)", type: "date" }, { k: "quantity", label: "Quantity (consumables)", type: "number" }, { k: "reorderLevel", label: "Reorder level", type: "number" }, { k: "maintenanceEveryDays", label: "Service every (days)", type: "number" }]} submit="Add asset" busy={busy} onSubmit={(b) => run(() => api.astSave(null, b), "Asset added.")} />}
          <Table rows={items} cols={[["tag", "Tag"], ["name", "Name"], ["type", "Type"], ["status", "Status"], ["assignedTo", "With"], ["location", "Where"], ["bookValue", "Book value"], ["seatsFree", "Free seats"], ["quantity", "In stock"]]} actions={(r) => <button className="btn btn-secondary" type="button" onClick={() => setOpenId(r.id)}>Open</button>} />
          {openId && <AssetPanel id={openId} me={me} run={run} busy={busy} onClose={() => setOpenId(null)} />}
        </>}
        {tab === "requests" && <>
          <Form title="New request" fields={[{ k: "kind", label: "Kind", type: "select", options: [["NEW_DEVICE", "New device"], ["REPAIR", "Repair"], ["ACCESS", "Access"], ["LICENSE", "Licence"], ["OTHER", "Other"]] }, { k: "summary", label: "Summary", req: true }, { k: "assetTag", label: "Asset tag (if any)" }, { k: "detail", label: "Details", type: "textarea" }]} submit="Send request" busy={busy} onSubmit={(b) => run(() => api.astNewRequest(b), "Request sent.")} />
          <Table title="Requests" rows={requests} cols={[["number", "Number"], ["requester", "From"], ["kind", "Kind"], ["summary", "Summary"], ["assetTag", "Asset"], ["status", "Status"], ["assignee", "Assigned to"]]}
            actions={(r) => <>
              <button className="btn btn-secondary" type="button" onClick={() => { const comment = window.prompt("Comment"); if (comment) run(() => api.astUpdateRequest(r.id, { comment }), "Comment added."); }}>Comment</button>
              {me.manager && ["IN_PROGRESS", "RESOLVED", "CLOSED"].map((s) => r.status !== s && <button key={s} className="btn btn-secondary" type="button" onClick={() => run(() => api.astUpdateRequest(r.id, { status: s, assignee: s === "IN_PROGRESS" ? window.prompt("Assign to (email)") || undefined : undefined }), "Updated.")}>{s.replace("_", " ")}</button>)}
            </>} />
        </>}
        {tab === "audits" && me.manager && <AuditTab run={run} busy={busy} />}
        {tab === "depreciation" && me.manager && <DepreciationTab />}
        {tab === "discovery" && me.manager && <DiscoveryTab />}
        {tab === "orders" && me.manager && <PurchaseOrdersTab />}
        {tab === "report" && me.manager && <ReportTab />}
      </div>
    )}</Gate>
  );
}

function AssetPanel({ id, me, run, busy, onClose }) {
  const [state, reload] = usePage(() => api.astGet(id), [id]);
  const [run2] = useRun(reload);
  if (!state.data) return <div className="crm-panel">Loading…</div>;
  const a = state.data;
  return (
    <div className="crm-panel" style={{ margin: "12px 0" }}>
      <h3>{a.tag}: {a.name} <button className="btn btn-secondary" type="button" onClick={onClose}>Close</button></h3>
      <Code39 value={a.tag} />
      <AssetQr id={id} />
      <Kv data={a} labels={{ type: "Type", status: "Status", assignedTo: "With", serial: "Serial", location: "Where", purchaseCost: "Cost", accumulatedDepreciation: "Depreciation so far (information only)", bookValue: "Book value", warrantyEnds: "Warranty ends", poNumber: "Purchase order", seatsUsed: "Seats used", totalSeats: "Seats", quantity: "In stock" }} />
      {me.manager && <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
        {["HARDWARE", "ACCESSORY", "LICENSE", "CONSUMABLE"].includes(a.type) && !(a.status === "ASSIGNED") && !["DISPOSED", "LOST", "RETIRED", "DISPOSAL_PENDING"].includes(a.status) && <button className="btn" type="button" disabled={busy} onClick={() => { const to = window.prompt("Person's email?"); if (!to) return; const body = { to }; if (a.type === "CONSUMABLE") body.quantity = window.prompt("How many?"); else if (a.type !== "LICENSE") body.dueBack = window.prompt("Due back (yyyy-mm-dd, optional)") || undefined; run2(() => api.astAction(id, "checkout", body), "Checked out."); }}>{a.type === "LICENSE" ? "Give a seat" : a.type === "CONSUMABLE" ? "Issue" : "Check out"}</button>}
        {a.type === "LICENSE" && <button className="btn btn-secondary" type="button" onClick={() => { const from = window.prompt("Whose seat to release (email)?"); if (from) run2(() => api.astAction(id, "checkin", { from }), "Seat released."); }}>Release seat</button>}
        {["HARDWARE", "ACCESSORY"].includes(a.type) && a.status === "ASSIGNED" && <button className="btn" type="button" onClick={() => { const condition = window.prompt("Condition: GOOD, DAMAGED or NEEDS_REPAIR", "GOOD"); if (condition) run2(() => api.astAction(id, "checkin", { condition }), "Returned."); }}>Return</button>}
        {a.type === "CONSUMABLE" && <button className="btn btn-secondary" type="button" onClick={() => { const quantity = window.prompt("How many added?"); if (quantity) run2(() => api.astAction(id, "stock", { quantity }), "Stock added."); }}>Add stock</button>}
        {["HARDWARE", "ACCESSORY"].includes(a.type) && <button className="btn btn-secondary" type="button" onClick={() => run2(() => api.astAction(id, "maintenance", { kind: window.prompt("SERVICE or REPAIR", "SERVICE") || "SERVICE", note: window.prompt("Note") || undefined }), "Job opened.")}>Open maintenance</button>}
        {!["DISPOSED", "DISPOSAL_PENDING"].includes(a.status) && <button className="btn btn-secondary" type="button" onClick={() => { const reason = window.prompt("Why dispose of it?"); const method = reason && window.prompt("SOLD, SCRAPPED, DONATED or RECYCLED", "SCRAPPED"); if (method) { const proceeds = window.prompt("Sale proceeds (0 if none)", "0"); if (proceeds === null) return; const buyer = window.prompt("Buyer or recipient (optional)") || undefined; const reference = window.prompt("Invoice or reference (optional)") || undefined; run2(() => api.astAction(id, "dispose", { reason, method, proceeds: proceeds || "0", buyer, reference }), "Disposal requested. A different manager must approve."); } }}>Dispose</button>}
        {a.status === "DISPOSAL_PENDING" && <><button className="btn" type="button" onClick={() => run2(() => api.astAction(id, "dispose/approve"), "Disposal approved.")}>Approve disposal</button><button className="btn btn-secondary" type="button" onClick={() => run2(() => api.astAction(id, "dispose/refuse"), "Disposal refused.")}>Refuse</button></>}
        {!["DISPOSED", "DISPOSAL_PENDING", "LOST"].includes(a.status) && <button className="btn btn-secondary" type="button" onClick={() => { const reason = window.prompt("Reason for marking it lost or retired?"); const status = reason && window.prompt("RETIRED or LOST", "RETIRED"); if (status) run2(() => api.astAction(id, "status", { status, reason }), "Updated."); }}>Retire or mark lost</button>}
      </div>}
      {a.disposal && <p>Disposal: {a.disposal.method?.toLowerCase()}, proceeds {a.disposal.proceeds}{a.disposal.buyer ? `, to ${a.disposal.buyer}` : ""}{a.disposal.entryLabel ? `. Posted as ${a.disposal.entryLabel} (book value ${a.disposal.bookValue}, ${Number(a.disposal.gainLoss) >= 0 ? "gain" : "loss"} ${Math.abs(Number(a.disposal.gainLoss))})` : ""}</p>}
      {me.manager && a.status === "DISPOSED" && a.disposal && !a.disposal.entryId && <button className="btn" type="button" onClick={() => run2(() => api.astPostDisposal(id), "Disposal posted to accounting.")}>Post disposal to accounting</button>}
      {a.poNumber && <p>Bought on purchase order {a.poNumber}.</p>}
      <AssetRelations id={id} manager={me.manager} />
      <Table title="Maintenance" rows={a.maintenance} cols={[["kind", "Kind"], ["status", "Status"], ["vendor", "Vendor"], ["note", "Note"], ["cost", "Cost"]]} actions={(m) => me.manager && m.status === "OPEN" && <button className="btn" type="button" onClick={() => run2(() => api.astCloseMaint(m.id, { cost: window.prompt("Cost (optional)") || undefined }), "Closed.")}>Close job</button>} />
      <Table title="Check-out history" rows={a.history} cols={[["at", "When"], ["to", "Person"], ["kind", "Kind"], ["dueBack", "Due"], ["returnedAt", "Returned"], ["returnCondition", "Condition"]]} />
      <Table title="Log" rows={a.log} cols={[["at", "When"], ["by", "Who"], ["action", "What"], ["note", "Note"]]} />
    </div>
  );
}

function AuditTab({ run, busy }) {
  const [state, reload] = usePage(() => api.astAudits());
  const [run2] = useRun(reload);
  const [tag, setTag] = useState("");
  return (
    <div>
      <Form title="Start audit" fields={[{ k: "name", label: "Name", req: true }, { k: "location", label: "Only this location (optional)" }]} submit="Start audit" busy={busy} onSubmit={async (b) => { const r = await run(() => api.astStartAudit(b), "Audit started."); reload(); return !!r; }} />
      {(state.data || []).map((a) => (
        <div key={a.id} className="crm-panel" style={{ margin: "8px 0" }}>
          <h4>{a.name} ({a.status})</h4>
          <p>Found {a.foundCount} of {a.expectedCount}. {a.missing.length} not found. {(a.unexpected || []).length} scanned that weren't expected here.</p>
          {a.status === "OPEN" && <>
            <input aria-label="Scan or type a tag" value={tag} onChange={(e) => setTag(e.target.value)} placeholder="Tag" />
            <button className="btn" type="button" onClick={async () => { if (await run2(() => api.astScan(a.id, tag), "Scanned.")) setTag(""); }}>Record</button>
            <button className="btn btn-secondary" type="button" onClick={() => run2(() => api.astCloseAudit(a.id), "Audit closed.")}>Close audit</button></>}
          {a.status === "CLOSED" && a.missing.length > 0 && <p>Missing: {a.missing.join(", ")}</p>}
        </div>
      ))}
    </div>
  );
}

/** Posts one finished month of straight-line depreciation to accounting. Running a month again posts nothing twice. */
function DepreciationTab() {
  const [accts, setAccts] = useState(null), [list, setList] = useState([]), [pick, setPick] = useState({ expenseAccountId: "", accumulatedAccountId: "", costAccountId: "", proceedsAccountId: "", gainLossAccountId: "" });
  const [month, setMonth] = useState(new Date(new Date().getFullYear(), new Date().getMonth() - 1, 1).toISOString().slice(0, 7));
  const [rows, setRows] = useState([]), [msg, setMsg] = useState(""), [err, setErr] = useState(""), [working, setWorking] = useState(false);
  useEffect(() => {
    let live = true;
    Promise.all([api.astDepAccounts(), getAccounts()]).then(([cur, a]) => { if (!live) return; setPick({ expenseAccountId: cur.expenseAccountId || "", accumulatedAccountId: cur.accumulatedAccountId || "", costAccountId: cur.costAccountId || "", proceedsAccountId: cur.proceedsAccountId || "", gainLossAccountId: cur.gainLossAccountId || "" }); setList(a.filter((x) => !x.group)); setAccts(true); })
      .catch(() => { if (live) setAccts(false); });
    return () => { live = false; };
  }, []);
  useEffect(() => { let live = true; api.astDepFor(month).then((r) => { if (live) setRows(r); }).catch(() => { if (live) setRows([]); }); return () => { live = false; }; }, [month, msg]);
  if (accts === null) return <p role="status">Loading…</p>;
  if (accts === false) return <p role="alert">Couldn't load the accounting accounts. Accounting may be off, or you may not have an accounting role.</p>;
  const sel = (k, label) => <label>{label}<select value={pick[k]} onChange={(e) => setPick({ ...pick, [k]: e.target.value })}><option value="">Not chosen</option>{list.map((a) => <option key={a.id} value={a.id}>{a.code} {a.name}</option>)}</select></label>;
  async function save(e) { e.preventDefault(); setErr(""); try { await api.astSaveDepAccounts(pick); setMsg("Accounts saved."); } catch (x) { setErr(x?.response?.data?.message || "The accounts weren't saved."); } }
  async function post(e) {
    e.preventDefault(); setErr(""); setWorking(true);
    try { const r = await api.astDepRun(month); setMsg(`${r.posted} posted (${r.total}), ${r.alreadyPosted} already posted, ${r.skipped} not due.`); }
    catch (x) { setMsg(""); setErr(x?.response?.data?.message || "The month wasn't posted."); } finally { setWorking(false); }
  }
  return (
    <div>
      <form aria-label="Depreciation accounts" onSubmit={save}>
        <h3>Accounts</h3>{sel("expenseAccountId", "Depreciation expense account")}{sel("accumulatedAccountId", "Accumulated depreciation account")}{sel("costAccountId", "Asset cost account (for disposals)")}{sel("proceedsAccountId", "Account that receives sale proceeds (bank or cash)")}{sel("gainLossAccountId", "Gain or loss on disposal account")}
        <button className="btn" type="submit">Save accounts</button>
      </form>
      <form aria-label="Post depreciation" onSubmit={post}>
        <h3>Post a month</h3>
        <p className="muted">Straight line from the month after purchase, over the useful life, down to the salvage value. Only a finished month can be posted, and posting it again changes nothing. Amounts are in the books' currency.</p>
        <label>Month<input type="month" value={month} onChange={(e) => { setMonth(e.target.value); setMsg(""); }} required /></label>
        <button className="btn" type="submit" disabled={working}>Post depreciation</button>
      </form>
      {err && <p role="alert" className="crm-error">{err}</p>}
      {msg && <p role="status">{msg}</p>}
      <Table title={`Posted for ${month}`} rows={rows} cols={[["tag", "Asset"], ["amount", "Amount"], ["entryLabel", "Journal"]]} />
    </div>
  );
}

function ReportTab() {
  const [state] = usePage(() => api.astReport());
  if (!state.data) return <p>Loading…</p>;
  const r = state.data;
  return (
    <div>
      <Kv data={r} labels={{ purchaseCost: "Purchase cost (not disposed or lost)", bookValue: "Book value (information only)" }} />
      <Bars title="By status" data={r.byStatus} /><Bars title="By type" data={r.byType} />
      <Table title="Warranty ending in 60 days or ended" rows={r.warrantyEndingOrEnded} cols={[["tag", "Tag"], ["name", "Name"], ["ends", "Ends"], ["expired", "Ended"]]} />
      <Table title="Licence use" rows={r.licenseUtilization} cols={[["tag", "Tag"], ["name", "Name"], ["seats", "Seats"], ["used", "Used"]]} />
      <Table title="Licence renewals in 90 days" rows={r.licenseRenewalsDue} cols={[["tag", "Tag"], ["name", "Name"], ["renewsOn", "Renews"]]} />
      <Table title="Overdue returns" rows={r.overdueReturns} cols={[["tag", "Tag"], ["to", "With"], ["dueBack", "Was due"]]} />
      <Table title="Consumables to reorder" rows={r.lowConsumables} cols={[["tag", "Tag"], ["name", "Name"], ["quantity", "In stock"]]} />
      <Table title="Maintenance due in 30 days" rows={r.maintenanceDue} cols={[["tag", "Tag"], ["name", "Name"], ["dueOn", "Due"], ["overdue", "Overdue"]]} />
    </div>
  );
}
