import { useState } from "react";
import { importPayAdjustments } from "../../api/hr";

/** Paste many one-off earnings or deductions at once. All or nothing: if any row is wrong, nothing is saved and the message names the rows. */
export default function OneOffImport({ onDone }) {
  const [csv, setCsv] = useState("");
  const [error, setError] = useState("");
  const [ok, setOk] = useState("");
  const [busy, setBusy] = useState(false);
  async function submit(e) {
    e.preventDefault(); setError(""); setOk(""); setBusy(true);
    try { const r = await importPayAdjustments({ csv }); setOk(r.pendingApproval ? `${r.imported} one-off(s) added. They count once another payroll administrator approves them.` : `${r.imported} one-off(s) added. Recalculate to include them.`); setCsv(""); onDone?.(); }
    catch (x) { setError(x?.response?.data?.message || "The file wasn't imported."); } finally { setBusy(false); }
  }
  return (
    <details className="crm-panel">
      <summary>Import several one-offs at once</summary>
      <form aria-label="Import one-offs" onSubmit={submit}>
        <p className="muted">One row per line: employeeNumber,month,kind,name,amount,note (kind is EARNING or DEDUCTION; month like 2025-03; note optional). To set a type and tax treatment, start the file with the header employeeNumber,month,kind,name,amount,category,taxable,note (category is INCENTIVE, BONUS, COMMISSION or OTHER; taxable is true or false; no commas in the note then). Up to 500 rows. If any row is wrong, nothing is saved.</p>
        <label>Rows<textarea required rows={6} value={csv} onChange={(e) => setCsv(e.target.value)} /></label>
        {error && <p role="alert" className="crm-error">{error}</p>}
        {ok && <p role="status">{ok}</p>}
        <button className="btn" type="submit" disabled={busy}>Import</button>
      </form>
    </details>
  );
}
