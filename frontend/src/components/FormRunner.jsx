import { useMemo, useState } from "react";

const test = (c, answers) => {
  if (!c || !c.field) return true;
  const a = answers[c.field];
  const have = Array.isArray(a) ? a.map(String) : a === undefined || a === null || a === "" ? [] : [String(a)];
  const want = String(c.value ?? "");
  switch (c.op || "EQ") {
    case "EMPTY": return have.length === 0;
    case "NOT_EMPTY": return have.length > 0;
    case "EQ": return have.includes(want);
    case "NE": return !have.includes(want);
    case "CONTAINS": return have.some((h) => h.toLowerCase().includes(want.toLowerCase()));
    case "GT": return have.length > 0 && Number(have[0]) > Number(want);
    case "LT": return have.length > 0 && Number(have[0]) < Number(want);
    case "GTE": return have.length > 0 && Number(have[0]) >= Number(want);
    case "LTE": return have.length > 0 && Number(have[0]) <= Number(want);
    default: return false;
  }
};

/** Walks the pages the same way the server does (branches only jump forward). The server re-checks everything. */
function pathOf(pages, answers) {
  const out = []; let i = 0;
  while (i >= 0 && i < pages.length) {
    out.push(i); let next = i + 1;
    for (const b of pages[i].branches || []) if (test(b, answers)) { next = b.goto; break; }
    if (next <= i) break; i = next;
  }
  return out;
}

/** Fills in a form one page at a time. Used for both the public page and the sign-in-only form. */
export default function FormRunner({ form, onSubmit, onSaveDraft, onResume, onUpload, honeypot = false }) {
  const [agreed, setAgreed] = useState(false);
  const [upNames, setUpNames] = useState({});
  const [answers, setAnswers] = useState({});
  const [step, setStep] = useState(0);
  const [done, setDone] = useState(null);
  const [error, setError] = useState("");
  const [code, setCode] = useState("");
  const [resume, setResume] = useState("");
  const [busy, setBusy] = useState(false);
  const [hp, setHp] = useState("");
  const path = useMemo(() => pathOf(Array.isArray(form?.pages) ? form.pages : [], answers), [form, answers]);
  const pageIdx = path[Math.min(step, path.length - 1)];
  const page = form?.pages?.[pageIdx];
  const last = step >= path.length - 1;
  const set = (id, v) => setAnswers((a) => ({ ...a, [id]: v }));
  const visible = (f) => test(f.visibleIf, answers);
  const pageMissing = () => (page.fields || []).filter((f) => visible(f) && f.required && f.type !== "CALC" && (answers[f.id] === undefined || answers[f.id] === "" || (Array.isArray(answers[f.id]) && !answers[f.id].length)));

  if (!page) return <p role="alert">This form has no pages to fill in.</p>;
  if (done) return <div role="status"><h2>Thank you</h2><p>{done.message || "Your response was recorded."}</p>{done.score !== undefined && <p>Your score: {done.score} out of {done.maxScore}.</p>}</div>;

  const next = () => { const m = pageMissing(); if (m.length) { setError(`Please answer: ${m.map((f) => f.label).join(", ")}`); return; } setError(""); setStep(step + 1); };
  const submit = async () => {
    const m = pageMissing(); if (m.length) { setError(`Please answer: ${m.map((f) => f.label).join(", ")}`); return; }
    if (form.consent && !agreed) { setError("Please tick the box to agree before submitting."); return; }
    setBusy(true); setError("");
    try { setDone(await onSubmit(answers, hp, form.consent ? { consent: true } : undefined)); } catch (e) { setError(e?.response?.data?.message || "That didn't go through."); } finally { setBusy(false); }
  };

  return (
    <form onSubmit={(e) => { e.preventDefault(); last ? submit() : next(); }} aria-label={form.title}>
      <h1>{form.title}</h1>
      {form.description && <p>{form.description}</p>}
      {form.anonymous && <p><em>This form is anonymous: your name isn't recorded.</em></p>}
      <progress max={path.length} value={step + 1} aria-label="Progress" style={{ width: "100%" }} /> <small>Page {step + 1} of {path.length}</small>
      {page.title && <h2>{page.title}</h2>}
      {(page.fields || []).filter(visible).map((f) => (
        <div key={f.id} style={{ margin: "12px 0" }}>
          <label htmlFor={`f-${f.id}`}><strong>{f.label}{f.required && " *"}</strong></label>
          {f.help && <div><small>{f.help}</small></div>}
          {f.type === "TEXT" && <input id={`f-${f.id}`} maxLength={300} value={answers[f.id] || ""} onChange={(e) => set(f.id, e.target.value)} />}
          {f.type === "LONGTEXT" && <textarea id={`f-${f.id}`} rows={4} maxLength={5000} value={answers[f.id] || ""} onChange={(e) => set(f.id, e.target.value)} />}
          {f.type === "EMAIL" && <input id={`f-${f.id}`} type="email" value={answers[f.id] || ""} onChange={(e) => set(f.id, e.target.value)} />}
          {f.type === "DATE" && <input id={`f-${f.id}`} type="date" value={answers[f.id] || ""} onChange={(e) => set(f.id, e.target.value)} />}
          {(f.type === "NUMBER" || f.type === "RATING") && <input id={`f-${f.id}`} type="number" step="any" min={f.validate?.min} max={f.validate?.max} value={answers[f.id] || ""} onChange={(e) => set(f.id, e.target.value)} />}
          {f.type === "YESNO" && <select id={`f-${f.id}`} value={answers[f.id] || ""} onChange={(e) => set(f.id, e.target.value)}><option value="">Choose…</option><option value="YES">Yes</option><option value="NO">No</option></select>}
          {f.type === "SELECT" && <select id={`f-${f.id}`} value={answers[f.id] || ""} onChange={(e) => set(f.id, e.target.value)}><option value="">Choose…</option>{f.options.map((o) => <option key={o} value={o}>{o}</option>)}</select>}
          {f.type === "MULTI" && <div>{f.options.map((o) => <label key={o} style={{ display: "block" }}><input type="checkbox" checked={(answers[f.id] || []).includes(o)} onChange={(e) => set(f.id, e.target.checked ? [...(answers[f.id] || []), o] : (answers[f.id] || []).filter((x) => x !== o))} /> {o}</label>)}</div>}
          {f.type === "FILE" && (onUpload
            ? <div><input id={`f-${f.id}`} type="file" accept=".pdf,.png,.jpg,.jpeg,.gif,.txt,.csv,.docx,.xlsx" onChange={async (e) => { const file = e.target.files?.[0]; if (!file) return; setError(""); try { const r = await onUpload(file); set(f.id, r.uploadId); setUpNames((n) => ({ ...n, [f.id]: r.name })); } catch (err) { setError(err?.response?.data?.message || "That file couldn't be uploaded."); } }} />{upNames[f.id] && <small role="status"> Uploaded: {upNames[f.id]}</small>}<div><small>PDF, image, text, CSV, Word or Excel, up to 5 MB. Files are scanned before anyone can open them.</small></div></div>
            : <input id={`f-${f.id}`} placeholder="File id from the file library" value={answers[f.id] || ""} onChange={(e) => set(f.id, e.target.value)} />)}
          {f.type === "SIGNATURE" && <div><input id={`f-${f.id}`} placeholder="Type your full name" value={answers[f.id]?.name || ""} onChange={(e) => set(f.id, { ...(answers[f.id] || {}), name: e.target.value })} /><label style={{ display: "block" }}><input type="checkbox" checked={!!answers[f.id]?.consent} onChange={(e) => set(f.id, { ...(answers[f.id] || {}), consent: e.target.checked })} /> I agree that typing my name is my signature.</label></div>}
          {f.type === "CALC" && <p><em>Worked out when you submit.</em></p>}
        </div>
      ))}
      {form.consent && last && <label style={{ display: "block", margin: "12px 0" }}><input type="checkbox" checked={agreed} onChange={(e) => setAgreed(e.target.checked)} /> {form.consent}</label>}
      {honeypot && <input aria-hidden="true" tabIndex={-1} autoComplete="off" name="website" value={hp} onChange={(e) => setHp(e.target.value)} style={{ position: "absolute", left: "-9999px" }} />}
      {error && <p role="alert">{error}</p>}
      <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
        {step > 0 && <button className="btn btn-secondary" type="button" onClick={() => setStep(step - 1)}>Back</button>}
        <button className="btn" type="submit" disabled={busy}>{last ? "Submit" : "Next"}</button>
        {onSaveDraft && <button className="btn btn-secondary" type="button" onClick={async () => { try { const r = await onSaveDraft(answers); setCode(r.resumeCode); } catch { setError("Couldn't save."); } }}>Save and finish later</button>}
      </div>
      {code && <p role="status">Your resume code (shown once, works for 14 days): <code>{code}</code></p>}
      {onResume && <div style={{ marginTop: 12 }}><input aria-label="Resume code" placeholder="Resume code" value={resume} onChange={(e) => setResume(e.target.value)} /> <button className="btn btn-secondary" type="button" onClick={async () => { try { const r = await onResume(resume); setAnswers(r.answers || {}); setStep(0); setError(""); } catch { setError("That code didn't work, or it expired."); } }}>Resume</button></div>}
    </form>
  );
}
