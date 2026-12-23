import { useState } from "react";
import PageHeader from "../components/PageHeader";
import { Form, Gate, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";

const MODS = ["inventory", "procurement", "expense", "assets", "forms", "board", "commerce", "manufacturing", "fieldservice", "planning", "devqa", "subscriptions", "lowcode"].map((m) => [m, m]);
const ask = (label, min = 3) => { const t = window.prompt(label); return t && t.trim().length >= min ? t.trim() : null; };

/** Security and governance records. Works alongside the platform's existing sign-in, two-step, session, SSO and SCIM features; it does not replace them. No certification is claimed anywhere on this page. */
export default function SecGovPage() {
  const [tab, setTab] = useState("grants");
  const [state, reload] = usePage(() => api.sgMe());
  const [run, busy] = useRun(reload);
  return (
    <Gate state={state} name="Security and governance" flag="secgov" onRetry={reload}>{(me) => (
      <div className="acc-page">
        <PageHeader title="Security and governance" description="Temporary access, access reviews, approvals, policies, privacy requests, incidents, risks, backup checks, compliance readiness and sealing of the audit trail. These are records and workflows. Nothing here claims a certification or legal compliance, retention entries never delete anything, and backups are not run from here." />
        <Tabs tabs={[["grants", "Temporary access"], ["reviews", "Access reviews"], ["approvals", "Approvals"], ["policies", "Policies"], ["incidents", "Incidents"], ...(me.manager ? [["privacy", "Privacy requests"], ["data", "Data register"], ["risks", "Risks"], ["backups", "Backups"], ["compliance", "Compliance"], ["audit", "Audit seals"]] : [])]} value={tab} onChange={setTab} />
        {tab === "grants" && <Grants manager={me.manager} />}
        {tab === "reviews" && <Reviews manager={me.manager} />}
        {tab === "approvals" && <Approvals manager={me.manager} />}
        {tab === "policies" && <Policies manager={me.manager} />}
        {tab === "incidents" && <Incidents manager={me.manager} />}
        {tab === "privacy" && <Privacy />}
        {tab === "data" && <DataRegister />}
        {tab === "risks" && <Risks />}
        {tab === "backups" && <Backups />}
        {tab === "compliance" && <Compliance />}
        {tab === "audit" && <AuditSeals />}
        {busy && null}
      </div>
    )}</Gate>
  );
}

function Grants({ manager }) {
  const [s, reload] = usePage(async () => (manager ? { grants: await api.sgList("grants"), sod: await api.sgList("sod") } : { grants: [], sod: [] }));
  const [run, busy] = useRun(reload);
  if (!manager) return <p>Only managers handle temporary access.</p>;
  const d = s.data || { grants: [], sod: [] };
  return (
    <div>
      <Form title="Request temporary manager access to a module" fields={[{ k: "email", label: "Person's email", req: true }, { k: "module", label: "Module", type: "select", req: true, options: MODS }, { k: "expiresOn", label: "Until (max 90 days)", type: "date", req: true }, { k: "reason", label: "Reason", req: true }]} submit="Request" busy={busy} onSubmit={(b) => run(() => api.sgAdd("grants", b), "Requested.")} />
      <p>Someone other than the requester and the person receiving access must approve. While active and not expired, the grant counts as manager access for that module.</p>
      <Table rows={d.grants} cols={[["email", "Person"], ["module", "Module"], ["expiresOn", "Until"], ["status", "Status"], ["requestedBy", "Requested by"], ["decidedBy", "Decided by"], ["sodException", "SoD exception"]]}
        actions={(g) => <>{g.status === "REQUESTED" && <><button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const note = window.prompt("Exception reason if a separation-of-duties conflict is reported (optional otherwise)"); run(() => api.sgAct("grants", g.id, "approve", { note }), "Approved."); }}>Approve</button> <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const note = ask("Reason for rejecting"); if (note) run(() => api.sgAct("grants", g.id, "reject", { note }), "Rejected."); }}>Reject</button></>}{["ACTIVE", "REQUESTED"].includes(g.status) && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.sgAct("grants", g.id, "revoke"), "Revoked.")}>Revoke</button>}</>} />
      <Form title="Separation-of-duties rule: nobody should hold both" fields={[{ k: "moduleA", label: "Module A", type: "select", req: true, options: MODS }, { k: "moduleB", label: "Module B", type: "select", req: true, options: MODS }, { k: "reason", label: "Why", req: true }]} submit="Add rule" busy={busy} onSubmit={(b) => run(() => api.sgAdd("sod", b), "Rule added.")} />
      <Table rows={d.sod} cols={[["moduleA", "A"], ["moduleB", "B"], ["reason", "Why"]]} actions={(r) => <button className="btn btn-secondary" type="button" onClick={() => run(() => api.sgDelete("sod", r.id), "Removed.")}>Remove</button>} />
    </div>
  );
}

function Reviews({ manager }) {
  const [s, reload] = usePage(() => api.sgList("reviews"));
  const [run, busy] = useRun(reload);
  const [open, setOpen] = useState(null);
  const cur = (s.data || []).find((r) => r.id === open);
  return (
    <div>
      {manager && <Form title="Start an access review" fields={[{ k: "name", label: "Name", req: true }, { k: "reviewerEmail", label: "Reviewer's email", req: true }, { k: "dueOn", label: "Due", type: "date", req: true }]} submit="Start" busy={busy} onSubmit={(b) => run(() => api.sgAdd("reviews", b), "Review started.")} />}
      <p>A reviewer certifies each line or asks for access to be removed. Asking for removal only records the request: an administrator must change the role elsewhere and tick it off here.</p>
      <Table rows={s.data || []} cols={[["name", "Review"], ["reviewer", "Reviewer"], ["dueOn", "Due"], ["status", "Status"]]} actions={(r) => <button className="btn btn-secondary" type="button" onClick={() => setOpen(r.id)}>Open</button>} />
      {cur && <div className="crm-panel"><h3>{cur.name}</h3>
        <Table rows={(cur.items || []).map((i, n) => ({ ...i, id: n, n }))} cols={[["subject", "Person"], ["role", "Access"], ["decision", "Decision"], ["note", "Note"], ["actioned", "Removed"]]}
          actions={(i) => <>{i.decision === "PENDING" && cur.status === "OPEN" && <><button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.sgReviewItem(cur.id, i.n, "CERTIFY"), "Certified.")}>Certify</button> <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const note = ask("Reason"); if (note) run(() => api.sgReviewItem(cur.id, i.n, "REVOKE", note), "Recorded."); }}>Request removal</button></>}{manager && i.decision === "REVOKE" && !i.actioned && <button className="btn btn-secondary" type="button" onClick={() => run(() => api.sgReviewActioned(cur.id, i.n), "Marked.")}>Mark removed</button>}</>} />
        {manager && cur.status === "OPEN" && <button className="btn btn-primary" type="button" onClick={() => run(() => api.sgAct("reviews", cur.id, "close"), "Closed.")}>Close review</button>} <button className="btn btn-secondary" type="button" onClick={() => setOpen(null)}>Hide</button></div>}
    </div>
  );
}

function Approvals({ manager }) {
  const [s, reload] = usePage(() => api.sgList("approvals"));
  const [run, busy] = useRun(reload);
  return (
    <div>
      <Form title="Ask for approval of a sensitive operation" fields={[{ k: "action", label: "Action", type: "select", req: true, options: [["EXPORT_ALL_DATA", "Export all data"], ["DELETE_DATA", "Delete data"], ["CHANGE_RETENTION", "Change retention"], ["GRANT_ADMIN", "Grant admin"], ["CHANGE_SECURITY_SETTINGS", "Change security settings"], ["OTHER", "Other"]] }, { k: "description", label: "What and why", type: "textarea", req: true }]} submit="Ask" busy={busy} onSubmit={(b) => run(() => api.sgAdd("approvals", b), "Requested. It stays valid for 24 hours once approved.")} />
      <p>Approving here records the decision. Other parts of the product do not yet check for it, so it is a controlled record rather than a lock.</p>
      <Table rows={s.data || []} cols={[["action", "Action"], ["description", "Details"], ["requestedBy", "By"], ["status", "Status"], ["decidedBy", "Decided by"], ["note", "Note"]]}
        actions={(a) => manager && a.status === "PENDING" ? <><button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.sgAct("approvals", a.id, "approve"), "Approved.")}>Approve</button> <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const note = ask("Reason"); if (note) run(() => api.sgAct("approvals", a.id, "reject", { note }), "Rejected."); }}>Reject</button></> : null} />
    </div>
  );
}

function Policies({ manager }) {
  const [s, reload] = usePage(() => api.sgList("policies"));
  const [run, busy] = useRun(reload);
  const [pending, setPending] = useState(null);
  return (
    <div>
      {manager && <Form title="New policy (saved as a draft)" fields={[{ k: "title", label: "Title", req: true }, { k: "body", label: "Text", type: "textarea", req: true }, { k: "owner", label: "Owner" }, { k: "reviewEveryDays", label: "Review every (days)", type: "number" }]} submit="Save draft" busy={busy} onSubmit={(b) => run(() => api.sgAdd("policies", b), "Saved.")} />}
      <Table rows={s.data || []} cols={[["title", "Policy"], ["version", "Version"], ["status", "Status"], ["publishedOn", "Published"], ["acknowledgements", "Acknowledged"], ["reviewOverdue", "Review overdue"]]}
        actions={(p) => <>{manager && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.sgAct("policies", p.id, "publish"), "Published as a new version.")}>Publish</button>} {p.status === "PUBLISHED" && !p.acknowledgedByMe && <button className="btn btn-primary" type="button" disabled={busy} onClick={() => run(() => api.sgAct("policies", p.id, "acknowledge"), "Thank you.")}>I have read this</button>} {manager && <button className="btn btn-secondary" type="button" onClick={async () => setPending({ id: p.id, title: p.title, list: await api.sgPending(p.id) })}>Who hasn't?</button>}</>} />
      {pending && <div className="crm-panel"><h3>Not yet acknowledged: {pending.title}</h3><p>{pending.list.join(", ") || "Everyone has."}</p><button className="btn btn-secondary" type="button" onClick={() => setPending(null)}>Hide</button></div>}
    </div>
  );
}

function Incidents({ manager }) {
  const [s, reload] = usePage(() => api.sgList("incidents"));
  const [run, busy] = useRun(reload);
  const NEXT = { REPORTED: "TRIAGED", TRIAGED: "CONTAINED", CONTAINED: "RESOLVED", RESOLVED: "CLOSED" };
  return (
    <div>
      <Form title="Report a security incident" fields={[{ k: "title", label: "What happened", req: true }, { k: "description", label: "Details", type: "textarea" }, { k: "category", label: "Kind", type: "select", options: [["OTHER", "Other"], ["ACCESS", "Unauthorised access"], ["DATA_EXPOSURE", "Data exposure"], ["MALWARE", "Malware"], ["PHISHING", "Phishing"], ["LOST_DEVICE", "Lost device"]] }, { k: "severity", label: "Severity", type: "select", options: [["MEDIUM", "Medium"], ["LOW", "Low"], ["HIGH", "High"], ["CRITICAL", "Critical"]] }, { k: "personalDataInvolved", label: "Personal data involved", type: "checkbox" }]} submit="Report" busy={busy} onSubmit={(b) => run(() => api.sgAdd("incidents", b), "Reported.")} />
      <Table rows={s.data || []} cols={[["number", "No."], ["title", "Incident"], ["severity", "Severity"], ["status", "Status"], ["personalDataInvolved", "Personal data"], ["rootCause", "Root cause"], ["notificationDecision", "Notification decision"]]}
        actions={(i) => manager ? <>{NEXT[i.status] && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const note = ask(`Note for ${NEXT[i.status]}`); if (note) run(() => api.sgAct("incidents", i.id, "step", { to: NEXT[i.status], note }), "Updated."); }}>Move to {NEXT[i.status]}</button>} <button className="btn btn-secondary" type="button" onClick={() => { const rootCause = window.prompt("Root cause (blank to skip)"); const notificationDecision = i.personalDataInvolved ? window.prompt("Did you notify the regulator and affected people, or why not? (blank to skip)") : null; run(() => api.sgPut("incidents", i.id + "/facts", { rootCause: rootCause || undefined, notificationDecision: notificationDecision || undefined }), "Saved."); }}>Facts</button></> : null} />
    </div>
  );
}

function Privacy() {
  const [s, reload] = usePage(() => api.sgList("privacy"));
  const [run, busy] = useRun(reload);
  const NEXT = { RECEIVED: ["VERIFYING_IDENTITY", "REJECTED"], VERIFYING_IDENTITY: ["IN_PROGRESS", "REJECTED"], IN_PROGRESS: ["COMPLETED", "REJECTED"] };
  return (
    <div>
      <Form title="Response time (you enter it from the law that applies to you)" fields={[{ k: "days", label: "Days to respond", type: "number", req: true }]} submit="Set" busy={busy} onSubmit={(b) => run(() => api.sgPrivacyDays(Number(b.days)), "Saved.")} />
      <Form title="Log a privacy request" fields={[{ k: "type", label: "Type", type: "select", req: true, options: ["ACCESS", "ERASURE", "CORRECTION", "PORTABILITY", "OBJECTION", "OTHER"].map((t) => [t, t]) }, { k: "subjectName", label: "Person", req: true }, { k: "subjectEmail", label: "Their email", req: true }, { k: "details", label: "Details", type: "textarea" }, { k: "receivedOn", label: "Received", type: "date" }]} submit="Log" busy={busy} onSubmit={(b) => run(() => api.sgAdd("privacy", b), "Logged.")} />
      <p>This tracks the request and its deadline. It does not export or erase anything by itself.</p>
      <Table rows={s.data || []} cols={[["number", "No."], ["type", "Type"], ["subjectName", "Person"], ["receivedOn", "Received"], ["dueOn", "Due"], ["daysLeft", "Days left"], ["status", "Status"]]}
        actions={(r) => (NEXT[r.status] || []).map((to) => <button key={to} className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const note = ["REJECTED", "COMPLETED"].includes(to) ? ask("What was done, or why refused", 5) : ""; if (note === null) return; run(() => api.sgAct("privacy", r.id, "step", { to, note }), "Updated."); }}>{to.replace(/_/g, " ")}</button>)} />
    </div>
  );
}

function DataRegister() {
  const [s, reload] = usePage(() => api.sgList("data-register"));
  const [run, busy] = useRun(reload);
  return (
    <div>
      <Form title="Add to the data register" fields={[{ k: "name", label: "Data set", req: true }, { k: "where", label: "Where it lives" }, { k: "classification", label: "Classification", type: "select", req: true, options: ["PUBLIC", "INTERNAL", "CONFIDENTIAL", "RESTRICTED"].map((t) => [t, t]) }, { k: "personalData", label: "Contains personal data", type: "checkbox" }, { k: "purpose", label: "Purpose" }, { k: "legalBasis", label: "Legal basis (your words)" }, { k: "owner", label: "Owner", req: true }, { k: "retentionDays", label: "Keep for (days)", type: "number" }, { k: "afterRetention", label: "Then", type: "select", options: [["REVIEW", "Review"], ["ARCHIVE", "Archive"], ["DELETE", "Delete (by hand)"]] }]} submit="Add" busy={busy} onSubmit={(b) => run(() => api.sgAdd("data-register", b), "Added.")} />
      <p>A record of what you hold and for how long. Nothing is deleted or archived automatically.</p>
      <Table rows={s.data || []} cols={[["name", "Data"], ["classification", "Class"], ["personalData", "Personal"], ["owner", "Owner"], ["retentionDays", "Days"], ["afterRetention", "Then"]]} />
    </div>
  );
}

function Risks() {
  const [s, reload] = usePage(() => api.sgList("risks"));
  const [run, busy] = useRun(reload);
  return (
    <div>
      <Form title="Add a risk" fields={[{ k: "title", label: "Risk", req: true }, { k: "likelihood", label: "Likelihood 1-5", type: "number", req: true }, { k: "impact", label: "Impact 1-5", type: "number", req: true }, { k: "owner", label: "Owner", req: true }, { k: "treatment", label: "Treatment", type: "select", options: ["MITIGATE", "ACCEPT", "TRANSFER", "AVOID"].map((t) => [t, t]) }, { k: "plan", label: "Plan", type: "textarea" }, { k: "reviewOn", label: "Review on", type: "date" }]} submit="Add" busy={busy} onSubmit={(b) => run(() => api.sgAdd("risks", b), "Added.")} />
      <Table rows={s.data || []} cols={[["title", "Risk"], ["score", "Score"], ["treatment", "Treatment"], ["owner", "Owner"], ["status", "Status"], ["reviewOn", "Review"]]} />
    </div>
  );
}

function Backups() {
  const [days, setDays] = useState(90);
  const [s, reload] = usePage(() => api.sgBackups(days), [days]);
  const [run, busy] = useRun(reload);
  const d = s.data || { records: [], restoreTestOverdue: [] };
  return (
    <div>
      <Form title="Record a backup, restore test or recovery drill that someone carried out" fields={[{ k: "kind", label: "Kind", type: "select", req: true, options: [["BACKUP", "Backup"], ["RESTORE_TEST", "Restore test"], ["DR_DRILL", "Recovery drill"]] }, { k: "system", label: "System", req: true }, { k: "performedOn", label: "Date", type: "date", req: true }, { k: "performedBy", label: "Done by", req: true }, { k: "result", label: "Result", type: "select", req: true, options: [["PASS", "Passed"], ["FAIL", "Failed"]] }, { k: "rtoMinutes", label: "Time to recover (minutes)", type: "number" }, { k: "evidence", label: "Evidence link or ticket" }, { k: "notes", label: "Notes (required if failed)" }]} submit="Record" busy={busy} onSubmit={(b) => run(() => api.sgAdd("backups", b), "Recorded.")} />
      <p>These are records of checks people did. Nothing is backed up or restored from here. <label>Restore test due every <input type="number" value={days} onChange={(e) => setDays(Number(e.target.value) || 90)} /> days</label></p>
      {d.restoreTestOverdue.length > 0 && <Table title="Restore test overdue" rows={d.restoreTestOverdue.map((x, n) => ({ ...x, id: n }))} cols={[["system", "System"], ["lastPassedTest", "Last passed test"]]} />}
      <Table rows={d.records} cols={[["kind", "Kind"], ["system", "System"], ["performedOn", "Date"], ["result", "Result"], ["rtoMinutes", "Minutes"], ["performedBy", "By"]]} />
    </div>
  );
}

function Compliance() {
  const [s, reload] = usePage(() => api.sgList("frameworks"));
  const [run, busy] = useRun(reload);
  return (
    <div>
      <p>Enter the framework and its controls yourself, from the official source, with the link and the date you checked it. The product does not ship requirement texts and the percentage is readiness tracking from what you entered, not an audit result or a certification.</p>
      <Form title="Add a framework" fields={[{ k: "name", label: "Name", req: true }, { k: "sourceUrl", label: "Official source (https)", req: true }, { k: "verifiedOn", label: "Checked on", type: "date", req: true }, { k: "scopeNote", label: "Scope" }]} submit="Add" busy={busy} onSubmit={(b) => run(() => api.sgAdd("frameworks", b), "Added.")} />
      {(s.data || []).map((f) => (
        <div className="crm-panel" key={f.id}><h3>{f.name}</h3>
          <Kv data={{ source: f.sourceUrl, checked: f.verifiedOn, applicable: f.applicableControls, implemented: f.implemented, "implemented with current evidence": f.implementedWithCurrentEvidence }} />
          <Form title="Add or update a control" fields={[{ k: "code", label: "Reference", req: true }, { k: "title", label: "Control", req: true }, { k: "owner", label: "Owner" }, { k: "status", label: "Status", type: "select", options: ["NOT_STARTED", "IN_PROGRESS", "IMPLEMENTED", "NOT_APPLICABLE"].map((t) => [t, t]) }, { k: "justification", label: "Why not applicable" }]} submit="Save control" busy={busy} onSubmit={(b) => run(() => api.sgControl(f.id, b), "Saved.")} />
          <Table rows={(f.controls || []).map((c, n) => ({ ...c, id: n, evidenceCount: (c.evidence || []).length }))} cols={[["code", "Ref"], ["title", "Control"], ["status", "Status"], ["owner", "Owner"], ["evidenceCount", "Evidence"]]}
            actions={(c) => <button className="btn btn-secondary" type="button" onClick={() => { const title = ask("Evidence title"); const ref = title && ask("Where it is (link or location)"); if (ref) { const validUntil = window.prompt("Valid until (YYYY-MM-DD, blank if none)"); run(() => api.sgEvidence(f.id, c.code, { title, ref, validUntil: validUntil || undefined }), "Added."); } }}>Add evidence</button>} />
        </div>
      ))}
    </div>
  );
}

function AuditSeals() {
  const [s, reload] = usePage(async () => ({ latest: await api.sgLatestSeal(), audit: await api.sgAudit() }));
  const [run, busy] = useRun(reload);
  const [result, setResult] = useState(null);
  const d = s.data || { latest: {}, audit: [] };
  return (
    <div>
      <p>Sealing chains a hash over the audit entries written since the last seal. Verifying recomputes it and reports anything that changed. Keep the latest seal hash somewhere outside the database; someone with direct database access could otherwise rewrite both.</p>
      <button className="btn btn-primary" type="button" disabled={busy} onClick={() => run(() => api.sgSeal(), "Sealed.")}>Seal new entries</button> <button className="btn btn-secondary" type="button" onClick={async () => setResult(await api.sgVerify())}>Verify seals</button>
      {d.latest.hash && <Kv data={{ "latest seal": d.latest.seal, hash: d.latest.hash, at: d.latest.at }} />}
      {result && <div className="crm-panel"><p>{result.intact ? `All ${result.sealsChecked} seals are intact.` : "Problems found:"}</p>{(result.problems || []).map((p) => <p key={p}>{p}</p>)}<p>{result.note}</p></div>}
      <Table title="Recent audit entries" rows={d.audit} cols={[["at", "When"], ["module", "Module"], ["type", "Type"], ["action", "Action"], ["by", "By"], ["note", "Note"]]} />
    </div>
  );
}
