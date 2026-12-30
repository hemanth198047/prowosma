import { useState } from "react";
import { Link } from "react-router-dom";
import PageHeader from "../components/PageHeader";
import { Bars, Form, Gate, Kv, Table, Tabs, asCsvDownload, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";

const TYPES = [["TEXT", "Short text"], ["LONGTEXT", "Long text"], ["NUMBER", "Number"], ["EMAIL", "Email"], ["DATE", "Date"], ["SELECT", "Pick one"], ["MULTI", "Pick several"], ["RATING", "Rating"], ["YESNO", "Yes or no"], ["SIGNATURE", "Typed signature"], ["FILE", "File (members only)"], ["CALC", "Calculated"]];
const OPS = ["EQ", "NE", "GT", "LT", "GTE", "LTE", "CONTAINS", "EMPTY", "NOT_EMPTY"].map((o) => [o, o]);
const slug = (s) => s.toLowerCase().replace(/[^a-z0-9]+/g, "_").replace(/^_+|_+$/g, "").replace(/^(\d)/, "q$1").slice(0, 30) || "q";

/** Build forms and surveys, publish them, read the responses, and turn responses into tasks, leads or tickets. */
export default function FormsPage() {
  const [tab, setTab] = useState("forms");
  const [editing, setEditing] = useState(null);
  const [viewing, setViewing] = useState(null);
  const [state, reload] = usePage(async () => { const me = await api.frmMe(); const [forms, templates] = await Promise.all([api.frmList(), me.manager ? api.frmTemplates() : []]); return { me, forms, templates }; });
  const [run, busy] = useRun(reload);
  return (
    <Gate state={state} name="Forms" flag="forms" onRetry={reload}>{({ me, forms, templates }) => (
      <div className="acc-page">
        <PageHeader title="Forms and surveys" description="Questions, logic, quizzes and approvals. Public forms are reached only by their link. Files sent through them are virus-scanned before anyone can open them, and a receipt is e-mailed only when a form asks for one." />
        {!me.manager ? (
          <Table title="Forms for you" rows={forms} cols={[["title", "Form"], ["description", "About"]]} actions={(f) => <Link className="btn" to={`/forms/fill/${f.id}`}>Fill in</Link>} />
        ) : <>
          <Tabs tabs={[["forms", "Forms"], ["new", "New form"]]} value={tab} onChange={setTab} />
          {tab === "new" && <>
            <Form title="New form" fields={[{ k: "title", label: "Title", req: true }, { k: "visibility", label: "Who can fill it in", type: "select", options: [["PRIVATE", "Members of the workspace"], ["PUBLIC", "Anyone with the link"]] }]} submit="Create" busy={busy} onSubmit={async (b) => { const r = await run(() => api.frmSave(null, b), "Form created."); if (r && r.id) { setEditing(r); setTab("forms"); } return !!r; }} />
            <Table title="Or start from a template" rows={templates} cols={[["title", "Template"], ["description", "About"]]} actions={(t) => <button className="btn btn-secondary" type="button" disabled={busy} onClick={async () => { const r = await run(() => api.frmSave(null, t), "Created from the template."); if (r && r.id) { setEditing(r); setTab("forms"); } }}>Use</button>} />
          </>}
          {tab === "forms" && <>
            <Table rows={forms} cols={[["title", "Form"], ["status", "Status"], ["visibility", "Who"], ["responses", "Responses"], ["publicPath", "Public link", (f) => f.publicPath && f.status === "PUBLISHED" ? `${window.location.origin}${f.publicPath}` : "—"]]}
              actions={(f) => <>
                <button className="btn btn-secondary" type="button" onClick={() => { setEditing(f); setViewing(null); }}>Edit</button>
                <button className="btn btn-secondary" type="button" onClick={() => { setViewing(f); setEditing(null); }}>Responses</button>
                {f.status !== "PUBLISHED" && <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.frmAction(f.id, "publish"), "Published.")}>Publish</button>}
                {f.status === "PUBLISHED" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.frmAction(f.id, "close"), "Closed.")}>Close</button>}
                <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.frmAction(f.id, "copy"), "Copy made as a draft.")}>Copy</button>
                {f.visibility === "PRIVATE" && f.status === "PUBLISHED" && <Link className="btn btn-secondary" to={`/forms/fill/${f.id}`}>Open</Link>}
              </>} />
            {editing && <Builder key={editing.id} form={editing} run={run} busy={busy} onClose={() => setEditing(null)} />}
            {viewing && <Responses form={viewing} run={run} onClose={() => setViewing(null)} />}
          </>}
        </>}
      </div>
    )}</Gate>
  );
}

function Builder({ form, run, busy, onClose }) {
  const [d, setD] = useState(() => { const f = JSON.parse(JSON.stringify(form)); return { ...f, consentOn: !!f.consent?.required, consentText: f.consent?.text || "", receiptOn: !!f.receipt?.enabled, receiptField: f.receipt?.emailField || "", receiptSubject: f.receipt?.subject || "", autoOn: !!f.autoConvert?.enabled, autoRules: (f.autoConvert?.rules || []).map((r) => ({ ...r })) }; });
  const [dragFrom, setDragFrom] = useState(null);
  const draft = d.status === "DRAFT";
  const [pi, setPi] = useState(0);
  const page = d.pages[pi] || d.pages[0];
  const allFields = d.pages.flatMap((p) => p.fields || []);
  const setPage = (fn) => setD((o) => ({ ...o, pages: o.pages.map((p, i) => (i === pi ? fn(p) : p)) }));
  const save = () => run(() => api.frmSave(d.id, { title: d.title, description: d.description, visibility: d.visibility, anonymous: d.anonymous, quiz: d.quiz, showScore: d.showScore, onePerPerson: d.onePerPerson, needsApproval: d.needsApproval, responseLimit: d.responseLimit, closesAt: d.closesAt, confirmation: d.confirmation, consent: d.consentOn ? { required: true, text: d.consentText } : { required: false }, protect: !!d.protect, receipt: d.receiptOn ? { enabled: true, emailField: d.receiptField, subject: d.receiptSubject } : { enabled: false }, autoConvert: { enabled: !!d.autoOn, rules: (d.autoRules || []) }, ...(draft ? { pages: d.pages } : {}), routing: d.routing }), "Saved.");
  const moveField = (from, to) => setPage((p) => { if (from === to || from < 0 || to < 0 || to >= p.fields.length) return p; const fs = [...p.fields]; const [x] = fs.splice(from, 1); fs.splice(to, 0, x); return { ...p, fields: fs }; });
  /** Moves a page and rewrites every branch so it still points at the same page; a branch that would now jump backwards is dropped. */
  const movePage = (from, to) => setD((o) => {
    if (from === to || from < 0 || to < 0 || to >= o.pages.length) return o;
    const order = o.pages.map((_, i) => i); const [x] = order.splice(from, 1); order.splice(to, 0, x);   // order[newIndex] = oldIndex
    const newOf = {}; order.forEach((old, ni) => { newOf[old] = ni; });
    const pages = order.map((old, ni) => { const p = o.pages[old]; return { ...p, branches: (p.branches || []).map((b) => ({ ...b, goto: b.goto >= o.pages.length ? o.pages.length : newOf[b.goto] })).filter((b) => b.goto > ni) }; });
    return { ...o, pages };
  });
  const flag = (k, label) => <label><input type="checkbox" checked={!!d[k]} onChange={(e) => setD({ ...d, [k]: e.target.checked })} /> {label}</label>;
  return (
    <div className="crm-panel" style={{ margin: "12px 0" }}>
      <h3>Editing: {d.title} ({d.status}) <button className="btn btn-secondary" type="button" onClick={onClose}>Close</button></h3>
      {!draft && <p>Published forms can't have their questions changed. Use Copy to make a new draft. Settings below can still be saved.</p>}
      <div className="acc-form-grid">
        <label>Title<input value={d.title} onChange={(e) => setD({ ...d, title: e.target.value })} /></label>
        <label>Description<input value={d.description || ""} onChange={(e) => setD({ ...d, description: e.target.value })} /></label>
        <label>Thank-you message<input value={d.confirmation || ""} onChange={(e) => setD({ ...d, confirmation: e.target.value })} /></label>
        <label>Most responses (blank = no limit)<input type="number" value={d.responseLimit || ""} onChange={(e) => setD({ ...d, responseLimit: e.target.value })} /></label>
        <label>Closes on<input type="date" value={d.closesAt || ""} onChange={(e) => setD({ ...d, closesAt: e.target.value })} /></label>
        {flag("anonymous", "Anonymous (no name stored)")}{flag("quiz", "Quiz (score answers)")}{flag("showScore", "Show the score afterwards")}{flag("onePerPerson", "One response each (members only, not anonymous)")}{flag("needsApproval", "Responses need approval")}
      </div>
      {draft && <>
        <Tabs tabs={d.pages.map((p, i) => [i, p.title || `Page ${i + 1}`])} value={pi} onChange={setPi} />
        <ol aria-label="Page order" style={{ display: "flex", gap: 6, flexWrap: "wrap", listStyle: "none", padding: 0 }}>
          {d.pages.map((p, i) => <li key={i} draggable onDragStart={() => setDragFrom({ kind: "page", i })} onDragOver={(e) => e.preventDefault()} onDrop={() => { if (dragFrom?.kind === "page") { movePage(dragFrom.i, i); setPi(i); } setDragFrom(null); }} style={{ border: "1px dashed #999", padding: "2px 8px", cursor: "grab" }}>
            ⠿ {p.title || `Page ${i + 1}`} <button className="btn btn-secondary" type="button" aria-label={`Move page ${i + 1} earlier`} disabled={i === 0} onClick={() => movePage(i, i - 1)}>↑</button><button className="btn btn-secondary" type="button" aria-label={`Move page ${i + 1} later`} disabled={i === d.pages.length - 1} onClick={() => movePage(i, i + 1)}>↓</button></li>)}
        </ol>
        <button className="btn btn-secondary" type="button" onClick={() => { setD({ ...d, pages: [...d.pages, { title: `Page ${d.pages.length + 1}`, fields: [], branches: [] }] }); setPi(d.pages.length); }}>Add page</button>
        <ol aria-label="Questions" style={{ listStyle: "none", padding: 0 }}>
          {(page.fields || []).length === 0 && <li>No questions on this page.</li>}
          {(page.fields || []).map((f, i) => (
            <li key={f.id} draggable onDragStart={() => setDragFrom({ kind: "field", i })} onDragOver={(e) => e.preventDefault()} onDrop={() => { if (dragFrom?.kind === "field") moveField(dragFrom.i, i); setDragFrom(null); }} style={{ border: "1px solid #ccc", padding: 6, margin: "4px 0", cursor: "grab", display: "flex", gap: 8, alignItems: "center" }}>
              <span aria-hidden="true">⠿</span>
              <span style={{ flex: 1 }}><strong>{f.label}</strong> <small>({f.type}{f.required ? ", required" : ""}{f.mapTo ? `, used as ${f.mapTo}` : ""}{f.visibleIf ? `, shown only if ${f.visibleIf.field} ${f.visibleIf.op} ${f.visibleIf.value}` : ""}{f.score ? `, quiz answer ${f.score.correct.join(", ")}` : ""})</small></span>
              <button className="btn btn-secondary" type="button" aria-label={`Move ${f.label} up`} disabled={i === 0} onClick={() => moveField(i, i - 1)}>↑</button>
              <button className="btn btn-secondary" type="button" aria-label={`Move ${f.label} down`} disabled={i === page.fields.length - 1} onClick={() => moveField(i, i + 1)}>↓</button>
              <button className="btn btn-secondary" type="button" onClick={() => setPage((p) => ({ ...p, fields: p.fields.filter((x) => x.id !== f.id) }))}>Remove</button>
            </li>))}
        </ol>
        <Form title="Add question" fields={[{ k: "label", label: "Question", req: true }, { k: "type", label: "Type", type: "select", req: true, options: TYPES }, { k: "required", label: "Required", type: "checkbox" }, { k: "options", label: "Options (comma separated)" }, { k: "min", label: "Minimum", type: "number" }, { k: "max", label: "Maximum", type: "number" }, { k: "formula", label: "Formula for calculated, like {qty}*{price}" }, { k: "pattern", label: "Short text only: the answer must match this pattern, like [A-Z]{2}-[0-9]{4}" }, { k: "patternHint", label: "What to tell people when it does not match" }, { k: "showField", label: "Show only if this earlier question…", type: "select", options: allFields.map((f) => [f.id, f.label]) }, { k: "showOp", label: "…is", type: "select", options: OPS }, { k: "showValue", label: "…this value" }, { k: "correct", label: "Quiz: correct answer(s), comma separated" }, { k: "points", label: "Quiz points", type: "number" }, { k: "mapTo", label: "Use for converting to a task, lead or ticket as", type: "select", options: [["NAME", "Name"], ["EMAIL", "Email"], ["PHONE", "Phone"], ["COMPANY", "Company"], ["SUBJECT", "Subject"], ["TITLE", "Title"], ["DESCRIPTION", "Description"]] }]}
          submit="Add question" resetOnOk busy={busy} onSubmit={(b) => {
            let id = slug(b.label); const used = new Set(allFields.map((f) => f.id)); let n = 2; while (used.has(id)) id = `${slug(b.label).slice(0, 26)}_${n++}`;
            const f = { id, type: b.type, label: b.label, required: !!b.required };
            if (b.options) f.options = b.options.split(",").map((s) => s.trim()).filter(Boolean);
            if (b.min) f.min = b.min; if (b.max) f.max = b.max; if (b.formula) f.formula = b.formula; if (b.pattern && b.type === "TEXT") { f.pattern = b.pattern; if (b.patternHint) f.patternHint = b.patternHint; } if (b.mapTo) f.mapTo = b.mapTo;
            if (b.showField) f.visibleIf = { field: b.showField, op: b.showOp || "EQ", value: b.showValue || "" };
            if (b.correct) f.score = { correct: b.correct.split(",").map((s) => s.trim()).filter(Boolean), points: b.points || 1 };
            setPage((p) => ({ ...p, fields: [...(p.fields || []), f] })); return true;
          }} />
        {pi < d.pages.length - 1 && <>
          <Table title={`Branches from page ${pi + 1} (the first that matches is used)`} rows={(page.branches || []).map((b, i) => ({ ...b, id: String(i) }))} cols={[["field", "If"], ["op", "is"], ["value", "value"], ["goto", "go to page (number)"]]} actions={(b) => <button className="btn btn-secondary" type="button" onClick={() => setPage((p) => ({ ...p, branches: p.branches.filter((_, i) => String(i) !== b.id) }))}>Remove</button>} empty="No branches: go to the next page." />
          <Form title="Add branch" fields={[{ k: "field", label: "If", type: "select", req: true, options: d.pages.slice(0, pi + 1).flatMap((p) => p.fields || []).map((f) => [f.id, f.label]) }, { k: "op", label: "is", type: "select", options: OPS }, { k: "value", label: "Value" }, { k: "goto", label: `Go to page number (${pi + 2} to ${d.pages.length + 1}, the last + 1 finishes)`, type: "number", req: true }]} submit="Add branch" busy={busy} onSubmit={(b) => { setPage((p) => ({ ...p, branches: [...(p.branches || []), { field: b.field, op: b.op || "EQ", value: b.value || "", goto: Number(b.goto) - 1 }] })); return true; }} />
        </>}
      </>}
      <h4>Send responses to a person</h4>
      <Table rows={(d.routing || []).map((r, i) => ({ ...r, id: String(i) }))} cols={[["field", "When question"], ["value", "is"], ["assignTo", "Assign to"]]} actions={(r) => <button className="btn btn-secondary" type="button" onClick={() => setD({ ...d, routing: d.routing.filter((_, i) => String(i) !== r.id) })}>Remove</button>} empty="No routing rules." />
      <Form title="Add routing rule" fields={[{ k: "field", label: "Question", type: "select", req: true, options: allFields.map((f) => [f.id, f.label]) }, { k: "value", label: "Equals", req: true }, { k: "assignTo", label: "Assign to (email)", type: "email", req: true }]} submit="Add rule" onSubmit={(b) => { setD({ ...d, routing: [...(d.routing || []), b] }); return true; }} />
      <h4>Consent, protection and receipt</h4>
      <div className="acc-form-grid">
        {flag("consentOn", "Ask people to agree before they submit")}
        {d.consentOn && <label>Statement they agree to<input value={d.consentText} onChange={(e) => setD({ ...d, consentText: e.target.value })} /></label>}
        {d.visibility === "PUBLIC" && flag("protect", "Extra bot protection (a one-time check issued when the form opens)")}
        {flag("receiptOn", "E-mail a receipt to the person")}
        {d.receiptOn && <label>Send it to this e-mail question<select value={d.receiptField} onChange={(e) => setD({ ...d, receiptField: e.target.value })}><option value="">Choose…</option>{allFields.filter((f) => f.type === "EMAIL").map((f) => <option key={f.id} value={f.id}>{f.label}</option>)}</select></label>}
        {d.receiptOn && <label>Receipt subject<input value={d.receiptSubject} onChange={(e) => setD({ ...d, receiptSubject: e.target.value })} /></label>}
      </div>
      <h4>Create records automatically</h4>
      <p className="crm-muted">Off by default. When on, answers are copied into the records below using each question's "use as" setting. Submissions from the public wait in triage until a person approves them; submissions from workspace members create the records straight away.</p>
      {flag("autoOn", "Turn on automatic creation for this form")}
      {d.autoOn && <>
        <Table rows={d.autoRules.map((r, i) => ({ ...r, id: String(i) }))} cols={[["target", "Create"], ["field", "Only when question"], ["op", "is"], ["value", "value"]]} actions={(r) => <button className="btn btn-secondary" type="button" onClick={() => setD({ ...d, autoRules: d.autoRules.filter((_, i) => String(i) !== r.id) })}>Remove</button>} empty="No rules yet." />
        <Form title="Add creation rule" fields={[{ k: "target", label: "Create a", type: "select", req: true, options: [["LEAD", "Lead"], ["TICKET", "Ticket"], ["TASK", "Task"]] }, { k: "field", label: "Only when question (optional)", type: "select", options: allFields.map((f) => [f.id, f.label]) }, { k: "op", label: "is", type: "select", options: OPS }, { k: "value", label: "Value" }]} submit="Create from now on" onSubmit={(b) => { setD({ ...d, autoRules: [...d.autoRules.filter((r) => r.target !== b.target), { target: b.target, ...(b.field ? { field: b.field, op: b.op || "EQ", value: b.value || "" } : {}) }] }); return true; }} />
      </>}
      <button className="btn" type="button" disabled={busy} onClick={save}>Save form</button>
    </div>
  );
}

function Responses({ form, run, onClose }) {
  const [state, reload] = usePage(async () => ({ rows: await api.frmResponses(form.id), stats: await api.frmAnalytics(form.id) }), [form.id]);
  const [run2] = useRun(reload);
  const d = state.data;
  return (
    <div className="crm-panel" style={{ margin: "12px 0" }}>
      <h3>Responses to: {form.title} <button className="btn btn-secondary" type="button" onClick={onClose}>Close</button></h3>
      {d && <>
        <Kv data={d.stats} labels={{ responses: "Responses", averageScore: "Average quiz score", pendingApproval: "Waiting for approval" }} />
        <button className="btn btn-secondary" type="button" onClick={async () => asCsvDownload(`${form.title}.csv`, await api.frmExport(form.id))}>Download CSV</button>
        {d.stats.questions.map((q) => q.counts && <Bars key={q.id} title={`${q.label} (${q.answered} answered)`} data={q.counts} />)}
        <Table title="Responses" rows={d.rows} cols={[["createdAt", "When"], ["respondent", "From", (r) => r.respondent || "anonymous or public"], ["status", "Status", (r) => (r.status === "TRIAGE" ? "Waiting in triage" : r.status)], ["score", "Score"], ["assignedTo", "Assigned to"], ["answers", "Answers", (r) => Object.entries(r.answers).map(([k, v]) => `${k}: ${typeof v === "object" && !Array.isArray(v) ? (v.typedName || v.name) : v}`).join(" | ")], ["converted", "Converted", (r) => ((r.converted || []).map((x) => `${x.type}${x.duplicate ? " (already existed)" : ""}`).join(", ") || "—") + (r.autoErrors?.length ? ` · could not: ${r.autoErrors.join("; ")}` : "")]]}
          actions={(r) => <>
            {(r.status === "PENDING" || r.status === "TRIAGE") && <><button className="btn" type="button" onClick={() => run2(() => api.frmDecide(r.id, "approve"), "Approved.")}>Approve</button><button className="btn btn-secondary" type="button" onClick={() => { const note = window.prompt("Reason?"); if (note) run2(() => api.frmDecide(r.id, "reject", { note }), "Rejected."); }}>Reject</button></>}
            {Object.entries(r.answers || {}).filter(([, v]) => v && typeof v === "object" && v.uploadId).map(([k, v]) => <button key={k} className="btn btn-secondary" type="button" disabled={v.scan !== "CLEAN"} title={v.scan === "CLEAN" ? "" : "Not virus-scanned yet, so it can't be opened"} onClick={() => run2(() => api.frmOpenFile(r.id, v.uploadId, v.name))}>Open {v.name}</button>)}
            {["TASK", "LEAD", "TICKET"].map((t) => <button key={t} className="btn btn-secondary" type="button" onClick={() => run2(() => api.frmConvert(r.id, t), `Turned into a ${t.toLowerCase()}.`)}>To {t.toLowerCase()}</button>)}
          </>} />
      </>}
    </div>
  );
}
