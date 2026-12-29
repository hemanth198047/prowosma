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
        <PageHeader title="Forms and surveys" description="Questions, logic, quizzes and approvals. Public forms are reached only by their link and can't take file uploads. Nothing is e-mailed; responses are read here." />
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
  const [d, setD] = useState(() => JSON.parse(JSON.stringify(form)));
  const draft = d.status === "DRAFT";
  const [pi, setPi] = useState(0);
  const page = d.pages[pi] || d.pages[0];
  const allFields = d.pages.flatMap((p) => p.fields || []);
  const setPage = (fn) => setD((o) => ({ ...o, pages: o.pages.map((p, i) => (i === pi ? fn(p) : p)) }));
  const save = () => run(() => api.frmSave(d.id, { title: d.title, description: d.description, visibility: d.visibility, anonymous: d.anonymous, quiz: d.quiz, showScore: d.showScore, onePerPerson: d.onePerPerson, needsApproval: d.needsApproval, responseLimit: d.responseLimit, closesAt: d.closesAt, confirmation: d.confirmation, ...(draft ? { pages: d.pages } : {}), routing: d.routing }), "Saved.");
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
        <button className="btn btn-secondary" type="button" onClick={() => { setD({ ...d, pages: [...d.pages, { title: `Page ${d.pages.length + 1}`, fields: [], branches: [] }] }); setPi(d.pages.length); }}>Add page</button>
        <Table rows={(page.fields || []).map((f) => ({ ...f, id: f.id }))} cols={[["id", "Id"], ["label", "Question"], ["type", "Type"], ["required", "Required"], ["visibleIf", "Shown only if", (f) => (f.visibleIf ? `${f.visibleIf.field} ${f.visibleIf.op} ${f.visibleIf.value}` : "always")], ["score", "Quiz answer", (f) => (f.score ? `${f.score.correct.join(", ")} (${f.score.points})` : "—")]]}
          actions={(f) => <button className="btn btn-secondary" type="button" onClick={() => setPage((p) => ({ ...p, fields: p.fields.filter((x) => x.id !== f.id) }))}>Remove</button>} empty="No questions on this page." />
        <Form title="Add question" fields={[{ k: "label", label: "Question", req: true }, { k: "type", label: "Type", type: "select", req: true, options: d.visibility === "PUBLIC" ? TYPES.filter((t) => t[0] !== "FILE") : TYPES }, { k: "required", label: "Required", type: "checkbox" }, { k: "options", label: "Options (comma separated)" }, { k: "min", label: "Minimum", type: "number" }, { k: "max", label: "Maximum", type: "number" }, { k: "formula", label: "Formula for calculated, like {qty}*{price}" }, { k: "pattern", label: "Short text only: the answer must match this pattern, like [A-Z]{2}-[0-9]{4}" }, { k: "patternHint", label: "What to tell people when it does not match" }, { k: "showField", label: "Show only if this earlier question…", type: "select", options: allFields.map((f) => [f.id, f.label]) }, { k: "showOp", label: "…is", type: "select", options: OPS }, { k: "showValue", label: "…this value" }, { k: "correct", label: "Quiz: correct answer(s), comma separated" }, { k: "points", label: "Quiz points", type: "number" }, { k: "mapTo", label: "Use for converting to a task, lead or ticket as", type: "select", options: [["NAME", "Name"], ["EMAIL", "Email"], ["PHONE", "Phone"], ["COMPANY", "Company"], ["SUBJECT", "Subject"], ["TITLE", "Title"], ["DESCRIPTION", "Description"]] }]}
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
        <Table title="Responses" rows={d.rows} cols={[["createdAt", "When"], ["respondent", "From", (r) => r.respondent || "anonymous or public"], ["status", "Status"], ["score", "Score"], ["assignedTo", "Assigned to"], ["answers", "Answers", (r) => Object.entries(r.answers).map(([k, v]) => `${k}: ${typeof v === "object" && !Array.isArray(v) ? v.typedName : v}`).join(" | ")], ["converted", "Converted", (r) => (r.converted || []).map((x) => x.type).join(", ") || "—"]]}
          actions={(r) => <>
            {r.status === "PENDING" && <><button className="btn" type="button" onClick={() => run2(() => api.frmDecide(r.id, "approve"), "Approved.")}>Approve</button><button className="btn btn-secondary" type="button" onClick={() => { const note = window.prompt("Reason?"); if (note) run2(() => api.frmDecide(r.id, "reject", { note }), "Rejected."); }}>Reject</button></>}
            {["TASK", "LEAD", "TICKET"].map((t) => <button key={t} className="btn btn-secondary" type="button" onClick={() => run2(() => api.frmConvert(r.id, t), `Turned into a ${t.toLowerCase()}.`)}>To {t.toLowerCase()}</button>)}
          </>} />
      </>}
    </div>
  );
}
