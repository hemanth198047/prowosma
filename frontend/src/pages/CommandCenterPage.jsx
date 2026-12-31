import { useState } from "react";
import { Link } from "react-router-dom";
import PageHeader from "../components/PageHeader";
import { Form, Gate, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";
import { AskPanel, FollowupsPanel, DiagnosticsPanel } from "../components/command/CommandAssistPanels";

const YES = [["sellsProducts", "We sell physical products"], ["sellsOnline", "We sell online or at a counter"], ["buysFromSuppliers", "We buy from suppliers"], ["makesProducts", "We make products from parts"], ["sendsTechnicians", "We send people to customers' sites"], ["recurringBilling", "We bill customers on a schedule"], ["buildsSoftware", "We build software"], ["tracksAssets", "We own equipment to track"], ["staffExpenses", "Staff spend money for the business"], ["hasBoard", "We have a board or shareholders"], ["handlesPersonalData", "We handle personal data"], ["needsCustomTools", "We need small custom tools"], ["plansAhead", "We plan budgets or forecasts"], ["collectsForms", "We collect information with forms"]];

/** Setup guide, what needs attention, decisions memory and feedback. Recommendations come from fixed rules, not AI. */
export default function CommandCenterPage() {
  const [tab, setTab] = useState("today");
  const [state, reload] = usePage(() => api.ccMe());
  return (
    <Gate state={state} name="Command centre" flag="command" onRetry={reload}>{(me) => (
      <div className="acc-page">
        <PageHeader title="Command centre" description="What needs you today, a guided setup that recommends modules from fixed rules, a record of decisions, and feedback. Explanations are fixed definitions. Nothing is emailed and nothing here changes your data." />
        <Tabs tabs={[["today", "Today"], ["ask", "Ask"], ["followups", "Follow-ups"], ...(me.manager ? [["setup", "Setup guide"], ["activity", "Activity"], ["fixes", "Diagnostics"]] : []), ["decisions", "Decisions"], ["feedback", "Feedback"], ["explain", "Explain"], ["limits", "Not built"]]} value={tab} onChange={setTab} />
        {tab === "today" && <Today manager={me.manager} />}
        {tab === "ask" && <AskPanel manager={me.manager} />}
        {tab === "followups" && <FollowupsPanel />}
        {tab === "fixes" && <DiagnosticsPanel />}
        {tab === "setup" && <Setup />}
        {tab === "activity" && <Activity />}
        {tab === "decisions" && <Decisions />}
        {tab === "feedback" && <Feedback manager={me.manager} />}
        {tab === "explain" && <Explain />}
        {tab === "limits" && <Limits />}
      </div>
    )}</Gate>
  );
}

function Today({ manager }) {
  const [s] = usePage(async () => ({ b: await api.ccBriefing(), a: await api.ccAttention(), h: manager ? await api.ccHealth() : null }));
  const d = s.data;
  if (!d) return <p>{s.error ? "Couldn't load." : "Loading…"}</p>;
  return (
    <div>
      <div className="crm-panel"><h3>{d.b.greeting} ({d.b.date})</h3>{(d.b?.lines || []).length ? <ul>{(d.b?.lines || []).map((l) => <li key={l}>{l}</li>)}</ul> : <p>Nothing is waiting.</p>}<p>{d.b.activeDecisions} active decisions on record.</p></div>
      <Table title="Needs attention" rows={(d.a?.items || []).map((i, n) => ({ ...i, id: n }))} cols={[["text", "What"], ["count", "How many"], ["module", "Area"]]} actions={(i) => <Link className="btn btn-secondary" to={i.link}>Open</Link>} empty="Nothing needs attention." />
      {d.h && <Table title="Health by area" rows={(d.h?.areas || []).map((x) => ({ ...x, id: x.module }))} cols={[["module", "Area"], ["waiting", "Waiting"], ["status", "Status"]]} />}
      {d.h && <p>{d.h.rule}</p>}
    </div>
  );
}

function Setup() {
  const [past, reload] = usePage(() => api.ccSetups());
  const [run, busy] = useRun(reload);
  const [rec, setRec] = useState(null);
  const [pick, setPick] = useState({});
  const [answers, setAnswers] = useState(null);
  const recommend = async (b) => { const r = await run(() => api.ccRecommend(b)); if (r) { setRec(r); setAnswers(b); setPick(Object.fromEntries(r.modules.map((m) => [m.key, m.recommended || (m.currentlyOn && false)]))); } };
  const apply = () => {
    const enable = rec.modules.filter((m) => pick[m.key]).map((m) => m.key), disable = rec.modules.filter((m) => !pick[m.key] && m.currentlyOn).map((m) => m.key);
    if (!window.confirm(`Turn on ${enable.length} and turn off ${disable.length} module(s)? Turning a module off hides it. Nothing is deleted and you can undo this.`)) return;
    run(() => api.ccApply({ enable, disable, answers, confirmSecGovOff: disable.includes("secgov") && window.confirm("Security and governance will be hidden as well. Continue?") }), "Applied.");
  };
  return (
    <div>
      <Form title="Tell us about your business" fields={[{ k: "industry", label: "Kind of business", type: "select", req: true, options: [["AGENCY", "Agency"], ["RETAIL", "Retail"], ["SOFTWARE", "Software"], ["MANUFACTURING", "Manufacturing"], ["FIELD_SERVICES", "Field services"], ["SERVICES", "Other services"], ["OTHER", "Something else"]] }, { k: "teamSize", label: "People in the team", type: "number", req: true }, ...YES.map(([k, label]) => ({ k, label, type: "checkbox" }))]} submit="Recommend" busy={busy} onSubmit={recommend} />
      {rec && <div className="crm-panel"><h3>Review the recommendation</h3><p>{rec.basis}</p>
        {rec.modules.map((m) => <div key={m.key}><label><input type="checkbox" checked={!!pick[m.key]} onChange={(e) => setPick({ ...pick, [m.key]: e.target.checked })} /> <strong>{m.label}</strong> {m.currentlyOn ? "(on now)" : "(off now)"} {m.description}{m.reasons.length > 0 && <em> Because: {m.reasons.join("; ")}.</em>}</label></div>)}
        <button className="btn btn-primary" type="button" disabled={busy} onClick={apply}>Apply my choices</button>
        <Table title="Then work through this" rows={rec.checklist.map((c, n) => ({ ...c, id: n }))} cols={[["text", "Step"]]} actions={(c) => <Link className="btn btn-secondary" to={c.link}>Go</Link>} />
      </div>}
      <Table title="Earlier changes" rows={past.data || []} cols={[["createdAt", "When"], ["appliedBy", "By"], ["status", "Status"]]} actions={(r) => r.status === "APPLIED" ? <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.ccUndo(r.id), "Undone.")}>Undo</button> : null} />
    </div>
  );
}

function Activity() {
  const [s] = usePage(() => api.ccActivity());
  return <Table title="Recent activity across the newer modules" rows={s.data || []} cols={[["at", "When"], ["module", "Module"], ["type", "Type"], ["action", "Action"], ["by", "By"], ["note", "Note"]]} />;
}

function Decisions() {
  const [q, setQ] = useState("");
  const [s, reload] = usePage(() => api.ccDecisions(q), [q]);
  const [run, busy] = useRun(reload);
  return (
    <div>
      <Form title="Record a decision" fields={[{ k: "title", label: "Title", req: true }, { k: "context", label: "Background", type: "textarea" }, { k: "decision", label: "What was decided", type: "textarea", req: true }, { k: "alternatives", label: "Options considered", type: "textarea" }, { k: "decidedBy", label: "Decided by" }, { k: "decidedOn", label: "Date", type: "date" }, { k: "tags", label: "Tags (comma separated)" }]} submit="Record" busy={busy} onSubmit={(b) => run(() => api.ccAddDecision(b), "Recorded.")} />
      <p><label>Search <input value={q} onChange={(e) => setQ(e.target.value)} /></label></p>
      <Table rows={s.data || []} cols={[["decidedOn", "Date"], ["title", "Decision"], ["decision", "What"], ["decidedBy", "By"], ["status", "Status"]]} actions={(d) => d.status === "ACTIVE" ? <button className="btn btn-secondary" type="button" onClick={() => { const decision = window.prompt("What replaces it?"); if (decision) run(() => api.ccAddDecision({ title: d.title + " (revised)", decision, supersedes: d.id }), "Replaced."); }}>Replace</button> : null} />
    </div>
  );
}

function Feedback({ manager }) {
  const [s, reload] = usePage(() => api.ccFeedback());
  const [run, busy] = useRun(reload);
  return (
    <div>
      <Form title="Tell us something" fields={[{ k: "kind", label: "Kind", type: "select", options: [["IDEA", "Idea"], ["PROBLEM", "Problem"], ["PRAISE", "Praise"]] }, { k: "area", label: "Which part" }, { k: "text", label: "What", type: "textarea", req: true }]} submit="Send" busy={busy} onSubmit={(b) => run(() => api.ccAddFeedback(b), "Thank you.")} />
      <Table rows={s.data || []} cols={[["kind", "Kind"], ["area", "Area"], ["text", "Text"], ["from", "From"], ["status", "Status"], ["reply", "Reply"]]} actions={(f) => manager ? ["ACKNOWLEDGED", "PLANNED", "DONE", "DECLINED"].map((st) => <button key={st} className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const reply = window.prompt("Reply (optional)") || undefined; run(() => api.ccTriage(f.id, st, reply), "Updated."); }}>{st.toLowerCase()}</button>) : null} />
    </div>
  );
}

function Explain() {
  const [term, setTerm] = useState("");
  const [r, setR] = useState(null);
  return (
    <div>
      <p>Look up what a measure means. These are fixed definitions.</p>
      <input value={term} onChange={(e) => setTerm(e.target.value)} placeholder="MRR, churn, runway…" /> <button className="btn btn-primary" type="button" onClick={async () => setR(await api.ccExplain(term))}>Explain</button>
      {r && (r.found ? <div className="crm-panel"><h3>{r.term}</h3><p>{r.meaning}</p></div> : <p>I only know: {(r.known || []).join(", ")}.</p>)}
    </div>
  );
}

function Limits() {
  const [s] = usePage(() => api.ccNotBuilt());
  return <Table title="What this does not do" rows={(s.data || []).map((x, n) => ({ ...x, id: n }))} cols={[["item", "Item"], ["state", "State"], ["note", "Note"]]} />;
}
