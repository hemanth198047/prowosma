import { useCallback, useEffect, useState } from "react";
import { addCandidate, addRequisition, applyToJob, closeJob, convertOffer, getApplications, getCandidates, getJobs, getOffers, getRecruitingAnalytics, getRequisitions, moveApplication, offerAction, openJob, prepareOffer, requisitionAction, scheduleInterview } from "../../api/recruiting";
import { listEmployees } from "../../api/hr";
import { useToast } from "../../components/ToastContext";
import CareersAndCosts from "./CareersAndCosts";
import HiringRecords from "./HiringRecords";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const NEXT = ["SCREEN", "INTERVIEW", "OFFER"];

/** Recruitment: requisitions, jobs, candidates, the pipeline, interviews and offers. Every consequential step is taken by a person. */
export default function RecruitingView() {
  const { show } = useToast();
  const [d, setD] = useState(null);
  const [people, setPeople] = useState([]);
  const [rf, setRf] = useState({ title: "", headcount: "1", justification: "" });
  const [jf, setJf] = useState({ requisitionId: "", description: "", location: "" });
  const [cf, setCf] = useState({ firstName: "", lastName: "", email: "", source: "DIRECT", tags: "" });
  const [af, setAf] = useState({ candidateId: "", jobId: "" });
  const [q, setQ] = useState("");
  const load = useCallback(async () => {
    try {
      const [requisitions, jobs, candidates, applications, offers, analytics] = await Promise.all([getRequisitions(), getJobs(), getCandidates(q), getApplications(), getOffers(), getRecruitingAnalytics()]);
      setD({ requisitions, jobs, candidates, applications, offers, analytics });
      setPeople((await listEmployees({ size: 100 })).items || []);
    } catch { setD(false); }
  }, [q]);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { await fn(); if (ok) show(ok, "success"); load(); return true; } catch (x) { show(errText(x, "That didn't work."), "error"); return false; } }
  if (d === false) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load recruiting.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  if (!d) return <div className="crm-page" role="status">Loading…</div>;
  const offerFor = (appId) => d.offers.find((o) => o.applicationId === appId && !["WITHDRAWN", "DECLINED"].includes(o.status));
  return (
    <div className="crm-page">
      <p className="muted">{d.analytics.openJobs} open jobs, {d.analytics.hires} hires{d.analytics.averageDaysToHire != null ? `, ${d.analytics.averageDaysToHire} days on average from application to hire` : ""}. Nothing here rejects or hires anyone automatically.</p>
      <section>
        <h3>Requisitions</h3>
        <form className="crm-panel acc-form-grid" aria-label="New requisition" onSubmit={async (e) => { e.preventDefault(); if (await run(() => addRequisition(rf), "Requisition saved.")) setRf({ title: "", headcount: "1", justification: "" }); }}>
          <label>Role<input required maxLength={120} value={rf.title} onChange={(e) => setRf({ ...rf, title: e.target.value })} /></label>
          <label>People needed<input type="number" min={1} value={rf.headcount} onChange={(e) => setRf({ ...rf, headcount: e.target.value })} /></label>
          <label>Why<input required maxLength={1000} value={rf.justification} onChange={(e) => setRf({ ...rf, justification: e.target.value })} /></label>
          <button className="btn" type="submit">Save requisition</button>
        </form>
        <table className="crm-table"><thead><tr><th>Role</th><th className="acc-num">Filled</th><th>Status</th><th /></tr></thead><tbody>{d.requisitions.map((r) => (
          <tr key={r.id}><td>{r.title}</td><td className="acc-num">{r.filled}/{r.headcount}</td><td>{r.status}</td><td>
            {r.status === "DRAFT" && <button className="btn" type="button" onClick={() => run(() => requisitionAction(r.id, "submit"), "Sent for approval.")}>Send for approval</button>}
            {r.status === "PENDING" && <><button className="btn" type="button" onClick={() => run(() => requisitionAction(r.id, "approve"), "Approved.")}>Approve</button>{" "}<button className="btn" type="button" onClick={() => { const n = window.prompt("Why is it rejected?"); if (n) run(() => requisitionAction(r.id, "reject", n), "Rejected."); }}>Reject</button></>}
          </td></tr>))}</tbody></table>
      </section>
      <section>
        <h3>Jobs</h3>
        <form className="crm-panel acc-form-grid" aria-label="Open a job" onSubmit={async (e) => { e.preventDefault(); if (await run(() => openJob(jf), "Job opened.")) setJf({ requisitionId: "", description: "", location: "" }); }}>
          <label>From requisition<select required value={jf.requisitionId} onChange={(e) => setJf({ ...jf, requisitionId: e.target.value })}><option value="">Choose…</option>{d.requisitions.filter((r) => r.status === "APPROVED").map((r) => <option key={r.id} value={r.id}>{r.title}</option>)}</select></label>
          <label>Location<input value={jf.location} onChange={(e) => setJf({ ...jf, location: e.target.value })} /></label>
          <label>Description<textarea required rows={3} value={jf.description} onChange={(e) => setJf({ ...jf, description: e.target.value })} /></label>
          <button className="btn" type="submit">Open job</button>
        </form>
        <ul>{d.jobs.map((j) => <li key={j.id}>{j.title} ({j.status}, {j.applications} applications){j.status === "OPEN" && <>{" "}<button className="btn" type="button" aria-label={`Close ${j.title}`} onClick={() => run(() => closeJob(j.id), "Closed.")}>Close</button></>}</li>)}</ul>
      </section>
      <section>
        <h3>Candidates</h3>
        <label>Search<input aria-label="Search candidates" value={q} onChange={(e) => setQ(e.target.value)} placeholder="Name, email or tag" /></label>
        <form className="crm-panel acc-form-grid" aria-label="New candidate" onSubmit={async (e) => { e.preventDefault(); if (await run(() => addCandidate({ ...cf, tags: cf.tags.split(",").map((t) => t.trim()).filter(Boolean) }), "Candidate added.")) setCf({ firstName: "", lastName: "", email: "", source: "DIRECT", tags: "" }); }}>
          <label>First name<input required value={cf.firstName} onChange={(e) => setCf({ ...cf, firstName: e.target.value })} /></label>
          <label>Last name<input required value={cf.lastName} onChange={(e) => setCf({ ...cf, lastName: e.target.value })} /></label>
          <label>Email<input type="email" required value={cf.email} onChange={(e) => setCf({ ...cf, email: e.target.value })} /></label>
          <label>Tags, comma separated<input value={cf.tags} onChange={(e) => setCf({ ...cf, tags: e.target.value })} /></label>
          <button className="btn" type="submit">Add candidate</button>
        </form>
        <form className="crm-panel acc-form-grid" aria-label="Add to a job" onSubmit={async (e) => { e.preventDefault(); await run(() => applyToJob(af), "Added to the pipeline."); }}>
          <label>Candidate<select required value={af.candidateId} onChange={(e) => setAf({ ...af, candidateId: e.target.value })}><option value="">Choose…</option>{d.candidates.map((k) => <option key={k.id} value={k.id}>{k.firstName} {k.lastName}</option>)}</select></label>
          <label>Job<select required value={af.jobId} onChange={(e) => setAf({ ...af, jobId: e.target.value })}><option value="">Choose…</option>{d.jobs.filter((j) => j.status === "OPEN").map((j) => <option key={j.id} value={j.id}>{j.title}</option>)}</select></label>
          <button className="btn" type="submit">Add to pipeline</button>
        </form>
      </section>
      <section>
        <h3>Pipeline</h3>
        <table className="crm-table"><thead><tr><th>Candidate</th><th>Job</th><th>Stage</th><th /></tr></thead><tbody>{d.applications.map((a) => {
          const o = offerFor(a.id);
          return <tr key={a.id}><td>{a.candidate}</td><td>{a.job}</td><td>{a.stage}{a.decisionReason ? `: ${a.decisionReason}` : ""}{o ? ` (offer ${o.status.toLowerCase().replace("_", " ")})` : ""}</td><td>
            {!["HIRED", "REJECTED", "WITHDRAWN"].includes(a.stage) && <>
              {NEXT.filter((s) => s !== a.stage).map((s) => <button key={s} className="btn" type="button" onClick={() => run(() => moveApplication(a.id, { stage: s }), "Moved.")}>Move to {s.toLowerCase()}</button>)}{" "}
              <button className="btn" type="button" onClick={() => { const at = window.prompt("Interview time (e.g. 2026-03-02T09:30:00Z)"); const round = at && window.prompt("Round name"); const panel = round && people.length ? window.prompt(`Interviewer ids, comma separated.\n${people.slice(0, 8).map((p) => `${p.firstName}: ${p.id}`).join("\n")}`) : null; if (panel) run(() => scheduleInterview(a.id, { scheduledAt: at, round, panel: panel.split(",").map((s) => s.trim()) }), "Interview scheduled."); }}>Schedule interview</button>{" "}
              <button className="btn" type="button" onClick={() => { const r = window.prompt("Reason for rejecting (a person decides this)"); if (r) run(() => moveApplication(a.id, { stage: "REJECTED", note: r }), "Rejected."); }}>Reject</button>
              {a.stage === "OFFER" && !o && <>{" "}<button className="btn" type="button" onClick={() => { const amt = window.prompt("Monthly amount"); const cur = amt && window.prompt("Currency (3 letters)"); const sd = cur && window.prompt("Start date (YYYY-MM-DD)"); if (sd) run(() => prepareOffer(a.id, { monthlyAmount: amt, currency: cur, startDate: sd }), "Offer drafted."); }}>Draft offer</button></>}
            </>}
            {o && <>{" "}{o.status === "DRAFT" && <button className="btn" type="button" onClick={() => run(() => offerAction(o.id, "submit"), "Sent for approval.")}>Submit offer</button>}
              {o.status === "PENDING_APPROVAL" && <button className="btn" type="button" onClick={() => run(() => offerAction(o.id, "approve"), "Offer approved.")}>Approve offer</button>}
              {o.status === "APPROVED" && <button className="btn" type="button" onClick={() => run(() => offerAction(o.id, "sent"), "Recorded as sent.")}>Mark offer sent</button>}
              {o.status === "SENT" && <><button className="btn" type="button" onClick={() => run(() => offerAction(o.id, "accepted"), "Recorded.")}>Candidate accepted</button>{" "}<button className="btn" type="button" onClick={() => run(() => offerAction(o.id, "declined"), "Recorded.")}>Candidate declined</button></>}
              {o.status === "ACCEPTED" && <button className="btn" type="button" onClick={() => run(() => convertOffer(o.id), "Employee record created.")}>Create employee</button>}</>}
          </td></tr>; })}</tbody></table>
      </section>
      <CareersAndCosts jobs={d.jobs} costPerHire={d.analytics.costPerHire} onChanged={load} />
      <HiringRecords candidates={d.candidates} applications={d.applications} />
    </div>
  );
}

/** Interviews I'm on the panel of, with a scorecard form. */
export function MyInterviewsView() {
  const { show } = useToast();
  const [items, setItems] = useState(null);
  const [f, setF] = useState({});
  useEffect(() => { import("../../api/recruiting").then((m) => m.getInterviews()).then(setItems).catch(() => setItems(false)); }, []);
  if (items === false) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load interviews.</p></div></div>;
  if (!items) return <div className="crm-page" role="status">Loading…</div>;
  if (items.length === 0) return <div className="crm-page"><div className="empty-state"><p>You aren't on any interview panels.</p></div></div>;
  return (
    <div className="crm-page">
      {items.map((i) => { const v = f[i.id] || { rating: "3", recommendation: "YES", comments: "" }; const set = (p) => setF({ ...f, [i.id]: { ...v, ...p } });
        return (
          <form key={i.id} className="crm-panel acc-form-grid" aria-label={`Scorecard for ${i.round}`} onSubmit={async (e) => { e.preventDefault(); try { const { submitScorecard } = await import("../../api/recruiting"); await submitScorecard(i.id, v); show("Scorecard submitted.", "success"); } catch (x) { show(errText(x, "Couldn't submit."), "error"); } }}>
            <h4>{i.round}, {new Date(i.scheduledAt).toLocaleString()} ({i.status})</h4>
            <label>Rating (1 to 5)<input type="number" min={1} max={5} value={v.rating} onChange={(e) => set({ rating: e.target.value })} /></label>
            <label>Recommendation<select value={v.recommendation} onChange={(e) => set({ recommendation: e.target.value })}>{["STRONG_YES", "YES", "NO", "STRONG_NO"].map((r) => <option key={r} value={r}>{r.replace("_", " ").toLowerCase()}</option>)}</select></label>
            <label>Comments, about the work shown only<textarea required rows={3} value={v.comments} onChange={(e) => set({ comments: e.target.value })} /></label>
            <button className="btn" type="submit">Submit scorecard</button>
          </form>); })}
    </div>
  );
}
