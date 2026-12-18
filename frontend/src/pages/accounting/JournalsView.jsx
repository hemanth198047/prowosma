import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { getAccounts, getAccSettings, listJournals, postJournal, reverseJournal, saveDraft, scheduleReversal } from "../../api/accounting";
import { useToast } from "../../components/ToastContext";
import { digits, fmt, today } from "./accHelpers";
import EntryForm from "./EntryForm";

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
  const [key, setKey] = useState(newKey);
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

  async function post(full) {
    const { autoReverseOn, ...body } = full;
    const entry = await postJournal(body, key);   // the key makes a double click or a retry post once
    if (autoReverseOn) {
      try { await scheduleReversal(entry.id, autoReverseOn); show(`Posted ${entry.label}. It will be reversed on ${autoReverseOn}.`, "success"); }
      catch (err) { show(`Posted ${entry.label}, but the automatic reversal couldn't be scheduled: ${err?.response?.data?.message || "try again from Scheduled reversals."}`, "error"); }
    } else show(`Posted ${entry.label}.`, "success");
    setOpen(false); setKey(newKey());
    load(0);
  }
  async function saveAsDraft(body) {
    await saveDraft(null, body);
    show("Saved as a draft. Submit it from the Drafts tab.", "success");
    setOpen(false);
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

      {open && <EntryForm allowAutoReverse accounts={accounts} currency={currency} onPost={post} onDraft={can("POST_JOURNAL") ? saveAsDraft : undefined} onCancel={() => setOpen(false)} />}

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
