import { useCallback, useEffect, useState } from "react";
import { getStatementLines, importStatement, removeStatementLine } from "../../api/accounting";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Import a bank statement CSV for the chosen account and see which ledger lines look like each statement line. Importing posts and clears nothing. */
export default function StatementImport({ accountId, upTo }) {
  const { show } = useToast();
  const [rows, setRows] = useState(null);
  const [busy, setBusy] = useState(false);
  const load = useCallback(async () => { try { setRows(await getStatementLines(accountId, upTo)); } catch { setRows(null); } }, [accountId, upTo]);
  useEffect(() => { if (accountId && upTo) load(); }, [accountId, upTo, load]);
  async function onFile(e) {
    const file = e.target.files?.[0]; if (!file) return; setBusy(true);
    try { const r = await importStatement(accountId, await file.text()); show(`${r.added} added, ${r.alreadyThere} already there, ${r.skipped} skipped.${r.problems?.length ? ` ${r.problems[0]}` : ""}`, r.skipped ? "error" : "success"); load(); }
    catch (x) { show(errText(x, "Couldn't import that file."), "error"); } finally { setBusy(false); e.target.value = ""; }
  }
  return (
    <section>
      <h3>Bank statement file</h3>
      <p className="muted">Columns: date (2026-04-01), description, and amount (positive in, negative out) or debit and credit. Importing posts nothing; tick the matching ledger lines above to reconcile.</p>
      <label>Statement CSV<input type="file" accept=".csv,text/csv" disabled={busy} onChange={onFile} /></label>
      {rows && rows.length > 0 && <table className="crm-table"><thead><tr><th>Date</th><th>Description</th><th className="acc-num">Amount</th><th>Looks like</th><th /></tr></thead>
        <tbody>{rows.map((r) => <tr key={r.id}><td>{r.date}</td><td>{r.description}</td><td className="acc-num">{r.amount}</td>
          <td>{r.suggestions.length === 0 ? "No ledger line with that amount" : r.suggestions.map((s) => `${s.entryLabel} (${s.date})`).join(", ")}</td>
          <td><button className="btn" type="button" aria-label={`Remove statement line ${r.description}`} onClick={async () => { try { await removeStatementLine(r.id); load(); } catch (x) { show(errText(x, "Couldn't remove."), "error"); } }}>Remove</button></td></tr>)}</tbody></table>}
    </section>
  );
}
