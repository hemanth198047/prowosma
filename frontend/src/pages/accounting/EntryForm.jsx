import { useMemo, useState } from "react";
import { digits, fromMinor, toMinor, today, totals } from "./accHelpers";

const blank = () => ({ accountId: "", debit: "", credit: "", description: "" });
const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** The journal entry form, shared by "New journal entry" and the draft editor. onPost / onDraft receive the request body and throw to show an error. */
export default function EntryForm({ accounts, currency, initial, postLabel = "Post entry", allowAutoReverse = false, onPost, onDraft, onCancel, ariaLabel = "New journal entry" }) {
  const d = digits(currency);
  const [date, setDate] = useState(initial?.date || today());
  const [memo, setMemo] = useState(initial?.memo || "");
  const [reference, setReference] = useState(initial?.reference || "");
  const [lines, setLines] = useState(() => (initial?.lines?.length ? initial.lines.map((l) => ({ accountId: l.accountId || "", debit: Number(l.debit) ? fromMinor(toMinor(String(l.debit), d), d) : "", credit: Number(l.credit) ? fromMinor(toMinor(String(l.credit), d), d) : "", description: l.description || "" })) : [blank(), blank()]));
  const [reverseOn, setReverseOn] = useState("");
  const [busy, setBusy] = useState(false);
  const [formError, setFormError] = useState("");
  const postable = useMemo(() => accounts.filter((a) => !a.group && a.active), [accounts]);
  const t = totals(lines, d);
  const setLine = (i, patch) => setLines((ls) => ls.map((l, j) => (j === i ? { ...l, ...patch } : l)));
  const body = () => ({
    date, memo, reference,
    ...(allowAutoReverse && reverseOn ? { autoReverseOn: reverseOn } : {}),
    lines: lines.filter((l) => l.accountId || l.debit || l.credit).map((l) => ({ accountId: l.accountId, debit: fromMinor(toMinor(l.debit, d) ?? 0n, d), credit: fromMinor(toMinor(l.credit, d) ?? 0n, d), description: l.description })),
  });

  async function run(fn, fallback) {
    setFormError("");
    if (!t.valid) return setFormError(`Amounts need numbers with at most ${d} decimals.`);
    setBusy(true);
    try { await fn(body()); }
    catch (err) { setFormError(errText(err, fallback)); }
    finally { setBusy(false); }
  }
  const post = (e) => { e.preventDefault(); if (!t.balanced) return setFormError("Debits and credits must be equal before this can be posted."); run(onPost, "Couldn't post this entry."); };

  return (
    <form className="crm-panel" onSubmit={post} aria-label={ariaLabel}>
      <div className="acc-form-grid">
        <label>Date<input type="date" value={date} onChange={(e) => setDate(e.target.value)} required /></label>
        <label>Memo<input value={memo} onChange={(e) => setMemo(e.target.value)} maxLength={500} /></label>
        <label>Reference<input value={reference} onChange={(e) => setReference(e.target.value)} maxLength={100} /></label>
        {allowAutoReverse && <label>Reverse automatically on<input type="date" value={reverseOn} min={date} onChange={(e) => setReverseOn(e.target.value)} /></label>}
      </div>
      <table className="crm-table acc-lines" style={{ marginTop: 10 }}>
        <thead><tr><th>Account</th><th>Description</th><th className="acc-num">Debit</th><th className="acc-num">Credit</th><th /></tr></thead>
        <tbody>
          {lines.map((l, i) => (
            <tr key={i}>
              <td>
                <select aria-label={`Account, line ${i + 1}`} value={l.accountId} onChange={(e) => setLine(i, { accountId: e.target.value })}>
                  <option value="">Choose an account</option>
                  {postable.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
                </select>
              </td>
              <td><input aria-label={`Description, line ${i + 1}`} value={l.description} onChange={(e) => setLine(i, { description: e.target.value })} /></td>
              <td><input className="acc-num" inputMode="decimal" aria-label={`Debit, line ${i + 1}`} value={l.debit} onChange={(e) => setLine(i, { debit: e.target.value, credit: e.target.value ? "" : l.credit })} /></td>
              <td><input className="acc-num" inputMode="decimal" aria-label={`Credit, line ${i + 1}`} value={l.credit} onChange={(e) => setLine(i, { credit: e.target.value, debit: e.target.value ? "" : l.debit })} /></td>
              <td>{lines.length > 2 && <button type="button" className="btn" aria-label={`Remove line ${i + 1}`} onClick={() => setLines((ls) => ls.filter((_, j) => j !== i))}>×</button>}</td>
            </tr>
          ))}
        </tbody>
        <tfoot>
          <tr>
            <td colSpan={2}><button type="button" className="btn" onClick={() => setLines((ls) => [...ls, blank()])}>Add line</button></td>
            <td className="acc-num">{fromMinor(t.debit, d)}</td>
            <td className="acc-num">{fromMinor(t.credit, d)}</td>
            <td />
          </tr>
        </tfoot>
      </table>
      <p role="status" className={"acc-balance " + (t.balanced ? "ok" : "bad")}>
        {t.balanced ? "Balanced" : t.diff === 0n ? "Enter amounts" : `Out of balance by ${fromMinor(t.diff < 0n ? -t.diff : t.diff, d)} (${t.diff > 0n ? "debits exceed credits" : "credits exceed debits"})`}
      </p>
      {formError && <p role="alert" className="crm-error">{formError}</p>}
      <div className="crm-toolbar">
        {onPost && <button className="btn btn-primary" type="submit" disabled={busy || !t.balanced}>{busy ? "Working…" : postLabel}</button>}
        {onDraft && <button className="btn" type="button" disabled={busy} onClick={() => run(onDraft, "Couldn't save this draft.")}>Save as draft</button>}
        {onCancel && <button className="btn" type="button" onClick={onCancel}>Cancel</button>}
      </div>
      {onPost && <p className="crm-muted">Posted entries can't be edited or deleted. To correct one, reverse it and post a new entry.</p>}
    </form>
  );
}
