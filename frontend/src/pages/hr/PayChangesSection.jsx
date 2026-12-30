import { useCallback, useEffect, useState } from "react";
import { approvePayChange, approvePayChangeBatch, rejectPayChangeBatch, getPayChanges, importPayChanges, rejectPayChange, withdrawPayChange } from "../../api/hr";

const say = (x, fallback) => x?.response?.data?.message || fallback;

/** Pay changes waiting for a second payroll administrator, and a bulk file of basic-pay revisions. Pay history itself is never edited. */
export default function PayChangesSection({ approvalOn, onApplied, refreshKey }) {
  const [rows, setRows] = useState([]);
  const [cut, setCut] = useState({ total: 0, truncated: false });
  const [files, setFiles] = useState([]);
  const [reviewing, setReviewing] = useState("");
  const [error, setError] = useState("");
  const [ok, setOk] = useState("");
  const [csv, setCsv] = useState("");
  const [busy, setBusy] = useState(false);
  const load = useCallback(() => getPayChanges("PENDING", reviewing || undefined).then((r) => {
    const list = Array.isArray(r) ? r : Array.isArray(r?.changes) ? r.changes : [];
    setRows(list); setCut({ total: r?.total ?? list.length, truncated: !!r?.truncated });
    setFiles(Array.isArray(r?.files) ? r.files : []);
  }).catch(() => { setRows([]); setFiles([]); setCut({ total: 0, truncated: false }); }), [reviewing]);
  useEffect(() => { load(); }, [load, refreshKey]);
  const money = (b) => (b == null ? "none" : b);
  const lines = (items) => (items || []).map((i) => `${i.name}${i.amount != null ? ` ${i.amount}` : i.percent ? ` ${i.percent}%` : ""}`).join(", ") || "no components";

  async function run(fn, done) {
    setError(""); setOk(""); setBusy(true);
    try { await fn(); setOk(done); await load(); onApplied?.(); }
    catch (x) { setError(say(x, "That didn't work.")); } finally { setBusy(false); }
  }
  async function batchApprove(id) {
    setError(""); setOk(""); setBusy(true);
    try { const r = await approvePayChangeBatch(id); setOk(`${r.applied} applied, ${r.failed} left waiting.${r.messages?.length ? " " + r.messages.join(" | ") : ""}`); if (!r.failed) setReviewing(""); await load(); onApplied?.(); }
    catch (x) { setError(say(x, "That didn't work.")); } finally { setBusy(false); }
  }
  async function batchReject(id) {
    const reason = window.prompt("Why is this whole file being rejected?");
    if (reason === null) return;
    await run(() => rejectPayChangeBatch(id, reason), "File rejected.");
  }
  async function reject(r) {
    const reason = window.prompt(`Why is the change for ${r.employeeName || "this person"} being rejected?`);
    if (reason === null) return;
    await run(() => rejectPayChange(r.id, reason), "Change rejected.");
  }
  async function submit(e) {
    e.preventDefault(); setError(""); setOk(""); setBusy(true);
    try {
      const r = await importPayChanges({ csv });
      setOk(r.proposed != null ? `${r.proposed} change(s) sent for approval.` : `${r.imported} pay version(s) added.`);
      setCsv(""); await load(); onApplied?.();
    } catch (x) { setError(say(x, "The file wasn't imported.")); } finally { setBusy(false); }
  }
  return (
    <div className="crm-panel" aria-label="Pay changes">
      <h4>Pay changes {approvalOn ? "waiting for approval" : ""}</h4>
      {!approvalOn && <p className="muted">Approval is off, so pay versions apply as soon as they are saved. Turn on "pay changes need a second approver" in settings to require it.</p>}
      {error && <p role="alert" className="crm-error">{error}</p>}
      {ok && <p role="status">{ok}</p>}
      {!reviewing && files.map((f) => <p key={f.batchId}>A file of {f.count} change(s) is waiting. <button className="btn" type="button" onClick={() => setReviewing(f.batchId)}>Review this file</button></p>)}
      {reviewing && <p>Reviewing one file of {cut.total} change(s). Check the rows below, then decide the whole file.{" "}
        <button className="btn" type="button" disabled={busy} onClick={() => batchApprove(reviewing)}>Approve whole file</button>{" "}
        <button className="btn" type="button" disabled={busy} onClick={() => batchReject(reviewing)}>Reject whole file</button>{" "}
        <button className="btn" type="button" onClick={() => setReviewing("")}>Back to all changes</button></p>}
      {cut.truncated && <p role="status" className="muted">Showing {rows.length} of {cut.total} waiting changes. Decide these, then reload to see the rest.</p>}
      {rows.length === 0 ? <p className="muted">Nothing is waiting.</p> :
        <table className="crm-table"><thead><tr><th>Person</th><th>From</th><th>Now</th><th>Proposed</th><th>Proposed by</th><th /></tr></thead>
          <tbody>{rows.map((r) => <tr key={r.id}><td>{r.employeeName}</td><td>{r.effectiveMonth}</td>
            <td>{r.current ? `${money(r.current.monthlyBasic)}; ${lines(r.current.items)}${r.current.gradeName ? `; grade ${r.current.gradeName}` : ""}` : "no pay yet"}</td>
            <td>{money(r.monthlyBasic)}; {lines(r.items)}{r.structureName ? ` (from structure ${r.structureName})` : ""}{r.gradeName ? ` Grade ${r.gradeName} (${r.gradeRange}).` : ""}{r.gradeRemoved ? ` Taken out of their grade: ${r.gradeException}.` : r.gradeException ? ` Outside the grade: ${r.gradeException}.` : ""}{r.placementException ? ` Placed against the rule: ${r.placementException}.` : ""}{r.eligibilityException ? ` Component outside its grades: ${r.eligibilityException}.` : ""}{r.retroReason ? ` Back-dated: ${r.retroReason}.` : ""}{r.currentChanged && <span role="note" className="crm-error"> Pay changed since this was proposed. Reject it and propose again.</span>}{r.note ? ` (${r.note})` : ""}</td><td>{r.proposedBy}</td>
            <td><button className="btn" type="button" disabled={busy} onClick={() => run(() => approvePayChange(r.id), "Change approved and applied.")}>Approve</button>{" "}
              <button className="btn" type="button" disabled={busy} onClick={() => reject(r)}>Reject</button>{" "}
              <button className="btn" type="button" disabled={busy} onClick={() => run(() => withdrawPayChange(r.id), "Change withdrawn.")}>Withdraw</button></td></tr>)}</tbody></table>}
      <details>
        <summary>Revise basic pay for many people at once</summary>
        <form aria-label="Import pay changes" onSubmit={submit}>
          <p className="muted">One row per line: employeeNumber,effectiveMonth,monthlyBasic[,note]. People keep their current components (none if they have no pay yet). To state components, start with a header row such as employeeNumber,effectiveMonth,monthlyBasic,note,HRA,Transport: a fixed component takes its monthly amount, any other takes yes, blank leaves it out. Other header columns: grade (a grade name, or NONE to take the person out of their grade; blank keeps the current grade), structure (by name) and gradeException (the reason when the basic is outside the grade or when using NONE). Quote a note that contains a comma. Up to 500 rows. If any row is wrong, nothing is saved.</p>
          <label>Pay rows<textarea required rows={5} value={csv} onChange={(e) => setCsv(e.target.value)} /></label>
          <button className="btn" type="submit" disabled={busy}>{approvalOn ? "Send for approval" : "Import"}</button>
        </form>
      </details>
    </div>
  );
}
