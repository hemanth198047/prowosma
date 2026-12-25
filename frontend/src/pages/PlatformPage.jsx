import { useState } from "react";
import PageHeader from "../components/PageHeader";
import DataGrid from "../components/DataGrid";
import { Form, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";
import * as saas from "../api/saas";

/** Platform owner console. Separate from each customer's own admin screens. Shows workspace names, owners, member counts, plans and status, and never customers' business records. */
export default function PlatformPage() {
  const [tab, setTab] = useState("tenants");
  const [state, reload] = usePage(() => api.pfMe());
  if (state.loading) return <p>Loading…</p>;
  if (!state.data?.owner) return <div className="acc-page"><PageHeader title="Platform administration" description="This area is for the people who run the Prowosma platform." /><p>{state.data && !state.data.configured ? "No platform owners are configured on this server." : "You don't have access to this area."}</p></div>;
  return (
    <div className="acc-page">
      <PageHeader title="Platform administration" description="Workspaces, plans, notices and system health for the platform owners. Plans and revenue figures are records and estimates: nothing is charged by this product." />
      <Tabs tabs={[["tenants", "Workspaces"], ["plans", "Plans and coupons"], ["metrics", "Metrics"], ["notices", "Notices"], ["health", "Health and performance"], ["owners", "Platform owners"], ["support", "Support"], ["rollouts", "Releases"], ["audit", "Audit"], ["limits", "Limits"]]} value={tab} onChange={setTab} />
      {tab === "tenants" && <Tenants />}
      {tab === "plans" && <Plans />}
      {tab === "metrics" && <Metrics />}
      {tab === "notices" && <Notices />}
      {tab === "health" && <Health />}
      {tab === "owners" && <Owners />}
      {tab === "support" && <SupportDesk />}
      {tab === "rollouts" && <Rollouts />}
      {tab === "audit" && <AuditTab />}
      {tab === "limits" && <LimitsTab />}
    </div>
  );
}

function Tenants() {
  const [s, reload] = usePage(async () => ({ t: await api.pfTenants(), p: await api.pfPlans(), d: await api.pfDeletions() }));
  const [run, busy] = useRun(reload);
  const d = s.data || { t: [], p: [], d: [] };
  return (
    <div>
      <DataGrid id="platform_tenants" rows={d.t} cols={[{ key: "name", label: "Workspace" }, { key: "ownerEmail", label: "Owner" }, { key: "members", label: "Members", numeric: true, total: "sum" }, { key: "status", label: "Status" }, { key: "planKey", label: "Plan" }, { key: "trialEndsOn", label: "Trial ends" }, { key: "dataRegion", label: "Region" }, { key: "overSeatQuota", label: "Over seats", render: (r) => (r.overSeatQuota ? "Yes" : "") }]}
        rowActions={(w) => <>
          {w.status === "SUSPENDED" ? <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => run(() => api.pfStatus(w.id, "ACTIVE", ""), "Reactivated.")}>Reactivate</button> : <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => { const r = window.prompt("Reason for suspending"); if (r && window.confirm(`Suspend ${w.name}? Its users are blocked within about 15 seconds.`)) run(() => api.pfStatus(w.id, "SUSPENDED", r), "Suspended."); }}>Suspend</button>}
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => { const planKey = window.prompt(`Plan key (${d.p.map((x) => x.id).join(", ")})`); if (!planKey) return; const trialDays = window.prompt("Trial days (0 for none)", "0"); const coupon = window.prompt("Coupon code (optional)") || ""; run(() => api.pfAssign(w.id, { planKey, trialDays, coupon }), "Plan assigned."); }}>Plan</button>
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => { const r = window.prompt("Reason for requesting deletion (a second owner must approve; nothing is deleted until a separate, guarded step)"); if (r) run(() => api.pfDeletionRequest(w.id, r), "Requested."); }}>Request deletion</button></>} />
      <Table title="Deletion requests (records only)" rows={d.d} cols={[["workspaceId", "Workspace"], ["reason", "Reason"], ["requestedBy", "By"], ["status", "Status"]]} actions={(r) => r.status === "REQUESTED" ? <><button type="button" className="btn btn-secondary" onClick={() => run(() => api.pfDeletionAct(r.id, "approve"), "Approved. Nothing was deleted.")}>Approve</button> <button type="button" className="btn btn-secondary" onClick={() => run(() => api.pfDeletionAct(r.id, "reject"), "Rejected.")}>Reject</button></> : r.status === "APPROVED_NOT_EXECUTED" ? <><button type="button" className="btn btn-secondary" disabled={busy} onClick={() => run(async () => { const p = await api.pfDeletionPreview(r.id); window.alert(`Would remove: ${Object.entries(p.records).map(([k, v]) => `${k} ${v}`).join(", ") || "nothing"}\nSwitched on: ${p.deletionEnabled ? "yes" : "no"}. Grace period over: ${p.graceOver ? "yes" : `no, from ${p.eligibleFrom}`}. Workspace suspended: ${p.suspended ? "yes" : "no"}.\nNothing has been deleted.`); }, "")}>Preview</button> <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => { const c = window.prompt("This permanently deletes the workspace's records. Type the workspace id to confirm."); if (c) run(() => api.pfDeletionExecute(r.id, c), "Deleted."); }}>Delete permanently…</button></> : null} />
    </div>
  );
}

function Plans() {
  const [s, reload] = usePage(async () => ({ p: await api.pfPlans(), c: await api.pfCoupons() }));
  const [run, busy] = useRun(reload);
  const d = s.data || { p: [], c: [] };
  return (
    <div>
      <Form title="Save a plan" fields={[{ k: "key", label: "Key", req: true }, { k: "name", label: "Name" }, { k: "monthlyPrice", label: "Monthly price", type: "number", req: true }, { k: "annualPrice", label: "Annual price", type: "number", req: true }, { k: "perUserMonthly", label: "Per user per month", type: "number" }, { k: "currency", label: "Currency" }, { k: "modulesText", label: "Modules included (comma separated; blank = all)" }, { k: "seatQuota", label: "Seats (0 = no limit)", type: "number" }, { k: "storageMb", label: "Storage MB (recorded only)", type: "number" }, { k: "aiCallsMonthly", label: "AI calls a month (recorded only)", type: "number" }]} submit="Save" busy={busy} onSubmit={({ modulesText, ...b }) => run(() => api.pfSavePlan({ ...b, modules: modulesText ? modulesText.split(",").map((x) => x.trim()).filter(Boolean) : undefined }), "Saved.")} />
      <Table rows={d.p} cols={[["id", "Key"], ["name", "Name"], ["monthlyPrice", "Monthly"], ["annualPrice", "Annual"], ["perUserMonthly", "Per user"], ["seatQuota", "Seats"], ["modules", "Modules"]]} />
      <Form title="Save a coupon" fields={[{ k: "code", label: "Code", req: true }, { k: "percentOff", label: "Percent off", type: "number", req: true }, { k: "validUntil", label: "Valid until", type: "date" }]} submit="Save" busy={busy} onSubmit={(b) => run(() => api.pfSaveCoupon(b), "Saved.")} />
      <Table rows={d.c} cols={[["id", "Code"], ["percentOff", "% off"], ["validUntil", "Until"], ["active", "Active"]]} />
    </div>
  );
}

function Metrics() {
  const [s] = usePage(() => api.pfMetrics());
  const m = s.data;
  if (!m) return <p>Loading…</p>;
  return (
    <div>
      <Kv data={{ "Estimated monthly recurring": m.estimatedMonthlyRecurring, "Trials running": m.trialsRunning, "Trials ending within 7 days": m.trialsEndingWithin7Days, "Plan changes recorded": m.planChangesRecorded, "Workspaces never managed here": m.workspacesNeverManaged, "By status": JSON.stringify(m.tenantsByStatus), "By plan": JSON.stringify(m.byPlan) }} />
      <p>{m.note}</p>
      <Table title="Needs attention" rows={m.attention.map((a) => ({ id: a.workspaceId, workspaceId: a.workspaceId, flags: a.flags.join("; ") }))} cols={[["workspaceId", "Workspace"], ["flags", "Why"]]} />
    </div>
  );
}

function Notices() {
  const [s, reload] = usePage(() => api.pfNotices());
  const [run, busy] = useRun(reload);
  return (
    <div>
      <Form title="Post a notice to every signed-in user" fields={[{ k: "kind", label: "Kind", type: "select", options: [["MAINTENANCE", "Maintenance"], ["INCIDENT", "Incident"], ["INFO", "Information"]] }, { k: "title", label: "Title", req: true }, { k: "message", label: "Message", type: "textarea", req: true }, { k: "startsAt", label: "Starts (text)" }, { k: "endsAt", label: "Ends (text)" }]} submit="Post" busy={busy} onSubmit={(b) => run(() => api.pfAddNotice(b), "Posted.")} />
      <Table rows={s.data || []} cols={[["kind", "Kind"], ["title", "Title"], ["message", "Message"], ["by", "By"]]} actions={(n) => <button type="button" className="btn btn-secondary" onClick={() => run(() => api.pfEndNotice(n.id), "Ended.")}>End</button>} />
    </div>
  );
}

function Health() {
  const [s, reload] = usePage(async () => ({ h: await api.pfHealth(), p: await api.pfPerformance() }));
  const [run, busy] = useRun(reload);
  const [bench, setBench] = useState(null);
  const d = s.data;
  if (!d) return <p>Loading…</p>;
  return (
    <div>
      <Kv data={d.h} />
      <Kv data={{ "Requests since start": d.p.requestsSinceStart, "Mean ms": d.p.meanMs, "Slowest ms": d.p.slowestMs, targets: JSON.stringify(d.p.targets) }} />
      <p>{d.p.note}</p>
      <button type="button" className="btn btn-secondary" disabled={busy} onClick={async () => { try { setBench(await api.pfBenchmark()); } catch (e) { setBench({ note: e?.response?.data?.message || "Couldn't run it." }); } }}>Run a small database benchmark</button>
      {bench && <><Kv data={Object.fromEntries(Object.entries(bench).filter(([k]) => k !== "note"))} /><p>{bench.note}</p></>}
    </div>
  );
}

function Owners() {
  const [s, reload] = usePage(() => api.pfOwners());
  const [run, busy] = useRun(reload);
  return (
    <div>
      <p>Platform owners can suspend workspaces, change plans and add other owners. Add only people who run the platform. Owners named in the server setting can only be removed there.</p>
      <Form title="Add a platform owner" fields={[{ k: "email", label: "Sign-in email", req: true }]} submit="Add owner" busy={busy} onSubmit={(b) => run(() => api.pfAddOwner(b.email), "Owner added.")} />
      <Table rows={(s.data || []).map((o) => ({ ...o, id: o.email, sourceLabel: o.source === "SERVER_SETTING" ? "Server setting" : `Added by ${o.addedBy || "an owner"}` }))} cols={[["email", "Email"], ["sourceLabel", "How they became an owner"]]} actions={(o) => o.removable ? <button type="button" className="btn btn-secondary" onClick={() => run(() => api.pfRemoveOwner(o.email), "Owner removed.")}>Remove</button> : null} />
    </div>
  );
}
function SupportDesk() {
  const [s, reload] = usePage(() => saas.pfSupportList());
  const [run, busy] = useRun(reload);
  const [open, setOpen] = useState(null);
  return (
    <div>
      <p>Every workspace's tickets. Internal notes are never shown to the workspace. Nothing is sent by e-mail, and nobody can act inside a workspace from here.</p>
      <Table rows={s.data || []} cols={[["number", "Ticket"], ["workspaceName", "Workspace"], ["subject", "Subject"], ["priority", "Priority"], ["status", "Status"], ["assignee", "Assigned to"]]}
        actions={(t) => <>
          <button type="button" className="btn btn-secondary" onClick={async () => setOpen(await saas.pfSupportGet(t.id))}>Open</button>{" "}
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => { const v = window.prompt("Priority: LOW, NORMAL, HIGH or URGENT", t.priority); if (v) run(() => saas.pfSupportPriority(t.id, v), "Saved."); }}>Priority</button>{" "}
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => { const v = window.prompt("Assign to (a platform owner's email, empty to unassign)", t.assignee || ""); if (v !== null) run(() => saas.pfSupportAssign(t.id, v), "Saved."); }}>Assign</button>{" "}
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => run(() => saas.pfSupportStatus(t.id, "CLOSED"), "Closed.")}>Close</button>
        </>} />
      {open && <div>
        <h4>{open.number}: {open.subject} ({open.workspaceName})</h4>
        {open.messages.map((m, i) => <p key={i}>{m.internal ? "[internal note] " : ""}<em>{m.role === "STAFF" ? m.by : `${m.by} (customer)`}:</em> {m.text}</p>)}
        <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => { const v = window.prompt("Reply to the customer"); if (v) run(async () => setOpen(await saas.pfSupportReply(open.id, v, false)), "Sent."); }}>Reply to customer</button>{" "}
        <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => { const v = window.prompt("Internal note (the customer cannot see this)"); if (v) run(async () => setOpen(await saas.pfSupportReply(open.id, v, true)), "Noted."); }}>Add internal note</button>
      </div>}
    </div>
  );
}

function Rollouts() {
  const [s, reload] = usePage(() => api.pfRollouts());
  const [run, busy] = useRun(reload);
  return (
    <div>
      <p>Release a module to a share of workspaces. A workspace keeps the same answer as the share rises, and 100% means everyone. Applies within about 15 seconds.</p>
      <Table rows={(s.data || []).map((r) => ({ ...r, id: r.module }))} cols={[["module", "Module"], ["percent", "Released to (%)"]]}
        actions={(r) => <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => { const v = window.prompt(`Release ${r.module} to what percent of workspaces (0 to 100)?`, String(r.percent)); if (v !== null && v !== "") run(() => api.pfSetRollout(r.module, v), "Saved."); }}>Change</button>} />
    </div>
  );
}
function AuditTab() { const [s] = usePage(() => api.pfAudit()); return <Table rows={s.data || []} cols={[["at", "When"], ["by", "By"], ["action", "Action"], ["target", "Target"], ["note", "Note"]]} />; }
function LimitsTab() { const [s] = usePage(() => api.pfLimits()); return <Table rows={(s.data || []).map((x, n) => ({ ...x, id: n }))} cols={[["item", "Item"], ["note", "Note"]]} />; }
