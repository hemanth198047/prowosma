import { useCallback, useEffect, useState } from "react";
import { approvePayChange, getPayChanges, importPayChanges, rejectPayChange, withdrawPayChange } from "../../api/hr";

const say = (x, fallback) => x?.response?.data?.message || fallback;

/** Pay changes waiting for a second payroll administrator, and a bulk file of basic-pay revisions. Pay history itself is never edited. */
export default function PayChangesSection({ approvalOn, onApplied }) {
  const [rows, setRows] = useState([]);
  const [error, setError] = useState("");
  const [ok, setOk] = useState("");
  const [csv, setCsv] = useState("");
  const [busy, setBusy] = useState(false);
  const load = useCallback(() => getPayChanges("PENDING").then((r) => setRows(Array.isArray(r) ? r : [])).catch(() => setRows([])), []);
  useEffect(() => { load(); }, [load]);

  async function run(fn, done) {
    setError(""); setOk(""); setBusy(true);
    try { await fn(); setOk(done); await load(); onApplied?.(); }
    catch (x) { setError(say(x, "That didn't work.")); } finally { setBusy(false); }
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
      {rows.length === 0 ? <p className="muted">Nothing is waiting.</p> :
        <table className="crm-table"><thead><tr><th>Person</th><th>From</th><th className="acc-num">New basic</th><th>Proposed by</th><th /></tr></thead>
          <tbody>{rows.map((r) => <tr key={r.id}><td>{r.employeeName}</td><td>{r.effectiveMonth}</td><td className="acc-num">{r.monthlyBasic}</td><td>{r.proposedBy}</td>
            <td><button className="btn" type="button" disabled={busy} onClick={() => run(() => approvePayChange(r.id), "Change approved and applied.")}>Approve</button>{" "}
              <button className="btn" type="button" disabled={busy} onClick={() => reject(r)}>Reject</button>{" "}
              <button className="btn" type="button" disabled={busy} onClick={() => run(() => withdrawPayChange(r.id), "Change withdrawn.")}>Withdraw</button></td></tr>)}</tbody></table>}
      <details>
        <summary>Revise basic pay for many people at once</summary>
        <form aria-label="Import pay changes" onSubmit={submit}>
          <p className="muted">One row per line: employeeNumber,effectiveMonth,monthlyBasic,note (note optional). Each person keeps the same components with the new basic. Up to 500 rows. If any row is wrong, nothing is saved.</p>
          <label>Pay rows<textarea required rows={5} value={csv} onChange={(e) => setCsv(e.target.value)} /></label>
          <button className="btn" type="submit" disabled={busy}>{approvalOn ? "Send for approval" : "Import"}</button>
        </form>
      </details>
    </div>
  );
}
