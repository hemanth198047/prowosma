import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { cancelScheduledReversal, listScheduledReversals, runScheduledReversals } from "../../api/accounting";
import { useToast } from "../../components/ToastContext";

const LABEL = { PENDING: "Waiting", RUNNING: "Running", DONE: "Reversed", FAILED: "Failed", CANCELLED: "Cancelled" };

export default function ScheduledReversalsView() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [rows, setRows] = useState([]);
  const [error, setError] = useState(false);
  const load = useCallback(async () => { try { setError(false); setRows(await listScheduledReversals()); } catch { setError(true); } }, []);
  useEffect(() => { load(); }, [load]);
  async function cancel(r) {
    try { await cancelScheduledReversal(r.id); show("Automatic reversal cancelled.", "success"); load(); }
    catch (err) { show(err?.response?.data?.message || "Couldn't cancel this reversal.", "error"); }
  }
  async function runNow() {
    try {
      const r = await runScheduledReversals();
      show(r.done + r.failed === 0 ? "Nothing is due yet." : `${r.done} reversed, ${r.failed} failed.`, r.failed ? "error" : "success"); load();
    } catch (err) { show(err?.response?.data?.message || "Couldn't run the reversals.", "error"); }
  }
  return (
    <div>
      <p className="crm-muted">Entries set to reverse automatically are posted on their date, once an hour. A reversal that can't be posted (for example in a locked period) shows as failed with the reason, so you can fix it and schedule it again.</p>
      {can("POST_JOURNAL") && <div className="crm-toolbar"><button className="btn" type="button" onClick={runNow}>Run due reversals now</button></div>}
      {error && <p role="alert" className="crm-error">Couldn't load scheduled reversals.</p>}
      <table className="crm-table">
        <thead><tr><th>Entry</th><th>Entry date</th><th>Reverses on</th><th>Status</th><th /></tr></thead>
        <tbody>
          {rows.map((r) => (
            <tr key={r.id}>
              <td>{r.entryLabel}</td><td>{r.entryDate}</td><td>{r.reverseOn}</td>
              <td>{LABEL[r.status] || r.status}{r.status === "FAILED" && r.error ? <div role="note" className="crm-error">{r.error}</div> : null}</td>
              <td>{can("POST_JOURNAL") && (r.status === "PENDING" || r.status === "FAILED") && <button className="btn" type="button" onClick={() => cancel(r)}>Cancel</button>}</td>
            </tr>
          ))}
          {!rows.length && !error && <tr><td colSpan={5} className="crm-muted">No automatic reversals are scheduled.</td></tr>}
        </tbody>
      </table>
    </div>
  );
}
