import { useCallback, useEffect, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { accountingFile, addAllToGoogle, calendarFile, googleCalendarStatus, commitImport, exportCsv, getCustomFields, getDuplicates, mergeRecords, previewImport, saveCustomFields } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import { saveBlob } from "./download";

const KIND_LABEL = { companies: "Companies", contacts: "Contacts", leads: "Leads", deals: "Deals" };
const TYPE_OF = { companies: "COMPANY", contacts: "CONTACT", leads: "LEAD", deals: "DEAL" };

/** Import, export, duplicate merge and custom field setup. Each part only shows for people whose CRM role allows it. */
export default function DataView() {
  const { can } = useOutletContext();
  const importKinds = ["companies", "contacts", "leads"].filter((k) => can(TYPE_OF[k], "IMPORT"));
  const exportKinds = ["companies", "contacts", "leads", "deals"].filter((k) => can(TYPE_OF[k], "EXPORT"));
  const mergeKinds = ["companies", "contacts", "leads"].filter((k) => can(TYPE_OF[k], "UPDATE") && can(TYPE_OF[k], "DELETE"));
  const admin = can("SETTINGS", "CONFIGURE");
  if (!importKinds.length && !exportKinds.length && !mergeKinds.length && !admin) return <div className="empty-state"><h2>Nothing here for your role</h2><p>Import, export and cleanup are available to managers, marketing and admins.</p></div>;
  return (
    <div aria-label="Data tools">
      {importKinds.length > 0 && <ImportPanel kinds={importKinds} />}
      {exportKinds.length > 0 && <ExportPanel kinds={exportKinds} />}
      {mergeKinds.length > 0 && <DuplicatesPanel kinds={mergeKinds} />}
      <FilesPanel can={can} />
      {admin && <FieldsPanel />}
    </div>
  );
}

function ImportPanel({ kinds }) {
  const { show } = useToast();
  const [kind, setKind] = useState(kinds[0]);
  const [csv, setCsv] = useState("");
  const [name, setName] = useState("");
  const [preview, setPreview] = useState(null);
  const [result, setResult] = useState(null);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  const pick = async (e) => {
    const f = e.target.files?.[0];
    setPreview(null); setResult(null); setError("");
    if (!f) return;
    try { setCsv(await f.text()); setName(f.name); } catch { setError("That file couldn't be read."); }
  };
  const check = async () => {
    setBusy(true); setError(""); setResult(null);
    try { setPreview(await previewImport(kind, csv)); } catch (e) { setPreview(null); setError(apiErrorMessage(e, "Couldn't check the file.")); } finally { setBusy(false); }
  };
  const run = async () => {
    setBusy(true); setError("");
    try { const r = await commitImport(kind, csv); setResult(r); setPreview(null); show(`${r.created} added`, "success"); } catch (e) { setError(apiErrorMessage(e, "The import didn't run.")); } finally { setBusy(false); }
  };

  return (
    <section aria-label="Import">
      <h3>Import from CSV</h3>
      <p className="crm-muted">The first row must be column headings such as name, email, phone, company. Up to 1,000 rows. Rows that look like something you already have are skipped, not duplicated. Check first; nothing is saved until you confirm.</p>
      <label className="crm-field"><span>What are you importing?</span>
        <select value={kind} onChange={(e) => { setKind(e.target.value); setPreview(null); setResult(null); }}>{kinds.map((k) => <option key={k} value={k}>{KIND_LABEL[k]}</option>)}</select></label>
      <label className="crm-field"><span>CSV file</span><input type="file" accept=".csv,text/csv" onChange={pick} /></label>
      <button type="button" className="btn-secondary" disabled={!csv || busy} onClick={check}>{busy && !preview ? "Checking…" : "Check file"}</button>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {preview && (
        <div aria-label="Import preview">
          <p><strong>{preview.ready}</strong> of {preview.rows} rows are ready{preview.refused > 0 && <>; <strong>{preview.refused}</strong> would be refused</>}. ({name})</p>
          <p className="crm-muted">Columns used: {Object.entries(preview.mapped).map(([h, f]) => `${h} → ${f}`).join(", ")}.{preview.ignoredColumns.length > 0 && <> Ignored: {preview.ignoredColumns.join(", ")}.</>}</p>
          {preview.problems.length > 0 && <ul>{preview.problems.map((p) => <li key={p.row}>Row {p.row}: {p.problems.join("; ")}</li>)}</ul>}
          <button type="button" className="btn-primary" disabled={busy || preview.ready === 0} onClick={run}>{busy ? "Importing…" : `Import ${preview.ready} rows`}</button>
        </div>
      )}
      {result && (
        <div role="status" aria-label="Import result">
          <p>Added {result.created}. Skipped {result.skipped} that already exist. Refused {result.failed}.</p>
          {result.notes.length > 0 && <ul>{result.notes.map((n) => <li key={n.row}>Row {n.row} {n.outcome}: {n.why}</li>)}</ul>}
        </div>
      )}
    </section>
  );
}

function ExportPanel({ kinds }) {
  const [busy, setBusy] = useState("");
  const [note, setNote] = useState("");
  const [problem, setProblem] = useState("");
  const go = async (k) => {
    setBusy(k); setNote(""); setProblem("");
    try {
      const { blob, rows, partial } = await exportCsv(k);
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a"); a.href = url; a.download = `crm-${k}.csv`; document.body.appendChild(a); a.click(); a.remove(); URL.revokeObjectURL(url);
      setNote(`${rows} ${k} exported${partial ? ". The file holds the first 5,000 only; narrow it down or export in parts." : "."}`);
    } catch (e) { setProblem(apiErrorMessage(e, "Couldn't export.")); } finally { setBusy(""); }
  };
  return (
    <section aria-label="Export">
      <h3>Export to CSV</h3>
      <p className="crm-muted">You get the records your role can see, up to 5,000. Every export is recorded in the audit trail.</p>
      {kinds.map((k) => <button key={k} type="button" className="btn-secondary" disabled={!!busy} onClick={() => go(k)}>{busy === k ? "Preparing…" : `Export ${KIND_LABEL[k].toLowerCase()}`}</button>)}
      {note && <p role="status">{note}</p>}
      {problem && <p role="alert" className="crm-error">{problem}</p>}
    </section>
  );
}

/** Files for other tools: a calendar file of your follow-ups and an accounting file of accepted quotes. Snapshots, not live connections. */
function FilesPanel({ can }) {
  const [gstatus, setGstatus] = useState(null);
  const [gmsg, setGmsg] = useState("");
  const [gbusy, setGbusy] = useState(false);
  useEffect(() => { if (can("ACTIVITY", "READ")) googleCalendarStatus().then(setGstatus).catch(() => setGstatus(null)); }, [can]);
  const pushGoogle = async () => {
    setGbusy(true); setGmsg(""); setProblem("");
    try {
      const tz = Intl.DateTimeFormat().resolvedOptions().timeZone;
      const r = await addAllToGoogle(tz);
      setGmsg(r.added === 0 && !r.stoppedBecause ? "Nothing to add: every upcoming planned follow-up you own is already on your calendar." : `Added ${r.added} follow-up${r.added === 1 ? "" : "s"} to your Google Calendar.${r.more ? " There are more; run it again." : ""}${r.stoppedBecause ? ` Stopped: ${r.stoppedBecause}` : ""}`);
    } catch (e) { setProblem(apiErrorMessage(e, "Couldn't reach Google Calendar.")); } finally { setGbusy(false); }
  };
  const [msg, setMsg] = useState("");
  const [problem, setProblem] = useState("");
  const go = async (fn, name, ok) => {
    setMsg(""); setProblem("");
    try { const { blob } = await fn(); saveBlob(blob, name); setMsg(ok); } catch (e) { setProblem(apiErrorMessage(e, "Couldn't prepare the file.")); }
  };
  return (
    <section aria-label="Files for other tools">
      <h3>Files for your calendar and accounting tools</h3>
      <p className="crm-muted">These are files you import by hand; they are not live connections and don't update afterwards. Outlook and accounting systems aren't connected.</p>
      {can("ACTIVITY", "READ") && gstatus && (
        <div aria-label="Google Calendar">
          {gstatus.ready
            ? <><button type="button" className="btn-primary" disabled={gbusy} onClick={pushGoogle}>{gbusy ? "Adding…" : "Add my follow-ups to Google Calendar"}</button><p className="crm-muted">Uses the Google account you connected for the AI Meeting Assistant. Adds your upcoming planned follow-ups to your own calendar, once each, without inviting anyone. Later changes in the CRM aren't copied to Google.</p></>
            : <p className="crm-muted">Google Calendar: {gstatus.message}</p>}
          {gmsg && <p role="status">{gmsg}</p>}
        </div>
      )}
      {can("ACTIVITY", "READ") && <button type="button" className="btn-secondary" onClick={() => go(calendarFile, "prowosma-crm.ics", "Calendar file downloaded. Open it in any calendar app to add your planned follow-ups and contract end dates.")}>Download my calendar (.ics)</button>}{" "}
      {can("QUOTE", "EXPORT") && <button type="button" className="btn-secondary" onClick={() => go(accountingFile, "crm-accepted-quotes.csv", "Downloaded. One row per line of each accepted quote; the export is recorded in the audit trail.")}>Download accepted quotes for accounting (CSV)</button>}
      {msg && <p role="status">{msg}</p>}
      {problem && <p role="alert" className="crm-error">{problem}</p>}
    </section>
  );
}

function DuplicatesPanel({ kinds }) {
  const { show } = useToast();
  const [kind, setKind] = useState(kinds[0]);
  const [groups, setGroups] = useState(null);
  const [error, setError] = useState("");
  const [keep, setKeep] = useState({});
  const find = useCallback(async () => {
    setError("");
    try { setGroups(await getDuplicates(kind)); } catch (e) { setGroups(null); setError(apiErrorMessage(e, "Couldn't look for duplicates.")); }
  }, [kind]);
  useEffect(() => { setGroups(null); }, [kind]);

  const merge = async (gi, g) => {
    const survivor = keep[gi] || g[0].id;
    const dup = g.filter((x) => x.id !== survivor);
    setError("");
    try {
      for (const d of dup) await mergeRecords(kind, survivor, d.id);
      show("Merged", "success"); await find();
    } catch (e) { const m = apiErrorMessage(e, "The merge didn't finish."); await find(); setError(`${m} Nothing is lost; you can run the merge again.`); }
  };
  return (
    <section aria-label="Duplicates">
      <h3>Find and merge duplicates</h3>
      <p className="crm-muted">Records that share a name, website, email or phone. Merging keeps one record, moves everything attached to the others onto it, and archives the others (they aren't deleted).</p>
      <select aria-label="Kind of record" value={kind} onChange={(e) => setKind(e.target.value)}>{kinds.map((k) => <option key={k} value={k}>{KIND_LABEL[k]}</option>)}</select>{" "}
      <button type="button" className="btn-secondary" onClick={find}>Look for duplicates</button>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {groups && groups.length === 0 && <p>No likely duplicates found.</p>}
      {groups && groups.map((g, gi) => (
        <fieldset key={g.map((x) => x.id).join("-")} className="crm-dupgroup">
          <legend>Possible duplicates</legend>
          {g.map((x) => (
            <label key={x.id}><input type="radio" name={`keep-${gi}`} checked={(keep[gi] || g[0].id) === x.id} onChange={() => setKeep({ ...keep, [gi]: x.id })} /> Keep <Link to={`/crm/${kind}/${x.id}`}>{x.label}</Link></label>
          ))}
          <button type="button" className="btn-primary" onClick={() => merge(gi, g)}>Merge the others into the one I keep</button>
        </fieldset>
      ))}
    </section>
  );
}

const TYPES = { TEXT: "Text", NUMBER: "Number", DATE: "Date", BOOLEAN: "Yes / no", SELECT: "Pick one" };

function FieldsPanel() {
  const { show } = useToast();
  const [all, setAll] = useState(null);
  const [kind, setKind] = useState("COMPANY");
  const [rows, setRows] = useState([]);
  const [error, setError] = useState("");
  useEffect(() => { Promise.resolve(getCustomFields()).then((a) => setAll(a)).catch(() => setError("Couldn't load custom fields.")); }, []);
  useEffect(() => { if (all) setRows((all[kind] || []).map((d) => ({ ...d, optionsText: (d.options || []).join(", ") }))); }, [all, kind]);
  const update = (i, patch) => setRows(rows.map((r, j) => (j === i ? { ...r, ...patch } : r)));
  const save = async () => {
    setError("");
    try {
      const saved = await saveCustomFields(kind, rows.map((r) => ({ key: r.key.trim(), label: r.label.trim(), type: r.type, required: !!r.required, options: r.type === "SELECT" ? r.optionsText.split(",").map((o) => o.trim()).filter(Boolean) : [] })));
      setAll({ ...all, [kind]: saved }); show("Custom fields saved", "success");
    } catch (e) { setError(apiErrorMessage(e, "Couldn't save the custom fields.")); }
  };
  if (!all) return <section aria-label="Custom fields setup">{error ? <p role="alert" className="crm-error">{error}</p> : <p role="status">Loading…</p>}</section>;
  return (
    <section aria-label="Custom fields setup">
      <h3>Custom fields</h3>
      <p className="crm-muted">Add your own fields to companies, contacts, leads and deals. Removing a field hides it; values already saved on records are kept.</p>
      <select aria-label="Add fields to" value={kind} onChange={(e) => setKind(e.target.value)}>{Object.keys(TYPE_OF).map((k) => <option key={k} value={TYPE_OF[k]}>{KIND_LABEL[k]}</option>)}</select>
      {rows.map((r, i) => (
        <div key={i} className="crm-fieldrow">
          <input aria-label="Field key" placeholder="key_like_this" value={r.key} onChange={(e) => update(i, { key: e.target.value })} />
          <input aria-label="Field label" placeholder="Label" value={r.label} onChange={(e) => update(i, { label: e.target.value })} />
          <select aria-label="Field type" value={r.type} onChange={(e) => update(i, { type: e.target.value })}>{Object.entries(TYPES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select>
          {r.type === "SELECT" && <input aria-label="Options" placeholder="Gold, Silver" value={r.optionsText} onChange={(e) => update(i, { optionsText: e.target.value })} />}
          <label><input type="checkbox" checked={!!r.required} onChange={(e) => update(i, { required: e.target.checked })} /> Required</label>
          <button type="button" className="btn-secondary" onClick={() => setRows(rows.filter((_, j) => j !== i))}>Remove</button>
        </div>
      ))}
      <button type="button" className="btn-secondary" onClick={() => setRows([...rows, { key: "", label: "", type: "TEXT", required: false, optionsText: "" }])}>Add field</button>{" "}
      <button type="button" className="btn-primary" onClick={save}>Save fields</button>
      {error && <p role="alert" className="crm-error">{error}</p>}
    </section>
  );
}
