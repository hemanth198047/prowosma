import { useState } from "react";
import { createCreditNote, createDebitNote } from "../../api/accounting";
import { useToast } from "../../components/ToastContext";
import { digits, fromMinor, today, toMinor } from "./accHelpers";

const newKey = () => (globalThis.crypto?.randomUUID ? globalThis.crypto.randomUUID() : `k-${Date.now()}-${Math.random()}`);

/** A credit note (sales) or debit note (purchase) against one posted document. */
export default function NoteForm({ sales, documentId, label, outstandingMinor, accounts, currency, onDone, onCancel }) {
  const d = digits(currency);
  const { show } = useToast();
  const noun = sales ? "Credit note" : "Debit note";
  const [date, setDate] = useState(today());
  const [amount, setAmount] = useState(fromMinor(BigInt(outstandingMinor), d));
  const [account, setAccount] = useState("");
  const [reason, setReason] = useState("");
  const [key, setKey] = useState(newKey);
  const [error, setError] = useState("");
  const m = toMinor(amount, d);
  async function submit(e) {
    e.preventDefault(); setError("");
    if (!m || m <= 0n) return setError("Enter an amount above zero.");
    if (!reason.trim()) return setError("Give a reason for the note.");
    try {
      await (sales ? createCreditNote : createDebitNote)(documentId, { date, amount: fromMinor(m, d), accountId: account, reason: reason.trim() }, key);
      show(`${noun} recorded.`, "success"); setKey(newKey()); onDone();
    } catch (err) { setError(err?.response?.data?.message || `Couldn't record this ${noun.toLowerCase()}.`); }
  }
  return (
    <form className="crm-panel" onSubmit={submit} aria-label={noun}>
      <h3>{noun} against {label}</h3>
      <div className="acc-form-grid">
        <label>Date<input type="date" value={date} onChange={(e) => setDate(e.target.value)} required /></label>
        <label>Note amount<input className="acc-num" inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} required /></label>
        <label>{sales ? "Income account to adjust" : "Expense account to adjust"}
          <select value={account} onChange={(e) => setAccount(e.target.value)} required>
            <option value="">Choose an account</option>
            {accounts.map((a) => <option key={a.id} value={a.id}>{a.code} · {a.name}</option>)}
          </select>
        </label>
        <label>Reason<input value={reason} onChange={(e) => setReason(e.target.value)} maxLength={500} required /></label>
      </div>
      {error && <p role="alert" className="crm-error">{error}</p>}
      <div className="crm-toolbar" style={{ marginTop: 10 }}>
        <button className="btn btn-primary" type="submit">Record {noun.toLowerCase()}</button>
        <button className="btn" type="button" onClick={onCancel}>Cancel</button>
      </div>
    </form>
  );
}
