import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { listEmployees } from "../../api/hr";
import { pfAcknowledge, pfAdvance, pfAnalytics, pfCalibrate, pfCreatePlan, pfCycles, pfFeedback, pfGaps, pfGive, pfManager, pfMeetings, pfPeerFeedback, pfPeerSummary, pfPeers, pfPlans, pfReviews, pfSaveCycle, pfSchedule, pfSelf, pfShare, pfUpdateMeeting, pfUpdatePlan } from "../../api/hr";
import { useToast } from "../../components/ToastContext";
import ReviewGoalLinks from "./ReviewGoalLinks";
import CareerPaths from "./CareerPaths";
import { apiErrorMessage } from "../../utils/apiError";

const TABS = [["reviews", "Reviews"], ["feedback", "Feedback"], ["meetings", "One-on-ones"], ["plans", "Plans and gaps"], ["careers", "Career paths"]];

export default function PerformanceView() {
  const [tab, setTab] = useState("reviews");
  return (
    <div className="crm-page" style={{ display: "grid", gap: 16 }}>
      <p className="crm-muted">Every rating here is typed by a person. Nothing scores, ranks or decides anything about pay, promotion or employment.</p>
      <div role="tablist">{TABS.map(([k, l]) => <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? "btn" : "btn-secondary"} onClick={() => setTab(k)} style={{ marginRight: 6 }}>{l}</button>)}</div>
      {tab === "reviews" && <Reviews />}{tab === "feedback" && <Feedback />}{tab === "meetings" && <Meetings />}{tab === "plans" && <Plans />}{tab === "careers" && <CareerPaths />}
    </div>
  );
}

function usePeople() { const [p, setP] = useState([]); useEffect(() => { listEmployees({ size: 100 }).then((r) => setP(r.items || [])).catch(() => setP([])); }, []); return p; }
const nm = (p) => `${p.firstName} ${p.lastName}`;

function RatingForm({ criteria, onSubmit, label, initial }) {
  const [r, setR] = useState(initial?.ratings || {}); const [c, setC] = useState(initial?.comments || {}); const [summary, setSummary] = useState(initial?.summary || "");
  return (
    <form onSubmit={(e) => { e.preventDefault(); onSubmit({ ratings: r, comments: c, summary }); }} style={{ display: "grid", gap: 8 }}>
      {criteria.map((k) => (
        <fieldset key={k.id}><legend>{k.name} (counts {k.weight}%)</legend>{k.description && <p className="crm-muted">{k.description}</p>}
          {[1, 2, 3, 4, 5].map((n) => <label key={n} style={{ marginRight: 10 }}><input type="radio" name={k.id} checked={r[k.id] === n} onChange={() => setR({ ...r, [k.id]: n })} /> {n}</label>)}
          <input aria-label={`Comment on ${k.name}`} placeholder="Comment (optional)" value={c[k.id] || ""} onChange={(e) => setC({ ...c, [k.id]: e.target.value })} /></fieldset>))}
      <textarea aria-label="Overall summary" rows={3} placeholder="Overall summary" value={summary} onChange={(e) => setSummary(e.target.value)} />
      <button className="btn" disabled={criteria.some((k) => !r[k.id])}>{label}</button>
    </form>
  );
}

function Reviews() {
  const { admin } = useOutletContext(); const { show } = useToast(); const people = usePeople();
  const [cycles, setCycles] = useState(null); const [cid, setCid] = useState(""); const [scope, setScope] = useState("MINE");
  const [rows, setRows] = useState([]); const [open, setOpen] = useState(null); const [stats, setStats] = useState(null);
  const [nc, setNc] = useState({ name: "", startDate: "", endDate: "", criteria: "Delivery:40\nCollaboration:30\nGrowth:30" });
  const loadCycles = useCallback(() => pfCycles().then((c) => { setCycles(c); setCid((x) => x || c[0]?.id || ""); }).catch(() => setCycles([])), []);
  useEffect(() => { loadCycles(); }, [loadCycles]);
  const loadRows = useCallback(() => { if (cid) pfReviews(cid, scope).then(setRows).catch((e) => { setRows([]); if (scope !== "MINE") show(apiErrorMessage(e, "Couldn't load."), "error"); }); }, [cid, scope, show]);
  useEffect(() => { loadRows(); setOpen(null); setStats(null); }, [loadRows]);
  const cycle = (cycles || []).find((c) => c.id === cid);
  const act = async (fn, ok) => { try { const r = await fn(); if (ok) show(ok, "success"); loadRows(); return r; } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); return null; } };
  const createCycle = (e) => { e.preventDefault(); const criteria = nc.criteria.split("\n").map((l) => l.trim()).filter(Boolean).map((l) => { const [name, w] = l.split(":"); return { name: (name || "").trim(), weight: Number((w || "").trim()) }; }); act(async () => { const c = await pfSaveCycle(null, { ...nc, criteria }); await loadCycles(); setCid(c.id); }, "Cycle created (draft)"); };
  return (
    <section className="crm-panel" style={{ display: "grid", gap: 10 }}>
      <h2>Reviews</h2>
      {admin && <details><summary>New review cycle</summary>
        <form onSubmit={createCycle} style={{ display: "grid", gap: 8, maxWidth: 520 }}>
          <input aria-label="Cycle name" placeholder="Name, for example H1 2027" value={nc.name} onChange={(e) => setNc({ ...nc, name: e.target.value })} />
          <label>Starts<input type="date" value={nc.startDate} onChange={(e) => setNc({ ...nc, startDate: e.target.value })} /></label>
          <label>Ends<input type="date" value={nc.endDate} onChange={(e) => setNc({ ...nc, endDate: e.target.value })} /></label>
          <label>What people are rated on, one per line as <code>Name:weight</code>. Weights must add up to 100. Everyone in the cycle can see them.<textarea rows={4} value={nc.criteria} onChange={(e) => setNc({ ...nc, criteria: e.target.value })} /></label>
          <button className="btn" disabled={!nc.name || !nc.startDate || !nc.endDate}>Create draft</button>
        </form></details>}
      {!cycles ? <p role="status">Loading…</p> : cycles.length === 0 ? <p className="crm-muted">No review cycles yet.</p> : (
        <>
          <div style={{ display: "flex", gap: 8, flexWrap: "wrap", alignItems: "center" }}>
            <select aria-label="Cycle" value={cid} onChange={(e) => setCid(e.target.value)}>{cycles.map((c) => <option key={c.id} value={c.id}>{c.name} ({c.status})</option>)}</select>
            <select aria-label="Whose reviews" value={scope} onChange={(e) => setScope(e.target.value)}><option value="MINE">My review</option><option value="TEAM">My team</option><option value="PEER">Where I was asked for feedback</option>{admin && <option value="ALL">Everyone (HR)</option>}</select>
            {admin && cycle && cycle.status !== "CLOSED" && <button type="button" className="btn-secondary" onClick={() => act(async () => { await pfAdvance(cid); await loadCycles(); }, "Moved to the next stage")}>{{ DRAFT: "Open the cycle", OPEN: "Move to calibration", CALIBRATION: "Close the cycle" }[cycle.status]}</button>}
            {admin && cycle && <button type="button" className="btn-secondary" onClick={async () => setStats(await act(() => pfAnalytics(cid)))}>Summary</button>}
          </div>
          {cycle && <p className="crm-muted">Rated on: {cycle.criteria.map((k) => `${k.name} ${k.weight}%`).join(" · ")}</p>}
          {stats && <p role="status">{Object.entries(stats.byStatus).map(([k, v]) => `${k} ${v}`).join(" · ")} · final ratings: {Object.entries(stats.finalRatingDistribution).map(([k, v]) => `${k}: ${v}`).join(", ") || "none yet"}. {stats.note}</p>}
          {rows.length === 0 ? <p className="crm-muted">Nothing here for this cycle.</p> : (
            <table className="acc-table" style={{ width: "100%" }}><thead><tr><th>Person</th><th>Status</th><th /></tr></thead>
              <tbody>{rows.map((r) => <tr key={r.id}><td>{r.employeeName}</td><td>{r.status.replaceAll("_", " ")}</td><td><button type="button" className="btn-secondary" onClick={() => setOpen(r.id)}>Open</button></td></tr>)}</tbody></table>)}
          {open && <ReviewPanel id={open} admin={admin} people={people} onChange={loadRows} />}
        </>)}
    </section>
  );
}

function ReviewPanel({ id, admin, people, onChange }) {
  const { show } = useToast(); const [r, setR] = useState(null); const [peers, setPeers] = useState([]); const [sum, setSum] = useState(null);
  const [cal, setCal] = useState({ finalRating: "", note: "" }); const [ack, setAck] = useState("");
  useEffect(() => { pfReview(id).then((x) => { setR(x); setPeers(x.peerIds || []); }).catch((e) => show(apiErrorMessage(e, "Couldn't open."), "error")); setSum(null); }, [id, show]);
  if (!r) return <p role="status">Loading…</p>;
  const act = async (fn, ok) => { try { const x = await fn(); if (x?.criteria) setR(x); if (ok) show(ok, "success"); onChange(); return x; } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); return null; } };
  const open = r.cycleStatus === "OPEN";
  return (
    <div className="crm-panel" style={{ display: "grid", gap: 10 }}>
      <h3>{r.employeeName} · {r.cycleName}</h3>
      <p>Manager: {r.managerName || "—"} · status {r.status.replaceAll("_", " ")}{r.finalRating != null ? ` · final rating ${r.finalRating}` : ""}</p>
      {r.self && <p>Self-appraisal in: weighted {r.self.weighted}{r.self.summary ? ` · "${r.self.summary}"` : ""}</p>}
      {r.manager?.hidden ? <p className="crm-muted">Your manager's appraisal will be shown once the review is shared with you.</p> : r.manager && <p>Manager appraisal in: weighted {r.manager.weighted}{r.manager.summary ? ` · "${r.manager.summary}"` : ""}</p>}
      {r.calibrationNote && <p>Calibration note: {r.calibrationNote}</p>}
      <ReviewGoalLinks review={r} onSaved={(x) => { if (x?.criteria) setR(x); }} />
      {r.isSelf && open && r.status === "PENDING" && <><h4>Your self-appraisal</h4><RatingForm criteria={r.criteria} label="Submit self-appraisal" onSubmit={(b) => act(() => pfSelf(id, b), "Submitted")} /></>}
      {r.canManage && !r.isSelf && open && ["PENDING", "SELF_DONE"].includes(r.status) && <><h4>Manager appraisal</h4><RatingForm criteria={r.criteria} label="Submit manager appraisal" onSubmit={(b) => act(() => pfManager(id, b), "Submitted")} /></>}
      {r.isPeer && open && <><h4>360 feedback for {r.employeeName}</h4><RatingForm criteria={r.criteria} label="Send feedback" onSubmit={async (b) => { try { await pfPeerFeedback(id, b); show("Sent. Thank you.", "success"); onChange(); } catch (e) { show(apiErrorMessage(e, "Couldn't send."), "error"); } }} /></>}
      {r.canManage && !r.isSelf && r.cycleStatus === "OPEN" && (
        <div><h4>Who to ask for 360 feedback ({r.peerCount} chosen)</h4>
          <select multiple size={6} aria-label="Peers" value={peers} onChange={(e) => setPeers([...e.target.selectedOptions].map((o) => o.value))}>{people.filter((p) => p.id !== r.employeeId).map((p) => <option key={p.id} value={p.id}>{nm(p)}</option>)}</select>{" "}
          <button type="button" className="btn-secondary" onClick={() => act(() => pfPeers(id, peers), "Saved")}>Save</button></div>)}
      {(r.canManage || r.isSelf) && <div><button type="button" className="btn-secondary" onClick={async () => setSum(await act(() => pfPeerSummary(id)))}>See 360 results</button>
        {sum && (sum.hidden ? <p role="status">{sum.answered} of {sum.asked} answered. {sum.note}</p> : <div role="status"><p>{sum.answered} answered. Averages: {Object.entries(sum.averages).map(([k, v]) => `${k} ${v}`).join(" · ")}</p>{sum.comments.length > 0 && <ul>{sum.comments.map((t, i) => <li key={i}>{t}</li>)}</ul>}</div>)}</div>}
      {admin && r.cycleStatus === "CALIBRATION" && r.manager && !["SHARED", "ACKNOWLEDGED"].includes(r.status) && (
        <form style={{ display: "grid", gap: 8, maxWidth: 480 }} onSubmit={(e) => { e.preventDefault(); act(() => pfCalibrate(id, cal), "Final rating recorded"); }}>
          <h4>Final rating (decided by a person)</h4><p className="crm-muted">The manager's weighted score is {r.manager.weighted}. If you pick something more than 0.5 away, write why.</p>
          <input aria-label="Final rating" type="number" step="0.1" min="1" max="5" value={cal.finalRating} onChange={(e) => setCal({ ...cal, finalRating: e.target.value })} />
          <textarea aria-label="Reason" rows={2} placeholder="Reason / calibration note" value={cal.note} onChange={(e) => setCal({ ...cal, note: e.target.value })} />
          <button className="btn" disabled={!cal.finalRating}>Record</button></form>)}
      {admin && r.status === "CALIBRATED" && <button type="button" className="btn" onClick={() => act(() => pfShare(id), "Shared with the employee")}>Share with the employee</button>}
      {r.isSelf && r.status === "SHARED" && <form style={{ display: "grid", gap: 8 }} onSubmit={(e) => { e.preventDefault(); act(() => pfAcknowledge(id, ack), "Acknowledged"); }}>
        <textarea aria-label="Your comment" rows={2} placeholder="Your own view (optional). Acknowledging means you have seen it, not that you agree." value={ack} onChange={(e) => setAck(e.target.value)} /><button className="btn">I have seen this</button></form>}
      {r.employeeComment && <p>Employee comment: {r.employeeComment}</p>}
    </div>
  );
}

function Feedback() {
  const { show } = useToast(); const people = usePeople(); const [dir, setDir] = useState("RECEIVED"); const [rows, setRows] = useState([]);
  const [f, setF] = useState({ toId: "", kind: "PRAISE", text: "", visibleToRecipient: true });
  const load = useCallback(() => pfFeedback(dir).then(setRows).catch((e) => { setRows([]); show(apiErrorMessage(e, "Couldn't load."), "error"); }), [dir, show]);
  useEffect(() => { load(); }, [load]);
  return (
    <section className="crm-panel" style={{ display: "grid", gap: 10 }}>
      <h2>Feedback</h2>
      <form onSubmit={async (e) => { e.preventDefault(); try { await pfGive(f); setF({ ...f, text: "" }); show("Sent", "success"); load(); } catch (x) { show(apiErrorMessage(x, "Couldn't send."), "error"); } }} style={{ display: "grid", gap: 8, maxWidth: 520 }}>
        <select aria-label="Who" value={f.toId} onChange={(e) => setF({ ...f, toId: e.target.value })}><option value="">Choose a colleague</option>{people.map((p) => <option key={p.id} value={p.id}>{nm(p)}</option>)}</select>
        <select aria-label="Kind" value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}><option value="PRAISE">Praise</option><option value="CONSTRUCTIVE">Something to improve</option></select>
        <textarea aria-label="Feedback" rows={3} value={f.text} onChange={(e) => setF({ ...f, text: e.target.value })} />
        <label><input type="checkbox" checked={f.visibleToRecipient} onChange={(e) => setF({ ...f, visibleToRecipient: e.target.checked })} /> They can see this</label>
        <button className="btn" disabled={!f.toId || f.text.trim().length < 3}>Send</button></form>
      <div><button type="button" className={dir === "RECEIVED" ? "btn" : "btn-secondary"} onClick={() => setDir("RECEIVED")}>Received</button> <button type="button" className={dir === "GIVEN" ? "btn" : "btn-secondary"} onClick={() => setDir("GIVEN")}>Given</button></div>
      <ul>{rows.length === 0 && <li className="crm-muted">Nothing yet.</li>}{rows.map((x) => <li key={x.id}><strong>{x.who}</strong> · {x.kind === "PRAISE" ? "praise" : "to improve"} · {new Date(x.at).toLocaleDateString()}<br />{x.text}</li>)}</ul>
    </section>
  );
}

function Meetings() {
  const { myEmployeeId } = useOutletContext(); const { show } = useToast(); const people = usePeople(); const [rows, setRows] = useState(null); const [open, setOpen] = useState(null);
  const [n, setN] = useState({ employeeId: "", scheduledFor: "" }); const [t, setT] = useState({ agendaText: "", actionText: "", sharedNotes: null, privateNotes: null });
  const load = useCallback(() => pfMeetings().then(setRows).catch((e) => { setRows([]); show(apiErrorMessage(e, "Couldn't load."), "error"); }), [show]);
  useEffect(() => { load(); }, [load]);
  const m = (rows || []).find((x) => x.id === open);
  const upd = async (b) => { try { await pfUpdateMeeting(open, b); setT({ agendaText: "", actionText: "", sharedNotes: null, privateNotes: null }); load(); } catch (e) { show(apiErrorMessage(e, "Couldn't save."), "error"); } };
  return (
    <section className="crm-panel" style={{ display: "grid", gap: 10 }}>
      <h2>One-on-ones</h2>
      <form style={{ display: "flex", gap: 8, flexWrap: "wrap" }} onSubmit={async (e) => { e.preventDefault(); try { await pfSchedule(n); show("Scheduled", "success"); load(); } catch (x) { show(apiErrorMessage(x, "Couldn't schedule."), "error"); } }}>
        <select aria-label="With" value={n.employeeId} onChange={(e) => setN({ ...n, employeeId: e.target.value })}><option value="">Choose the person (yourself or a report)</option>{people.map((p) => <option key={p.id} value={p.id}>{nm(p)}{p.id === myEmployeeId ? " (me)" : ""}</option>)}</select>
        <input aria-label="Date" type="date" value={n.scheduledFor} onChange={(e) => setN({ ...n, scheduledFor: e.target.value })} /><button className="btn" disabled={!n.employeeId || !n.scheduledFor}>Schedule</button></form>
      {!rows ? <p role="status">Loading…</p> : rows.length === 0 ? <p className="crm-muted">No one-on-ones yet.</p> : <ul>{rows.map((x) => <li key={x.id}>{x.scheduledFor} · {x.employeeName} with {x.managerName} · {x.status.toLowerCase()} <button type="button" className="btn-secondary" onClick={() => setOpen(x.id)}>Open</button></li>)}</ul>}
      {m && (
        <div className="crm-panel" style={{ display: "grid", gap: 8 }}>
          <h3>{m.scheduledFor} · {m.employeeName} with {m.managerName}</h3>
          <h4>Agenda</h4><ul>{m.agenda.map((i) => <li key={i.id}><input type="checkbox" checked={i.done} onChange={() => upd({ toggleItemId: i.id })} aria-label={i.text} /> {i.text}</li>)}</ul>
          <form style={{ display: "flex", gap: 8 }} onSubmit={(e) => { e.preventDefault(); upd({ agendaText: t.agendaText }); }}><input aria-label="Agenda item" value={t.agendaText} onChange={(e) => setT({ ...t, agendaText: e.target.value })} placeholder="Add an agenda item" /><button className="btn-secondary" disabled={!t.agendaText.trim()}>Add</button></form>
          <h4>Actions</h4><ul>{m.actions.map((i) => <li key={i.id}><input type="checkbox" checked={i.done} onChange={() => upd({ toggleItemId: i.id })} aria-label={i.text} /> {i.text}{i.due ? ` · due ${i.due}` : ""}</li>)}</ul>
          <form style={{ display: "flex", gap: 8 }} onSubmit={(e) => { e.preventDefault(); upd({ actionText: t.actionText }); }}><input aria-label="Action" value={t.actionText} onChange={(e) => setT({ ...t, actionText: e.target.value })} placeholder="Add an action (yours)" /><button className="btn-secondary" disabled={!t.actionText.trim()}>Add</button></form>
          <label>Shared notes (both of you can see)<textarea rows={3} value={t.sharedNotes ?? m.sharedNotes ?? ""} onChange={(e) => setT({ ...t, sharedNotes: e.target.value })} /></label>
          {m.privateNotes !== null && <label>Your private notes (only you, as the manager)<textarea rows={3} value={t.privateNotes ?? m.privateNotes ?? ""} onChange={(e) => setT({ ...t, privateNotes: e.target.value })} /></label>}
          <div><button type="button" className="btn" onClick={() => upd({ ...(t.sharedNotes !== null ? { sharedNotes: t.sharedNotes } : {}), ...(t.privateNotes !== null ? { privateNotes: t.privateNotes } : {}) })}>Save notes</button>{" "}
            <button type="button" className="btn-secondary" onClick={() => upd({ status: "DONE" })}>Mark done</button> <button type="button" className="btn-secondary" onClick={() => upd({ status: "CANCELLED" })}>Cancel</button></div>
        </div>)}
    </section>
  );
}

function Plans() {
  const { myEmployeeId } = useOutletContext(); const { show } = useToast(); const people = usePeople();
  const [emp, setEmp] = useState(myEmployeeId || ""); const [plans, setPlans] = useState([]); const [gaps, setGaps] = useState(null);
  const [f, setF] = useState({ kind: "DEVELOPMENT", title: "", reason: "", reviewOn: "" }); const [step, setStep] = useState({});
  const load = useCallback(() => { if (!emp) return; pfPlans(emp).then(setPlans).catch((e) => { setPlans([]); show(apiErrorMessage(e, "You can't see that person's plans."), "error"); }); setGaps(null); }, [emp, show]);
  useEffect(() => { load(); }, [load]);
  const act = async (fn, ok) => { try { await fn(); if (ok) show(ok, "success"); load(); } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); } };
  return (
    <section className="crm-panel" style={{ display: "grid", gap: 10 }}>
      <h2>Development and improvement plans</h2>
      <select aria-label="Person" value={emp} onChange={(e) => setEmp(e.target.value)}><option value="">Choose a person</option>{people.map((p) => <option key={p.id} value={p.id}>{nm(p)}{p.id === myEmployeeId ? " (me)" : ""}</option>)}</select>
      {emp && <button type="button" className="btn-secondary" onClick={async () => { try { setGaps(await pfGaps(emp)); } catch (e) { show(apiErrorMessage(e, "Couldn't load."), "error"); } }}>Compare skills with the role</button>}
      {gaps && (gaps.hasRequirements ? <table className="acc-table"><thead><tr><th>Skill</th><th>Role expects</th><th>Recorded</th><th>Gap</th></tr></thead><tbody>{gaps.rows.map((x) => <tr key={x.skill}><td>{x.skill}</td><td>{x.required}</td><td>{x.recorded}</td><td>{x.gap}</td></tr>)}</tbody></table> : <p className="crm-muted">No skill levels have been set for this person's role yet.</p>)}
      {gaps && <p className="crm-muted">{gaps.note}</p>}
      {emp && <form style={{ display: "grid", gap: 8, maxWidth: 520 }} onSubmit={(e) => { e.preventDefault(); act(() => pfCreatePlan({ ...f, employeeId: emp, reviewOn: f.reviewOn || undefined }), "Plan created"); }}>
        <select aria-label="Kind" value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}><option value="DEVELOPMENT">Development plan</option><option value="IMPROVEMENT">Improvement plan (manager or HR)</option></select>
        <input aria-label="Title" placeholder="Title" value={f.title} onChange={(e) => setF({ ...f, title: e.target.value })} />
        <textarea aria-label="Reason" rows={2} placeholder={f.kind === "IMPROVEMENT" ? "What is expected and what falls short (required)" : "Why (optional)"} value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} />
        <label>Review on<input type="date" value={f.reviewOn} onChange={(e) => setF({ ...f, reviewOn: e.target.value })} /></label>
        <button className="btn" disabled={!f.title.trim()}>Create plan</button></form>}
      {plans.map((p) => (
        <div key={p.id} className="crm-panel"><strong>{p.title}</strong> · {p.kind.toLowerCase()} · {p.status.toLowerCase()}{p.reviewOn ? ` · review ${p.reviewOn}` : ""}{p.acknowledgedAt ? " · seen by employee" : ""}
          {p.reason && <p>{p.reason}</p>}
          <ul>{p.steps.map((s) => <li key={s.id}><input type="checkbox" checked={s.done} aria-label={s.text} onChange={() => act(() => pfUpdatePlan(p.id, { toggleStepId: s.id }))} /> {s.text}{s.due ? ` · due ${s.due}` : ""}</li>)}</ul>
          {p.status === "ACTIVE" && <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
            <input aria-label="New step" placeholder="Add a step" value={step[p.id] || ""} onChange={(e) => setStep({ ...step, [p.id]: e.target.value })} /><button type="button" className="btn-secondary" disabled={!(step[p.id] || "").trim()} onClick={() => act(async () => { await pfUpdatePlan(p.id, { stepText: step[p.id] }); setStep({ ...step, [p.id]: "" }); })}>Add step</button>
            {p.employeeId === myEmployeeId && !p.acknowledgedAt && <button type="button" className="btn-secondary" onClick={() => act(() => pfUpdatePlan(p.id, { acknowledge: true }), "Noted")}>I have seen this</button>}
            <button type="button" className="btn-secondary" onClick={() => act(() => pfUpdatePlan(p.id, { status: "COMPLETED" }), "Completed")}>Complete</button></div>}
        </div>))}
    </section>
  );
}
