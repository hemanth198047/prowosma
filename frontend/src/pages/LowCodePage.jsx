import { useEffect, useMemo, useState } from "react";
import FormLayoutDesigner from "../components/lowcode/FormLayoutDesigner";
import { effectiveSections } from "../utils/lcLayout";
import PageHeader from "../components/PageHeader";
import { Form, Gate, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import { useToast } from "../components/ToastContext";
import { apiErrorMessage } from "../utils/apiError";
import * as api from "../api/ops";

/** Build and use your own business apps. Apps are data plus a small safe formula language: they cannot run code or reach other data. Custom roles and outgoing e-mail are not built. Forms can be arranged by drag and drop, and formulas can read linked records and totals of related records. */
export default function LowCodePage() {
  const [state, reload] = usePage(async () => ({ me: await api.lcMe(), apps: await api.lcApps(), notes: await api.lcNotifications() }));
  const [run, busy] = useRun(reload);
  const [open, setOpen] = useState(null);
  return (
    <Gate state={state} name="App builder" flag="lowcode" onRetry={reload}>{({ me, apps, notes }) => (
      <div className="acc-page">
        <PageHeader title="App builder" description="Make small business apps of your own: tables, fields, formulas, rules, views, dashboards and approval. Try them in the sandbox, then publish; a second manager must approve each publish. A formula can use the record's own fields, fields of a record it links to, and totals of the records that link back to it." />
        {notes.length > 0 && <Table title="Messages for you from apps (shown here only, never emailed)" rows={notes} cols={[["message", "Message"], ["at", "When"]]} />}
        {me.manager && <>
          <Form title="New app" fields={[{ k: "name", label: "Name", req: true }, { k: "template", label: "Start from", type: "select", options: [["", "Blank"], ["visitor_log", "Visitor log"], ["request_tracker", "Request tracker with approval"]] }]} submit="Create" busy={busy} onSubmit={(b) => run(() => api.lcCreate({ name: b.name, template: b.template || undefined }), "App created as a draft.")} />
          <Form title="Import an app definition" fields={[{ k: "name", label: "Name", req: true }, { k: "json", label: "Definition JSON", type: "textarea", req: true }]} submit="Import" busy={busy} onSubmit={(b) => { let definition; try { definition = JSON.parse(b.json); } catch { window.alert("That isn't valid JSON."); return false; } return run(() => api.lcImport({ name: b.name, definition }), "Imported as a draft."); }} />
        </>}
        <Table rows={apps} cols={[["name", "App"], ["liveVersion", "Live version", (a) => a.liveVersion ?? "not published"], ["publishRequest", "Waiting", (a) => (a.publishRequest ? `publish requested by ${a.publishRequest.by}` : "")]]} actions={(a) => <button className="btn btn-secondary" type="button" onClick={() => setOpen(a.id)}>Open</button>} />
        {open && <AppView id={open} manager={me.manager} close={() => { setOpen(null); reload(); }} />}
      </div>
    )}</Gate>
  );
}

function AppView({ id, manager, close }) {
  const [env, setEnv] = useState("LIVE");
  const [tab, setTab] = useState("use");
  const [app, reload] = usePage(() => api.lcApp(id), [id]);
  const [run, busy] = useRun(reload);
  const a = app.data;
  if (!a) return <p role="status">Loading…</p>;
  return (
    <div className="crm-panel">
      <h3>{a.name}</h3><button className="btn btn-secondary" type="button" onClick={close}>Close</button>
      <Tabs tabs={manager ? [["use", "Use"], ["build", "Build"], ["publish", "Publish and versions"]] : [["use", "Use"]]} value={tab} onChange={setTab} />
      {tab === "use" && <>
        {manager && <label>Data <select value={env} onChange={(e) => setEnv(e.target.value)}><option value="LIVE">Live (published version)</option><option value="SANDBOX">Sandbox (the draft, test data)</option></select></label>}
        <Use appId={id} env={env} manager={manager} />
      </>}
      {tab === "build" && manager && <Build app={a} reload={reload} />}
      {tab === "publish" && manager && <Publish app={a} reload={reload} run={run} busy={busy} />}
    </div>
  );
}

function Use({ appId, env, manager }) {
  const { show } = useToast();
  const [d, reloadD] = usePage(() => api.lcDefinition(appId, env), [appId, env]);
  const [objKey, setObjKey] = useState("");
  const [view, setView] = useState("");
  const [q, setQ] = useState("");
  const [form, setForm] = useState({});
  const [editing, setEditing] = useState(null);
  const def = d.data?.definition;
  const obj = def?.objects?.find((o) => o.key === objKey) || def?.objects?.[0];
  const [recs, reload] = usePage(async () => (obj ? api.lcRecords(appId, obj.key, { env, view: view || undefined, q: q || undefined }) : []), [appId, env, obj?.key, view, q]);
  const [dash, reloadDash] = usePage(async () => { const out = {}; for (const dd of def?.dashboards || []) out[dd.name] = await api.lcDashboard(appId, dd.name, env); return out; }, [appId, env, def]);
  if (d.error) return <p role="alert">{apiErrorMessage(d.error)}</p>;
  if (!def) return <p role="status">Loading…</p>;
  if (!def.objects?.length) return <p>This app has no tables yet.</p>;
  const save = async (e) => { e.preventDefault(); try { if (editing) await api.lcEditRecord(appId, editing, env, form); else await api.lcAddRecord(appId, obj.key, env, form); setForm({}); setEditing(null); reload(); reloadDash(); show("Saved.", "success"); } catch (x) { show(apiErrorMessage(x), "error"); } };
  const act = async (fn, ok) => { try { await fn(); reload(); show(ok, "success"); } catch (x) { show(apiErrorMessage(x), "error"); } };
  const visible = (f) => { if (!f.showIf) return true; const m = /^\{(\w+)\}\s*==\s*(true|false|'[^']*')$/.exec(f.showIf.trim()); if (!m) return true; const want = m[2].replace(/'/g, ""); return String(form[m[1]] ?? "") === want; };
  const sections = effectiveSections(obj);
  const byKey = Object.fromEntries(obj.fields.map((f) => [f.key, f]));
  const input = (f) => (
    <label key={f.key} style={{ display: "block" }}>{f.label || f.key}{f.required ? " *" : ""}{" "}
      {f.type === "SELECT" ? <select value={form[f.key] ?? ""} onChange={(e) => setForm({ ...form, [f.key]: e.target.value })}><option value="" />{f.options.map((o) => <option key={o}>{o}</option>)}</select>
        : f.type === "BOOL" ? <input type="checkbox" checked={form[f.key] === true || form[f.key] === "true"} onChange={(e) => setForm({ ...form, [f.key]: e.target.checked })} />
        : f.type === "LOOKUP" ? <LookupSelect appId={appId} env={env} field={f} value={form[f.key] ?? ""} onChange={(v) => setForm({ ...form, [f.key]: v })} />
        : <input type={f.type === "DATE" ? "date" : f.type === "NUMBER" ? "number" : "text"} step="any" value={form[f.key] ?? ""} onChange={(e) => setForm({ ...form, [f.key]: e.target.value })} />}
    </label>
  );
  return (
    <div>
      <label>Table <select value={obj.key} onChange={(e) => { setObjKey(e.target.value); setView(""); setForm({}); setEditing(null); }}>{def.objects.map((o) => <option key={o.key} value={o.key}>{o.label}</option>)}</select></label>{" "}
      <label>View <select value={view} onChange={(e) => setView(e.target.value)}><option value="">All</option>{(obj.views || []).map((v) => <option key={v.name}>{v.name}</option>)}</select></label>{" "}
      <label>Search <input value={q} onChange={(e) => setQ(e.target.value)} /></label>
      <form onSubmit={save} className="crm-panel">
        <h4>{editing ? "Change record" : "New record"}</h4>
        {sections.map((sec, si) => {
          const fs = sec.fields.map((k) => byKey[k]).filter((f) => f && f.type !== "FORMULA" && visible(f));
          if (!fs.length) return null;
          return <fieldset key={si} style={{ border: sec.title ? "1px solid #e2e8f0" : "none", margin: "6px 0", padding: sec.title ? 8 : 0 }}>
            {sec.title && <legend>{sec.title}</legend>}
            <div style={{ display: "grid", gridTemplateColumns: `repeat(${sec.columns}, minmax(0, 1fr))`, gap: 8 }}>{fs.map(input)}</div>
          </fieldset>;
        })}
        <button className="btn" type="submit">{editing ? "Save changes" : "Add"}</button>{editing && <button className="btn btn-secondary" type="button" onClick={() => { setEditing(null); setForm({}); }}>Cancel</button>}
      </form>
      <Table rows={recs.data || []} cols={[...obj.fields.slice(0, 7).map((f) => [f.key, f.label || f.key, (r) => String(r.data[f.key] ?? "")]), ...(obj.approval ? [["approvalStatus", "Approval"]] : [])]}
        actions={(r) => <>
          {!["PENDING", "APPROVED"].includes(r.approvalStatus) && <button className="btn btn-secondary" type="button" onClick={() => { setEditing(r.id); setForm(r.data); }}>Edit</button>}
          {obj.approval && ["NONE", "REJECTED"].includes(r.approvalStatus) && <button className="btn btn-secondary" type="button" onClick={() => act(() => api.lcApproval(appId, r.id, env, "submit"), "Sent for approval.")}>Send for approval</button>}
          {obj.approval && manager && r.approvalStatus === "PENDING" && <><button className="btn" type="button" onClick={() => act(() => api.lcApproval(appId, r.id, env, "approve"), "Approved.")}>Approve</button><button className="btn btn-secondary" type="button" onClick={() => { const note = window.prompt("Why?"); if (note) act(() => api.lcApproval(appId, r.id, env, "reject", note), "Rejected."); }}>Reject</button></>}
          {manager && <button className="btn btn-secondary" type="button" onClick={() => window.confirm("Delete this record?") && act(() => api.lcDelRecord(appId, r.id, env), "Deleted.")}>Delete</button>}</>} />
      {(def.dashboards || []).map((dd) => <div key={dd.name}><h4>{dd.name}</h4><Kv data={Object.fromEntries((dash.data?.[dd.name] || []).map((w) => [w.title, w.groups ? Object.entries(w.groups).map(([k, v]) => `${k}: ${v}`).join(", ") : String(w.value ?? "-")]))} /></div>)}
    </div>
  );
}

function Build({ app, reload }) {
  const { show } = useToast();
  const [text, setText] = useState(JSON.stringify(app.draft, null, 2));
  const [expr, setExpr] = useState("");
  const [vals, setVals] = useState("{}");
  const [res, setRes] = useState(null);
  const [pv, setPv] = useState({ object: "", recordId: "", expr: "" });
  const [pres, setPres] = useState(null);
  const parsed = useMemo(() => { try { const d = JSON.parse(text); return d && Array.isArray(d.objects) ? d : null; } catch { return null; } }, [text]);
  return (
    <div>
      <p>The definition is JSON: objects with fields (TEXT, NUMBER, DATE, BOOL, SELECT, LOOKUP, FORMULA), rules, businessRules, notifications, views and dashboards. Fields can use showIf, required, unique and managerOnly; objects can use readRoles/writeRoles ("MANAGER"), ownOnly and approval. A formula can only use fields listed above it. It is checked in full when you save.</p>
      <textarea aria-label="Application definition" rows={22} style={{ width: "100%", fontFamily: "monospace" }} value={text} onChange={(e) => setText(e.target.value)} />
      {parsed ? <FormLayoutDesigner definition={parsed} onChange={(d) => setText(JSON.stringify(d, null, 2))} /> : <p role="status">Fix the JSON above to use the form layout designer.</p>}
      <button className="btn" type="button" onClick={async () => { try { await api.lcSaveDraft(app.id, JSON.parse(text)); show("Draft saved.", "success"); reload(); } catch (x) { show(x instanceof SyntaxError ? "That isn't valid JSON." : apiErrorMessage(x), "error"); } }}>Save draft</button>{" "}
      <button className="btn btn-secondary" type="button" onClick={async () => { const r = await api.lcExport(app.id, "draft"); const blob = new Blob([JSON.stringify(r, null, 2)], { type: "application/json" }); const u = URL.createObjectURL(blob); const l = document.createElement("a"); l.href = u; l.download = `${app.name}.json`; l.click(); URL.revokeObjectURL(u); }}>Export</button>
      <div className="crm-panel"><h4>Try a formula</h4>
        <label>Formula <input value={expr} onChange={(e) => setExpr(e.target.value)} placeholder="if({amount} > 100, 'High', 'Low')" style={{ width: "100%" }} /></label>
        <label>Sample values (JSON) <input value={vals} onChange={(e) => setVals(e.target.value)} style={{ width: "100%" }} /></label>
        <button className="btn btn-secondary" type="button" onClick={async () => { try { setRes(await api.lcTry(expr, JSON.parse(vals || "{}"))); } catch { setRes({ ok: false, error: "The sample values aren't valid JSON." }); } }}>Test</button>
        {res && <p role="status">{res.ok ? `Result: ${res.result}` : `Problem: ${res.error}`}</p>}</div>
      <div className="crm-panel"><h4>Try a formula that reads other objects</h4>
        <p style={{ fontSize: 13 }}>Uses the saved draft and your sandbox records. Links are written {"{customer.creditLimit}"}; totals are sumOf('line','order','amount'), countOf, avgOf, minOf, maxOf. A total needs a number field (or a formula field with {"\"resultType\": \"NUMBER\""}). Save the draft first if you changed the definition.</p>
        <label>Object to try it on <select value={pv.object} onChange={(e) => setPv({ ...pv, object: e.target.value })}><option value="" />{(parsed?.objects || []).map((o) => <option key={o.key} value={o.key}>{o.label || o.key}</option>)}</select></label>{" "}
        <label>Sandbox record id (optional) <input value={pv.recordId} onChange={(e) => setPv({ ...pv, recordId: e.target.value })} /></label>
        <label>Formula to try with other objects <input value={pv.expr} onChange={(e) => setPv({ ...pv, expr: e.target.value })} style={{ width: "100%" }} /></label>
        <button className="btn btn-secondary" type="button" onClick={async () => { try { setPres(await api.lcPreviewFormula(app.id, pv)); } catch (x) { setPres({ ok: false, error: apiErrorMessage(x) }); } }}>Work it out</button>
        {pres && <p role="status">{pres.ok ? `Result: ${pres.result} (${pres.reads} reads)` : `Problem: ${pres.error}`}</p>}</div>
    </div>
  );
}

function Publish({ app, reload, run, busy }) {
  const [v, rv] = usePage(() => api.lcVersions(app.id), [app.id, app.liveVersion]);
  const pr = app.publishRequest;
  return (
    <div>
      <p>Live version: <strong>{app.liveVersion ?? "none yet"}</strong>. The draft is what the sandbox uses. Publishing makes the draft live as a new numbered version, and a different manager has to approve it.</p>
      {!pr && <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.lcPublish(app.id, "publish-request"), "Publish requested.")}>Ask to publish the draft</button>}
      {pr && <p role="status">{pr.by} asked to publish. <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.lcPublish(app.id, "publish-approve"), "Published.")}>Approve and publish</button> <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.lcPublish(app.id, "publish-reject"), "Cancelled.")}>Cancel the request</button></p>}
      <Table title="Versions" rows={v.data || []} cols={[["version", "Version"], ["requestedBy", "Requested by"], ["approvedBy", "Approved by"], ["createdAt", "When"]]} actions={(x) => <>
        <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => window.confirm(`Make version ${x.version} the live one?`) && run(() => api.lcVersionAct(app.id, "rollback", x.version), "Live version changed.")}>Make live</button>
        <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => window.confirm("Replace the draft with this version?") && run(() => api.lcVersionAct(app.id, "restore", x.version), "Draft replaced.")}>Copy to draft</button></>} />
    </div>
  );
}

/** A pick-list of the records a link field can point to. If the person may not list them, they can still type an id. */
function LookupSelect({ appId, env, field, value, onChange }) {
  const [rows, setRows] = useState(null);
  useEffect(() => { let off = false; Promise.resolve(api.lcRecords(appId, field.lookup, { env })).then((r) => { if (!off) setRows(Array.isArray(r) ? r : []); }).catch(() => { if (!off) setRows(false); }); return () => { off = true; }; }, [appId, env, field.lookup]);
  if (rows === false) return <input value={value} placeholder={`id of a ${field.lookup} record`} onChange={(e) => onChange(e.target.value)} />;
  const name = (r) => { const v = Object.values(r.data || {}).find((x) => typeof x === "string" && x && !/^[0-9a-f-]{30,}$/.test(x)); return v ? String(v) : r.id; };
  return <select value={value} onChange={(e) => onChange(e.target.value)} aria-label={field.label || field.key}><option value="" />{(rows || []).map((r) => <option key={r.id} value={r.id}>{name(r)}</option>)}</select>;
}
