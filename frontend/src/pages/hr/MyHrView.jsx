import { useCallback, useEffect, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { cancelChangeRequest, decideChangeRequest, getChangeRequests, getSelfHome, submitChangeRequest } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const FIELDS = [["firstName", "First name"], ["lastName", "Last name"], ["dateOfBirth", "Date of birth (YYYY-MM-DD)"], ["nationalId", "National ID"]];
const LABEL = Object.fromEntries(FIELDS);
const Changes = ({ r }) => (
  <ul>{Object.keys(r.requested || {}).map((k) => <li key={k}>{LABEL[k] || k}: <span className="muted">{r.current?.[k] || "(empty)"}</span> → <strong>{r.requested[k] || "(empty)"}</strong></li>)}</ul>
);

/** "My HR": the signed-in person's own HR picture, and requests to change protected details of their record. */
export default function MyHrView() {
  const ctx = useOutletContext();
  const admin = !!ctx?.admin;
  const { show } = useToast();
  const [home, setHome] = useState(null);
  const [mine, setMine] = useState([]);
  const [queue, setQueue] = useState([]);
  const [state, setState] = useState("loading");
  const [f, setF] = useState({ firstName: "", lastName: "", dateOfBirth: "", nationalId: "", reason: "" });

  const [queueFailed, setQueueFailed] = useState(false);
  const load = useCallback(async () => {
    // the HR queue is independent of whether this person has an employee record of their own (an owner often doesn't)
    if (admin) { try { setQueue(await getChangeRequests("all", "PENDING")); setQueueFailed(false); } catch { setQueueFailed(true); } }
    try {
      setHome(await getSelfHome());
      setMine(await getChangeRequests("mine"));
      setState("ready");
    } catch (e) { setState(e?.response?.status === 404 ? "norecord" : "error"); }
  }, [admin]);
  useEffect(() => { load(); }, [load]);

  async function run(fn, ok) { try { await fn(); if (ok) show(ok, "success"); await load(); return true; } catch (x) { show(errText(x, "That didn't work."), "error"); return false; } }

  if (state === "loading") return <div className="crm-page" role="status">Loading…</div>;
  if (state === "norecord") return <div className="crm-page"><div className="empty-state"><p>You don't have an employee record yet, so there is nothing to show here. Ask HR to add you.</p></div>{admin && <PendingQueue queue={queue} run={run} failed={queueFailed} retry={load} />}</div>;
  if (state === "error") return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load your HR page.</p><button className="btn" type="button" onClick={load}>Retry</button></div>{admin && <PendingQueue queue={queue} run={run} failed={queueFailed} retry={load} />}</div>;

  const hasPending = mine.some((r) => r.status === "PENDING");
  function submit(e) {
    e.preventDefault();
    const changes = {};
    for (const [k] of FIELDS) if (f[k].trim()) changes[k] = f[k].trim();
    if (!Object.keys(changes).length) { show("Fill in at least one detail to change.", "error"); return; }
    run(() => submitChangeRequest({ changes, reason: f.reason }), "Sent to HR.").then((ok) => ok && setF({ firstName: "", lastName: "", dateOfBirth: "", nationalId: "", reason: "" }));
  }

  return (
    <div className="crm-page">
      <section aria-label="About me" className="crm-panel">
        <h3>{home.name}</h3>
        <p className="muted">{home.employeeNumber} · joined {home.joinDate}{home.manager ? ` · reports to ${home.manager}` : ""}{home.probationEndDate ? ` · probation ends ${home.probationEndDate}` : ""}</p>
        <ul aria-label="Waiting for you">
          <li><Link to="/hr/tasks">{home.openTasks} task{home.openTasks === 1 ? "" : "s"} for you</Link></li>
          <li><Link to="/hr/news">{home.policiesToAcknowledge} polic{home.policiesToAcknowledge === 1 ? "y" : "ies"} to acknowledge</Link></li>
          <li><Link to="/hr/leave">{home.pendingLeave} leave request{home.pendingLeave === 1 ? "" : "s"} awaiting a decision</Link></li>
          <li><Link to="/hr/attendance">{home.pendingAttendanceFixes} attendance correction{home.pendingAttendanceFixes === 1 ? "" : "s"} awaiting a decision</Link></li>
          <li><Link to="/hr/cases">{home.openHelpdesk} open HR question{home.openHelpdesk === 1 ? "" : "s"}</Link></li>
        </ul>
        <p><Link to={`/hr/employees/${home.employeeId}`}>Open my full profile (edit phone, address and emergency contact)</Link></p>
        {home.isManager && <p><Link to="/hr/my-team">You manage people. Open My team.</Link></p>}
      </section>

      <section aria-label="My leave" className="crm-panel">
        <h4>My leave balances</h4>
        {home.leaveBalances.length === 0 ? <p className="muted">No leave types are set up yet.</p> : (
          <table className="crm-table"><thead><tr><th>Type</th><th>Available</th><th>Pending</th><th>Used</th></tr></thead>
            <tbody>{home.leaveBalances.map((b) => <tr key={b.typeId}><td>{b.type}</td><td>{b.available}</td><td>{b.pending}</td><td>{b.used}</td></tr>)}</tbody></table>
        )}
        {home.upcomingLeave.length > 0 && <><h4>Coming up</h4><ul>{home.upcomingLeave.map((r) => <li key={r.id}>{r.type}: {r.fromDate} to {r.toDate}</li>)}</ul></>}
      </section>

      {home.expiringDocuments.length > 0 && (
        <section aria-label="Documents expiring" className="crm-panel">
          <h4>Your documents that expire soon</h4>
          <ul>{home.expiringDocuments.map((d) => <li key={d.id}>{d.title}: {d.expired ? "expired" : "expires"} {d.expiresOn}</li>)}</ul>
        </section>
      )}

      <section aria-label="Ask HR to change my details" className="crm-panel">
        <h4>Ask HR to change my details</h4>
        <p className="muted">Your phone, address and emergency contact you can edit yourself on your profile. Name, date of birth and national ID need HR to approve. Fill in only what should change.</p>
        {hasPending ? <p>You already have a request waiting. Cancel it below to send a different one.</p> : (
          <form className="acc-form-grid" aria-label="Change request" onSubmit={submit}>
            {FIELDS.map(([k, l]) => <label key={k}>{l}<input maxLength={k === "nationalId" ? 40 : 80} value={f[k]} onChange={(e) => setF({ ...f, [k]: e.target.value })} /></label>)}
            <label>Why<textarea required rows={2} maxLength={500} value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} /></label>
            <button className="btn" type="submit">Send to HR</button>
          </form>
        )}
        <h4>My requests</h4>
        {mine.length === 0 ? <p className="muted">None yet.</p> : mine.map((r) => (
          <article key={r.id} className="crm-panel">
            <p><strong>{r.status}</strong> <span className="muted">{(r.createdAt || "").slice(0, 10)}</span></p>
            <Changes r={r} />
            {r.decisionNote && <p className="muted">HR: {r.decisionNote}</p>}
            {r.status === "PENDING" && <button className="btn" type="button" onClick={() => run(() => cancelChangeRequest(r.id), "Cancelled.")}>Cancel request</button>}
          </article>
        ))}
      </section>

      {admin && <PendingQueue queue={queue} run={run} failed={queueFailed} retry={load} />}
    </div>
  );
}

function PendingQueue({ queue, run, failed, retry }) {
  return (
    <section aria-label="Change requests for HR" className="crm-panel">
      <h4>Change requests waiting for HR</h4>
      {failed ? <p role="alert">Couldn't load the requests. <button className="btn" type="button" onClick={retry}>Retry</button></p> : queue.length === 0 ? <p className="muted">Nothing waiting.</p> : queue.map((r) => (
        <article key={r.id} className="crm-panel">
          <p><strong>{r.employee}</strong> asks: <em>{r.reason}</em></p>
          <Changes r={r} />
          <button className="btn" type="button" onClick={() => run(() => decideChangeRequest(r.id, true, ""), "Approved and applied.")}>Approve</button>{" "}
          <button className="btn" type="button" onClick={() => { const n = window.prompt("Why is this being rejected?"); if (n && n.trim()) run(() => decideChangeRequest(r.id, false, n.trim()), "Rejected."); }}>Reject</button>
        </article>
      ))}
    </section>
  );
}
