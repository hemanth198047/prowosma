import { useCallback, useEffect, useMemo, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { getAccounts, getAccSettings, listJournals, postJournal, reverseJournal } from "../../api/accounting";
import { useToast } from "../../components/ToastContext";
import { digits, fmt, fromMinor, toMinor, today, totals } from "./accHelpers";

const blank = () => ({ accountId: "", debit: "", credit: "", description: "" });
const newKey = () => (globalThis.crypto?.randomUUID ? globalThis.crypto.randomUUID() : `k-${Date.now()}-${Math.random()}`);
const errText = (e, fallback) => e?.response?.data?.message || fallback;

export default function JournalsView() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [page, setPage] = useState({ items: [], total: 0, page: 0, size: 25 });
  const [accounts, setAccounts] = useState([]);
  const [currency, setCurrency] = useState("INR");
  const [q, setQ] = useState("");
  const [loadError, setLoadError] = useState(false);
  const [open, setOpen] = useState(false);
  const [date, setDate] = useState(today());
  const [memo, setMemo] = useState("");
  const [reference, setReference] = useState("");
  const [lines, setLines] = useState([blank(), blank()]);
  const [key, setKey] = useState(newKey);
  const [busy, setBusy] = useState(false);
  const [formError, setFormError] = useState("");
  const d = digits(currency);

  const load = useCallback(async (p = 0, search = q) => {
    try {
      setLoadError(false);
      setPage(await listJournals({ page: p, size: 25, q: search || undefined }));
    } catch { setLoadError(true); }
  }, [q]);

  useEffect(() => {
    let live = true;
    (async () => {
      try {
        const [a, s] = await Promise.all([getAccounts(), getAccSettings()]);
        if (!live) return;
        setAccounts(a); setCurrency(s.baseCurrency || "INR");
      } catch { show("Couldn't load the chart of accounts.", "error"); }
    })();
    load(0, "");
    return () => { live = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const postable = useMemo(() => accounts.filter((a) => !a.group && a.active), [accounts]);
  const t = totals(lines, d);

  const setLine = (i, patch) => setLines((ls) => ls.map((l, j) => (j === i ? { ...l, ...patch } : l)));

  async function submit(e) {
    e.preventDefault();
    setFormError("");
    if (!t.valid) return setFormError(`Amounts need numbers with at most ${d} decimals.`);
    if (!t.balanced) return setFormError("Debits and credits must be equal before this can be posted.");
    setBusy(true);
    try {
      const body = {
        date, memo, reference,
        lines: lines.filter((l) => l.accountId || l.debit || l.credit).map((l) => ({ accountId: l.accountId, debit: fromMinor(toMinor(l.debit, d), d), credit: fromMinor(toMinor(l.credit, d), d), description: l.description })),
      };
      const entry = await postJournal(body, key);
      show(`Posted ${entry.label}.`, "success");
      setOpen(false); setMemo(""); setReference(""); setLines([blank(), blank()]); setKey(newKey());
      load(0);
    } catch (err) {
      setFormError(errText(err, "Couldn't post this entry."));
    } finally { setBusy(false); }
  }

  async function reverse(row) {
    const memoText = window.prompt(`Reverse ${row.entry.label}? Optional reason:`, "");
    if (memoText === null) return;
    try {
      const r = await reverseJournal(row.entry.id, { date: today(), memo: memoText || undefined });
      show(`Posted ${r.label} to reverse ${row.entry.label}.`, "success");
      load(page.page);
    } catch (err) { show(errText(err, "Couldn't reverse this entry."), "error"); }
  }

  return (
    <div>
      <div className="crm-toolbar">
        <input type="search" placeholder="Search memo, reference or number" value={q} onChange={(e) => setQ(e.target.value)} onKeyDown={(e) => e.key === "Enter" && load(0, q)} aria-label="Search journal entries" />
        <button className="btn" type="button" onClick={() => load(0, q)}>Search</button>
        {can("POST_JOURNAL") && <button className="btn btn-primary" type="button" onClick={() => setOpen((v) => !v)}>{open ? "Close" : "New journal entry"}</button>}
      </div>

      {open && (
        <form className="crm-panel" onSubmit={submit} aria-label="New journal entry">
          <div className="acc-form-grid">
            <label>Date<input type="date" value={date} onChange={(e) => setDate(e.target.value)} required /></label>
            <label>Memo<input value={memo} onChange={(e) => setMemo(e.target.value)} maxLength={500} /></label>
            <label>Reference<input value={reference} onChange={(e) => setReference(e.target.value)} maxLength={100} /></label>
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
          <button className="btn btn-primary" type="submit" disabled={busy || !t.balanced}>{busy ? "Posting…" : "Post entry"}</button>
          <p className="crm-muted">Posted entries can't be edited or deleted. To correct one, reverse it and post a new entry.</p>
        </form>
      )}

      {loadError && <p role="alert" className="crm-error">Couldn't load journal entries.</p>}
      <table className="crm-table" style={{ marginTop: 12 }}>
        <thead><tr><th>No.</th><th>Date</th><th>Memo</th><th>Reference</th><th className="acc-num">Total ({currency})</th><th>Status</th><th /></tr></thead>
        <tbody>
          {page.items.map((r) => (
            <tr key={r.entry.id}>
              <td>{r.entry.label}</td>
              <td>{r.entry.date}</td>
              <td>{r.entry.memo}</td>
              <td>{r.entry.reference}</td>
              <td className="acc-num">{fmt(r.entry.total, d)}</td>
              <td>
                {r.entry.kind === "REVERSAL" && <span className="acc-badge">Reversal</span>}
                {r.entry.kind === "CLOSING" && <span className="acc-badge">Year-end closing</span>}
                {r.reversedByLabel && <span className="acc-badge">Reversed by {r.reversedByLabel}</span>}
              </td>
              <td>{can("POST_JOURNAL") && r.entry.kind === "MANUAL" && !r.reversedById && <button className="btn" type="button" onClick={() => reverse(r)}>Reverse</button>}</td>
            </tr>
          ))}
          {!page.items.length && !loadError && <tr><td colSpan={7} className="crm-muted">No journal entries yet.</td></tr>}
        </tbody>
      </table>
      <div className="crm-toolbar" style={{ marginTop: 8 }}>
        <span className="crm-muted">{page.total} entries</span>
        <button className="btn" type="button" disabled={page.page <= 0} onClick={() => load(page.page - 1)}>Previous</button>
        <button className="btn" type="button" disabled={(page.page + 1) * page.size >= page.total} onClick={() => load(page.page + 1)}>Next</button>
      </div>
    </div>
  );
}
