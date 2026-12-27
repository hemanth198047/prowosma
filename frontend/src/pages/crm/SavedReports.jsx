import { useCallback, useEffect, useState } from "react";
import { createSavedReport, deleteSavedReport, getReportTable, getSavedReports, reportCsv, reportPdf, runSavedReport, savedReportCsv, savedReportPdf } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";
import { saveBlob } from "./download";

const SECTIONS = { pipeline: "Pipeline", forecast: "Forecast", winLoss: "Win and loss", leadSources: "Lead sources", tickets: "Tickets", renewals: "Renewals" };

/** Report tables with filters, CSV download and saved reports. Each section only appears for people whose role can read its data. */
export default function SavedReports({ can, email }) {
  const [section, setSection] = useState("pipeline");
  const [filters, setFilters] = useState({ owner: "", from: "", to: "" });
  const [table, setTable] = useState(null);
  const [saved, setSaved] = useState([]);
  const [name, setName] = useState("");
  const [shared, setShared] = useState(false);
  const [schedule, setSchedule] = useState("");
  const [recipients, setRecipients] = useState("");
  const [error, setError] = useState("");
  const [note, setNote] = useState("");
  const clean = () => Object.fromEntries(Object.entries(filters).filter(([, v]) => v));
  const canExport = can("DEAL", "EXPORT") || can("LEAD", "EXPORT") || can("TICKET", "EXPORT") || can("CONTRACT", "EXPORT");

  const loadSaved = useCallback(() => getSavedReports().then(setSaved).catch(() => setSaved([])), []);
  useEffect(() => { loadSaved(); }, [loadSaved]);

  const guard = async (fn, fallback) => { setError(""); setNote(""); try { await fn(); } catch (e) { setError(apiErrorMessage(e, fallback)); } };
  const run = () => guard(async () => setTable(await getReportTable(section, clean())), "Couldn't build that report.");
  const download = () => guard(async () => { const { blob } = await reportCsv(section, clean()); saveBlob(blob, `crm-${section}.csv`); setNote("Downloaded. The export is recorded in the audit trail."); }, "Couldn't export.");
  const downloadPdf = () => guard(async () => { const { blob } = await reportPdf(section, clean()); saveBlob(blob, `crm-${section}.pdf`); setNote("Downloaded. The export is recorded in the audit trail."); }, "Couldn't export.");
  const save = () => guard(async () => { await createSavedReport({ name: name.trim(), section, filters: clean(), shared, schedule: schedule || null, recipients: recipients.split(/[,\s;]+/).filter(Boolean) }); setName(""); setShared(false); setSchedule(""); setRecipients(""); setNote("Saved."); await loadSaved(); }, "Couldn't save the report.");
  const open = (r) => guard(async () => { setSection(r.section); setFilters({ owner: "", from: "", to: "", ...r.filters }); setTable(await runSavedReport(r.id)); }, "Couldn't open that report.");
  const remove = (r) => guard(async () => { await deleteSavedReport(r.id); await loadSaved(); }, "Couldn't delete the report.");
  const downloadSavedPdf = (r) => guard(async () => { const { blob } = await savedReportPdf(r.id); saveBlob(blob, `crm-${r.section}.pdf`); }, "Couldn't export.");
  const downloadSaved = (r) => guard(async () => { const { blob } = await savedReportCsv(r.id); saveBlob(blob, `crm-${r.section}.csv`); }, "Couldn't export.");

  return (
    <section className="crm-panel" aria-label="Report tables">
      <h2>Report tables, export and saved reports</h2>
      <p className="crm-muted">Pick a report, narrow it by owner or dates, then view, download or save it. Dates use the day a record was created or closed, as each table's notes say.</p>
      <div className="crm-actions">
        <label className="crm-field"><span>Report</span><select value={section} onChange={(e) => { setSection(e.target.value); setTable(null); }}>{Object.entries(SECTIONS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></label>
        <label className="crm-field"><span>Owner e-mail</span><input value={filters.owner} onChange={(e) => setFilters({ ...filters, owner: e.target.value })} placeholder="anyone" /></label>
        <label className="crm-field"><span>From</span><input type="date" value={filters.from} onChange={(e) => setFilters({ ...filters, from: e.target.value })} /></label>
        <label className="crm-field"><span>To</span><input type="date" value={filters.to} onChange={(e) => setFilters({ ...filters, to: e.target.value })} /></label>
      </div>
      <div className="crm-actions">
        <button type="button" className="btn-primary" onClick={run}>Show table</button>
        {canExport && <button type="button" className="btn-secondary" onClick={download}>Download CSV</button>}
        {canExport && <button type="button" className="btn-secondary" onClick={downloadPdf}>Download PDF</button>}
      </div>
      {error && <p role="alert" className="crm-error">{error}</p>}
      {note && <p role="status">{note}</p>}
      {table && (
        <div aria-label="Report result">
          {table.rows.length === 0 ? <p className="crm-muted">Nothing matches.</p> : (
            <table className="crm-table"><thead><tr>{table.columns.map((c) => <th key={c} scope="col">{c}</th>)}</tr></thead>
              <tbody>{table.rows.map((r, i) => <tr key={i}>{r.map((v, j) => <td key={j}>{v}</td>)}</tr>)}</tbody></table>
          )}
          {table.partial && <p role="status" className="crm-muted">This covers only the most recent 2,000 records.</p>}
          {table.notes.map((n) => <p key={n} className="crm-muted">{n}</p>)}
          <div className="crm-actions">
            <label className="crm-field"><span>Name this report</span><input value={name} onChange={(e) => setName(e.target.value)} /></label>
            <label><input type="checkbox" checked={shared} onChange={(e) => setShared(e.target.checked)} /> Share with everyone who can see this data</label>
            <label>E-mail me this report<select value={schedule} onChange={(e) => setSchedule(e.target.value)}><option value="">Not scheduled</option><option value="DAILY">Every day</option><option value="WEEKLY">Every week</option><option value="MONTHLY">Every month</option></select></label>
            {schedule && <label className="crm-field"><span>Also send to (workspace members, separated by commas)</span><input value={recipients} onChange={(e) => setRecipients(e.target.value)} placeholder="nobody else" /></label>}
            {schedule && <p className="crm-muted">Each person gets the report built with their own access. Someone who can't read this data, or who has left the workspace, gets nothing.</p>}
            <button type="button" className="btn-secondary" disabled={!name.trim()} onClick={save}>Save report</button>
          </div>
        </div>
      )}
      <h3>Saved reports</h3>
      {saved.length === 0 ? <p className="crm-muted">None yet.</p> : (
        <ul aria-label="Saved reports">{saved.map((r) => (
          <li key={r.id}>{r.name} <span className="crm-muted">· {SECTIONS[r.section] || r.section}{r.shared ? " · shared" : ""}{r.schedule ? ` · e-mailed ${r.schedule.toLowerCase()}${r.recipients?.length ? ` to you and ${r.recipients.length} other${r.recipients.length > 1 ? "s" : ""}` : ""}` : ""}</span>{" "}
            <button type="button" className="btn-secondary" onClick={() => open(r)}>Open</button>{" "}
            {canExport && <button type="button" className="btn-secondary" onClick={() => downloadSaved(r)}>CSV</button>}{" "}
            {canExport && <button type="button" className="btn-secondary" onClick={() => downloadSavedPdf(r)}>PDF</button>}{" "}
            {r.ownerEmail === email && <button type="button" className="btn-secondary" onClick={() => remove(r)}>Delete</button>}</li>))}</ul>
      )}
    </section>
  );
}
