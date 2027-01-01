import { useCallback, useEffect, useState } from "react";
import { emTemplates } from "../../api/crmEmailing";
import { mktDeleteJourney, mktJourneyPeople, mktJourneyReport, mktJourneyStatus, mktJourneys, mktLists, mktRunJourney, mktSaveJourney } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

const TYPES = [["WAIT", "Wait"], ["CREATE_FOLLOW_UP", "Create a follow-up task"], ["ADD_TAG", "Add a tag"], ["SEND_EMAIL", "E-mail a team member"], ["SEND_TEMPLATE", "E-mail the person a template"]];
const FIELDS = {
  WAIT: [["days", "Days to wait"]],
  CREATE_FOLLOW_UP: [["subject", "Task"], ["dueInDays", "Due in (days)"]],
  ADD_TAG: [["tag", "Tag"]],
  SEND_TEMPLATE: [],
  SEND_EMAIL: [["to", "Team member's e-mail, or OWNER"], ["subject", "Subject"], ["body", "Message"]],
};
const describe = (s) => `${(TYPES.find(([k]) => k === s.type) || [s.type, s.type])[1]}${Object.values(s.params || {}).filter(Boolean).length ? `: ${Object.values(s.params).filter(Boolean).join(" · ")}` : ""}`;
const blank = () => ({ type: "ADD_TAG", params: {} });

/** Journeys: timed steps over a list, including template e-mails to consenting people. */
export default function JourneysTab() {
  const { show } = useToast();
  const [journeys, setJourneys] = useState(null);
  const [lists, setLists] = useState([]);
  const [f, setF] = useState({ name: "", listId: "", steps: [blank()] });
  const [people, setPeople] = useState({});
  const [reports, setReports] = useState({});
  const [entry, setEntry] = useState({ field: "", op: "EQUALS", value: "" });
  const [tpls, setTpls] = useState([]);
  const load = useCallback(() => mktJourneys().then(setJourneys).catch((e) => { setJourneys([]); show(apiErrorMessage(e, "Couldn't load journeys."), "error"); }), []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); mktLists().then(setLists).catch(() => {}); emTemplates().then((t) => setTpls(Array.isArray(t) ? t : [])).catch(() => {}); }, [load]);
  const run = async (fn, ok) => { try { const r = await fn(); if (ok) show(typeof ok === "function" ? ok(r) : ok, "success"); load(); return r; } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); } };
  const setStep = (i, patch) => setF({ ...f, steps: f.steps.map((s, n) => (n === i ? { ...s, ...patch } : s)) });
  const setParam = (i, k, v) => setStep(i, { params: { ...f.steps[i].params, [k]: v } });
  const create = async (e) => {
    e.preventDefault();
    const r = await run(() => mktSaveJourney(null, { ...f, entry: entry.field.trim() ? [entry] : [] }), "Journey saved. Start it when you're ready.");
    if (r) { setF({ name: "", listId: "", steps: [blank()] }); setEntry({ field: "", op: "EQUALS", value: "" }); }
  };
  const showReport = async (id) => { try { setReports({ ...reports, [id]: await mktJourneyReport(id) }); } catch (e) { show(apiErrorMessage(e, "Couldn't load."), "error"); } };
  const showPeople = async (id) => { try { setPeople({ ...people, [id]: await mktJourneyPeople(id) }); } catch (e) { show(apiErrorMessage(e, "Couldn't load."), "error"); } };

  return (
    <section className="crm-panel" aria-label="Journeys">
      <h2>Journeys</h2>
      <p className="crm-muted">A journey walks everyone in a list through timed steps: follow-up tasks for their owner, tags, notes to your own team. The template step e-mails only people who agreed to marketing, at most once a day, and a journey with one can't start until the sender details are saved.</p>
      <form onSubmit={create} aria-label="New journey" style={{ display: "grid", gap: 8, maxWidth: 640 }}>
        <input aria-label="Journey name" placeholder="Journey name" value={f.name} maxLength={80} onChange={(e) => setF({ ...f, name: e.target.value })} />
        <select aria-label="List" value={f.listId} onChange={(e) => setF({ ...f, listId: e.target.value })}>
          <option value="">Choose a list…</option>{lists.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}
        </select>
        <fieldset style={{ display: "flex", gap: 6, flexWrap: "wrap", alignItems: "center" }}>
          <legend>Only enrol people who match (optional, checked at every run)</legend>
          <input aria-label="Entry field" placeholder="Field, e.g. status or score" value={entry.field} onChange={(e) => setEntry({ ...entry, field: e.target.value })} />
          <select aria-label="Entry condition" value={entry.op} onChange={(e) => setEntry({ ...entry, op: e.target.value })}>{[["EQUALS", "is"], ["NOT_EQUALS", "is not"], ["CONTAINS", "contains"], ["GT", "is above"], ["LT", "is below"], ["EXISTS", "is filled in"]].map(([k, l]) => <option key={k} value={k}>{l}</option>)}</select>
          {entry.op !== "EXISTS" && <input aria-label="Entry value" placeholder="Value" value={entry.value} onChange={(e) => setEntry({ ...entry, value: e.target.value })} />}
        </fieldset>
        {f.steps.map((s, i) => (
          <fieldset key={i} style={{ display: "flex", gap: 6, flexWrap: "wrap", alignItems: "center" }}>
            <legend>Step {i + 1}</legend>
            <select aria-label={`Step ${i + 1} type`} value={s.type} onChange={(e) => setStep(i, { type: e.target.value, params: {} })}>{TYPES.map(([k, l]) => <option key={k} value={k}>{l}</option>)}</select>
            {s.type === "SEND_TEMPLATE" && <select aria-label={`Step ${i + 1} template`} value={s.params.templateId || ""} onChange={(e) => setParam(i, "templateId", e.target.value)}><option value="">Choose a template…</option>{tpls.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}</select>}
            {(FIELDS[s.type] || []).map(([k, l]) => <input key={k} aria-label={`Step ${i + 1} ${l}`} placeholder={l} value={s.params[k] || ""} onChange={(e) => setParam(i, k, e.target.value)} />)}
            {f.steps.length > 1 && <button type="button" className="btn-secondary" onClick={() => setF({ ...f, steps: f.steps.filter((_, n) => n !== i) })}>Remove step {i + 1}</button>}
          </fieldset>
        ))}
        <div style={{ display: "flex", gap: 8 }}>
          <button type="button" className="btn-secondary" disabled={f.steps.length >= 10} onClick={() => setF({ ...f, steps: [...f.steps, blank()] })}>Add a step</button>
          <button className="btn" disabled={!f.name.trim() || !f.listId}>Save journey</button>
        </div>
      </form>
      {!journeys ? <p role="status">Loading…</p> : journeys.length === 0 ? <p className="crm-muted">No journeys yet.</p> : (
        <ul>{journeys.map((j) => (
          <li key={j.id}>
            <strong>{j.name}</strong> · {j.status.toLowerCase()} · {j.people.active} in progress, {j.people.done} finished, {j.people.exited} left
            <ol>{j.steps.map((s, i) => <li key={i}>{describe(s)}</li>)}</ol>
            {j.status !== "ACTIVE" && <button type="button" className="btn-secondary" onClick={() => run(() => mktJourneyStatus(j.id, "ACTIVE"), "Journey started.")}>Start {j.name}</button>}{" "}
            {j.status === "ACTIVE" && <button type="button" className="btn-secondary" onClick={() => run(() => mktJourneyStatus(j.id, "PAUSED"), "Journey paused.")}>Pause {j.name}</button>}{" "}
            {j.status === "ACTIVE" && <button type="button" className="btn-secondary" onClick={() => run(() => mktRunJourney(j.id), (r) => `Checked now: ${r.enrolled} added, ${r.processed} moved on.`)}>Run {j.name} now</button>}{" "}
            <button type="button" className="btn-secondary" onClick={() => showPeople(j.id)}>Who is in {j.name}</button>{" "}
            <button type="button" className="btn-secondary" onClick={() => showReport(j.id)}>Step report for {j.name}</button>{" "}
            {j.status !== "ACTIVE" && <button type="button" className="btn-secondary" onClick={() => run(() => mktDeleteJourney(j.id), "Journey deleted.")}>Delete {j.name}</button>}
            {Array.isArray(j.entry) && j.entry.length > 0 && <p className="crm-muted">Enrols only people where {j.entry.map((c) => `${c.field} ${String(c.op).toLowerCase().replace("_", " ")} ${c.value || ""}`.trim()).join(" and ")}.</p>}
            {reports[j.id] && <table aria-label={`Step report for ${j.name}`}><thead><tr><th>Step</th><th>Reached</th><th>Waiting here</th></tr></thead><tbody>{(Array.isArray(reports[j.id].steps) ? reports[j.id].steps : []).map((r) => <tr key={r.step}><td>{r.step}. {r.type}</td><td>{r.reached}</td><td>{r.waitingHere}</td></tr>)}</tbody></table>}
            {people[j.id] && (people[j.id].length === 0 ? <p className="crm-muted">Nobody yet.</p> : <ul>{people[j.id].map((p) => <li key={p.recordId}>{p.recordType.toLowerCase()} {p.recordId}: {p.status.toLowerCase()}{p.exitReason ? ` (${p.exitReason})` : ""}</li>)}</ul>)}
          </li>))}</ul>)}
    </section>
  );
}
