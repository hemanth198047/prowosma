import { useCallback, useEffect, useState } from "react";
import { unwrapList } from "../../api/client";
import { getTeamMembers } from "../../api/team";
import { tpApplyMapping, tpAttributionHistory, tpPreviewMapping, tpUnassigned, tpUnassignedReport, tpUndoMapping } from "../../api/ops";

const hm = (m) => `${Math.floor(m / 60)}h ${String(m % 60).padStart(2, "0")}m`;
const EVIDENCE = [["TIMESHEET_RECORD", "A paper or other timesheet record"], ["CALENDAR", "Calendar or meeting record"], ["TASK_ASSIGNMENT", "The task was assigned to them"], ["PERSON_CONFIRMED", "The person confirmed it"], ["MANAGER_RECORD", "A manager's record"], ["OTHER", "Other (describe)"]];

/** Time logged before people were recorded on entries. Kept as it is; mapped to a person only by an administrator, from stated evidence, after a preview. Managers only. */
export default function UnassignedTime({ fail, show }) {
  const [data, setData] = useState(null), [report, setReport] = useState(null), [history, setHistory] = useState([]), [people, setPeople] = useState([]);
  const [picked, setPicked] = useState({}), [form, setForm] = useState({ email: "", evidenceType: "TIMESHEET_RECORD", evidence: "", reason: "" });
  const [preview, setPreview] = useState(null), [result, setResult] = useState(null);
  const load = useCallback(() => Promise.all([tpUnassigned(), tpUnassignedReport(), tpAttributionHistory()]).then(([d, r, h]) => { setData(d); setReport(r); setHistory(h); }).catch((e) => fail(e)), []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); getTeamMembers().then(unwrapList).then(setPeople).catch(() => {}); }, [load]);
  if (!data) return <p role="status">Loading…</p>;
  const ids = Object.keys(picked).filter((k) => picked[k]);
  const body = (extra = {}) => ({ ...extra, mappings: ids.map((k) => { const [taskId, logId] = k.split("|"); return { taskId, logId, email: form.email, evidenceType: form.evidenceType, evidence: form.evidence }; }) });
  const edit = (k, v) => { setForm({ ...form, [k]: v }); setPreview(null); };
  return (
    <div>
      <section aria-label="Unassigned historical time">
        <h3>Unassigned historical time</h3>
        <p>{data.count} entries ({hm(data.minutes)}, {hm(data.billableMinutes)} billable) were logged with no person. They are kept exactly as they are and are left out of timesheets, utilization, overtime, invoices and anyone's cost or billing. Nothing is guessed or deleted.</p>
        {data.invoicedEntries > 0 && <p>{data.invoicedEntries} of them are already on invoices and cannot be mapped.</p>}
        {data.count === 0 ? <p>There is no unassigned time.</p> : <>
          <table className="crm-table"><thead><tr><th>Pick</th><th>Date</th><th>Task</th><th className="acc-num">Time</th><th>Billable</th><th>Note</th></tr></thead>
            <tbody>{data.entries.map((e) => <tr key={e.logId}>
              <td><input type="checkbox" aria-label={`Pick ${e.taskTitle} ${e.loggedAt?.slice(0, 10)}`} disabled={e.invoiced} checked={!!picked[`${e.taskId}|${e.logId}`]} onChange={(ev) => { setPicked({ ...picked, [`${e.taskId}|${e.logId}`]: ev.target.checked }); setPreview(null); }} /></td>
              <td>{e.loggedAt?.slice(0, 10)}</td><td>{e.taskTitle}</td><td className="acc-num">{hm(e.minutes)}</td><td>{e.billable ? "Yes" : "No"}</td><td>{e.description || ""}{e.invoiced ? " (invoiced)" : ""}</td></tr>)}</tbody></table>
          {data.truncated && <p className="muted">Showing the newest 500. Map these and the rest will follow.</p>}
          <form aria-label="Map to a person" onSubmit={(e) => { e.preventDefault(); tpPreviewMapping(body()).then((p) => { setPreview(p); setResult(null); }).catch((x) => fail(x)); }}>
            <p>{ids.length} picked.</p>
            <label>Person<select required value={form.email} onChange={(e) => edit("email", e.target.value)}><option value="">Choose…</option>{people.map((p) => <option key={p.email} value={p.email}>{p.name || p.email}</option>)}</select></label>{" "}
            <label>Evidence<select value={form.evidenceType} onChange={(e) => edit("evidenceType", e.target.value)}>{EVIDENCE.map(([k, l]) => <option key={k} value={k}>{l}</option>)}</select></label>{" "}
            <label>What shows they did the work<input required minLength={5} maxLength={300} value={form.evidence} onChange={(e) => edit("evidence", e.target.value)} /></label>{" "}
            <button className="btn" type="submit" disabled={!ids.length}>Preview</button>
          </form>
        </>}
        {preview && <div role="region" aria-label="Preview">
          <p>{preview.okCount} can be mapped ({hm(preview.minutes)}); {preview.problemCount} have a problem and will be left alone.</p>
          {preview.problemCount > 0 && <ul>{preview.rows.filter((r) => !r.ok).map((r) => <li key={r.logId}>{r.taskTitle || r.taskId}: {r.message}</li>)}</ul>}
          {preview.okCount > 0 && <form onSubmit={(e) => { e.preventDefault(); tpApplyMapping(body({ reason: form.reason })).then((r) => { setResult(r); setPreview(null); setPicked({}); show(`${r.applied} entries mapped.`, "success"); load(); }).catch((x) => fail(x)); }}>
            <label>Why are these being mapped<input required minLength={5} maxLength={300} value={form.reason} onChange={(e) => setForm({ ...form, reason: e.target.value })} /></label>{" "}
            <button className="btn" type="submit">Map {preview.okCount} entries</button></form>}
        </div>}
        {result && <p role="status">{result.applied} mapped, {result.skipped} left alone. Batch {result.batch.slice(0, 8)}.</p>}
      </section>
      {report && data.count > 0 && <section aria-label="Exception report">
        <h3>Exception report</h3>
        <table className="crm-table"><thead><tr><th>Project</th><th className="acc-num">Entries</th><th className="acc-num">Time</th><th className="acc-num">Billable</th></tr></thead>
          <tbody>{report.byProject.map((p) => <tr key={p.projectId}><td>{p.projectId}</td><td className="acc-num">{p.entries}</td><td className="acc-num">{hm(p.minutes)}</td><td className="acc-num">{hm(p.billableMinutes)}</td></tr>)}</tbody></table>
        <p className="muted">{report.note}</p>
      </section>}
      <section aria-label="Mapping history">
        <h3>Mapping history</h3>
        {history.length === 0 ? <p>Nothing has been mapped.</p> : <table className="crm-table"><thead><tr><th>When</th><th>Person</th><th>Evidence</th><th>By</th><th /></tr></thead>
          <tbody>{history.map((h) => <tr key={h.id}><td>{String(h.at).slice(0, 10)}</td><td>{h.email}</td><td>{h.evidence}</td><td>{h.by}</td>
            <td>{h.undone ? "Undone" : <button className="btn" type="button" onClick={() => { const reason = window.prompt("Why is this batch being undone?"); if (reason) tpUndoMapping(h.batch, { reason }).then(() => { show("Batch undone.", "success"); load(); }).catch((x) => fail(x)); }}>Undo batch</button>}</td></tr>)}</tbody></table>}
      </section>
    </div>
  );
}
