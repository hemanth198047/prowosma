import { useCallback, useEffect, useState } from "react";
import { closeSurvey, getSurveyResults, getSurveys, publishSurvey, respondSurvey, saveSurvey } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const QTYPES = [["RATING", "Rating 1 to 5"], ["NPS", "Recommend 0 to 10"], ["YESNO", "Yes or no"], ["CHOICE", "Pick one"], ["TEXT", "Free text"]];
const BLANK_Q = { text: "", type: "RATING", required: true, options: "" };

function Question({ q, value, onChange }) {
  const id = `sq-${q.id}`;
  const label = <span>{q.text}{q.required ? "" : " (optional)"}</span>;
  if (q.type === "RATING" || q.type === "NPS") {
    const vals = q.type === "RATING" ? [1, 2, 3, 4, 5] : [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10];
    return <fieldset><legend>{label}</legend>{vals.map((v) => <label key={v} style={{ marginRight: 8 }}><input type="radio" name={id} checked={String(value) === String(v)} onChange={() => onChange(v)} /> {v}</label>)}</fieldset>;
  }
  if (q.type === "YESNO") return <fieldset><legend>{label}</legend>{["YES", "NO"].map((v) => <label key={v} style={{ marginRight: 8 }}><input type="radio" name={id} checked={value === v} onChange={() => onChange(v)} /> {v === "YES" ? "Yes" : "No"}</label>)}</fieldset>;
  if (q.type === "CHOICE") return <label>{label}<select value={value || ""} onChange={(e) => onChange(e.target.value)}><option value="">Choose</option>{q.options.map((o) => <option key={o} value={o}>{o}</option>)}</select></label>;
  return <label>{label}<textarea rows={2} maxLength={1000} value={value || ""} onChange={(e) => onChange(e.target.value)} /></label>;
}

function Results({ r }) {
  if (r.hidden) return <p role="status">{r.message} ({r.responses} so far)</p>;
  return (
    <div>
      <p>{r.responses} of {r.eligible} answered{r.responseRatePercent != null ? ` (${r.responseRatePercent}%)` : ""}.</p>
      {r.questions.map((q) => (
        <article key={q.id} className="crm-panel">
          <h5>{q.text}</h5>
          {q.type === "RATING" && <p>Average {q.average ?? "n/a"} from {q.answered}. {Object.entries(q.distribution).map(([k, v]) => `${k}: ${v}`).join(", ")}</p>}
          {q.type === "NPS" && <p>Score {q.score ?? "n/a"} ({q.promoters} promoters, {q.passives} passives, {q.detractors} detractors)</p>}
          {(q.type === "YESNO" || q.type === "CHOICE") && <ul>{Object.entries(q.counts).map(([k, v]) => <li key={k}>{k}: {v}</li>)}</ul>}
          {q.type === "TEXT" && (q.comments.length === 0 ? <p className="muted">No comments.</p> : <ul>{q.comments.map((c, i) => <li key={i}>{c}</li>)}</ul>)}
        </article>
      ))}
    </div>
  );
}

/** Surveys: employees answer the open ones; HR drafts, publishes, closes and reads results. Anonymous results stay hidden until enough people have answered. */
export default function SurveysSection({ admin }) {
  const { show } = useToast();
  const [list, setList] = useState(null);
  const [error, setError] = useState(false);
  const [answers, setAnswers] = useState({});
  const [results, setResults] = useState({});
  const [f, setF] = useState({ title: "", description: "", anonymous: true, closesOn: "", questions: [{ ...BLANK_Q }] });

  const load = useCallback(async () => { try { setError(false); setList(await getSurveys()); } catch { setError(true); } }, []);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { const r = await fn(); if (ok) show(ok, "success"); await load(); return r; } catch (x) { show(errText(x, "That didn't work."), "error"); return null; } }

  if (error) return <p role="alert">Couldn't load surveys. <button className="btn" type="button" onClick={load}>Retry</button></p>;
  if (!list) return <p role="status">Loading surveys…</p>;
  const setQ = (i, k, v) => setF({ ...f, questions: f.questions.map((q, j) => (j === i ? { ...q, [k]: v } : q)) });
  function create(e) {
    e.preventDefault();
    const questions = f.questions.map((q) => ({ text: q.text, type: q.type, required: q.required, ...(q.type === "CHOICE" ? { options: q.options.split(",").map((o) => o.trim()).filter(Boolean) } : {}) }));
    run(() => saveSurvey(null, { title: f.title, description: f.description || undefined, anonymous: f.anonymous, closesOn: f.closesOn || undefined, questions }), "Draft saved.").then((r) => r && setF({ title: "", description: "", anonymous: true, closesOn: "", questions: [{ ...BLANK_Q }] }));
  }
  async function showResults(id) { try { setResults({ ...results, [id]: await getSurveyResults(id) }); } catch (x) { show(errText(x, "Couldn't load results."), "error"); } }

  return (
    <section aria-label="Surveys">
      <h3>Surveys</h3>
      {list.length === 0 && <p className="muted">{admin ? "No surveys yet." : "There is no survey waiting for you."}</p>}
      {!admin && list.map((s) => (
        <article key={s.id} className="crm-panel">
          <h4>{s.title}</h4>
          <p className="muted">{s.anonymous ? "Anonymous: your answers are stored without your name." : "Your name is stored with your answers."}{s.closesOn ? ` Closes ${s.closesOn}.` : ""}</p>
          {s.answered ? <p><strong>Thank you, you have answered.</strong></p> : (
            <form onSubmit={(e) => { e.preventDefault(); run(() => respondSurvey(s.id, answers[s.id] || {}), "Thank you."); }}>
              {s.questions.map((q) => <Question key={q.id} q={q} value={(answers[s.id] || {})[q.id]} onChange={(v) => setAnswers({ ...answers, [s.id]: { ...(answers[s.id] || {}), [q.id]: v } })} />)}
              <button className="btn" type="submit">Submit answers</button>
            </form>
          )}
        </article>
      ))}
      {admin && list.map((s) => (
        <article key={s.id} className="crm-panel">
          <h4>{s.title} <span className="muted">({s.status.toLowerCase()}, {s.responses} answers, {s.anonymous ? "anonymous" : "named"})</span></h4>
          {s.status === "DRAFT" && <button className="btn" type="button" onClick={() => { if (window.confirm("Publish this survey? Its questions can't be changed afterwards.")) run(() => publishSurvey(s.id), "Published."); }}>Publish</button>}
          {s.status === "OPEN" && <button className="btn" type="button" onClick={() => { if (window.confirm("Close this survey? Nobody can answer afterwards.")) run(() => closeSurvey(s.id), "Closed."); }}>Close</button>}
          {s.status !== "DRAFT" && <> <button className="btn" type="button" onClick={() => showResults(s.id)}>Results</button></>}
          {results[s.id] && <Results r={results[s.id]} />}
        </article>
      ))}
      {admin && (
        <form className="crm-panel acc-form-grid" aria-label="New survey" onSubmit={create}>
          <h4>New survey</h4>
          <label>Title<input required maxLength={150} value={f.title} onChange={(e) => setF({ ...f, title: e.target.value })} /></label>
          <label>About<textarea rows={2} maxLength={1000} value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} /></label>
          <label><input type="checkbox" checked={f.anonymous} onChange={(e) => setF({ ...f, anonymous: e.target.checked })} /> Anonymous</label>
          <label>Closes on<input type="date" value={f.closesOn} onChange={(e) => setF({ ...f, closesOn: e.target.value })} /></label>
          {f.questions.map((q, i) => (
            <div key={i} className="acc-form-grid">
              <label>Question {i + 1}<input required maxLength={300} value={q.text} onChange={(e) => setQ(i, "text", e.target.value)} /></label>
              <label>Type<select value={q.type} onChange={(e) => setQ(i, "type", e.target.value)}>{QTYPES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
              {q.type === "CHOICE" && <label>Options (comma separated)<input value={q.options} onChange={(e) => setQ(i, "options", e.target.value)} /></label>}
              <label><input type="checkbox" checked={q.required} onChange={(e) => setQ(i, "required", e.target.checked)} /> Required</label>
            </div>
          ))}
          <button className="btn" type="button" onClick={() => setF({ ...f, questions: [...f.questions, { ...BLANK_Q }] })}>Add a question</button>
          <button className="btn" type="submit">Save draft</button>
        </form>
      )}
    </section>
  );
}
