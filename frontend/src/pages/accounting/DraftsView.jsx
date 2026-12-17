import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { approveDraft, discardDraft, getAccounts, getAccSettings, listDrafts, rejectDraft, saveDraft, submitDraft } from "../../api/accounting";
import { useToast } from "../../components/ToastContext";
import { digits, fmt } from "./accHelpers";
import EntryForm from "./EntryForm";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const STATUS = { DRAFT: "Draft", SUBMITTED: "Waiting for approval", REJECTED: "Sent back", POSTED: "Posted" };
const sum = (d, side) => d.lines.reduce((a, l) => a + Number(l[side] || 0), 0);

export default function DraftsView() {
  const { can, me } = useOutletContext();
  const { show } = useToast();
  const [drafts, setDrafts] = useState([]);
  const [accounts, setAccounts] = useState([]);
  const [settings, setSettings] = useState({ baseCurrency: "INR" });
  const [error, setError] = useState(false);
  const [editing, setEditing] = useState(null);   // a draft, or {} for a new one
  const [filter, setFilter] = useState("");
  const currency = settings.baseCurrency || "INR";
  const d = digits(currency);

  const load = useCallback(async () => {
    try { setError(false); setDrafts(await listDrafts(filter || undefined)); }
    catch { setError(true); }
  }, [filter]);
  useEffect(() => { load(); }, [load]);
  useEffect(() => {
    (async () => {
      try { const [a, s] = await Promise.all([getAccounts(), getAccSettings()]); setAccounts(a); setSettings(s); }
      catch { show("Couldn't load the chart of accounts.", "error"); }
    })();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const act = async (fn, ok) => {
    try { await fn(); show(ok, "success"); load(); }
    catch (err) { show(errText(err, "That didn't work."), "error"); }
  };
  async function save(body) {
    await saveDraft(editing?.id, body);
    show("Draft saved.", "success");
    setEditing(null); load();
  }
  function sendBack(x) {
    const reason = window.prompt("Why is this draft being sent back?", "");
    if (reason === null) return;
    act(() => rejectDraft(x.id, reason), "Sent back to the preparer.");
  }

  const maker = can("POST_JOURNAL"), checker = can("APPROVE_JOURNAL");
  const mineOrAdmin = (x) => maker && (x.createdBy === me?.email || me?.role === "ACC_ADMIN");
  return (
    <div>
      <div className="crm-toolbar">
        <select aria-label="Filter by status" value={filter} onChange={(e) => setFilter(e.target.value)}>
          <option value="">All drafts</option>
          {Object.entries(STATUS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
        </select>
        {maker && <button className="btn btn-primary" type="button" onClick={() => setEditing({})}>New draft</button>}
      </div>
      {editing && <EntryForm key={editing.id || "new"} ariaLabel="Draft journal entry" accounts={accounts} currency={currency} initial={editing} onDraft={save} onCancel={() => setEditing(null)} />}
      {error && <p role="alert" className="crm-error">Couldn't load drafts.</p>}
      <table className="crm-table" style={{ marginTop: 12 }}>
        <thead><tr><th>Date</th><th>Memo</th><th>Prepared by</th><th className="acc-num">Debit ({currency})</th><th className="acc-num">Credit ({currency})</th><th>Status</th><th /></tr></thead>
        <tbody>
          {drafts.map((x) => (
            <tr key={x.id}>
              <td>{x.date || "No date"}</td>
              <td>{x.memo}{x.status === "REJECTED" && x.rejectReason && <div className="crm-error">Sent back: {x.rejectReason}</div>}</td>
              <td>{x.createdBy}</td>
              <td className="acc-num">{fmt(sum(x, "debit"), d)}</td>
              <td className="acc-num">{fmt(sum(x, "credit"), d)}</td>
              <td><span className="acc-badge">{STATUS[x.status] || x.status}</span>{x.postedLabel && <span className="acc-badge">{x.postedLabel}</span>}</td>
              <td>
                {(x.status === "DRAFT" || x.status === "REJECTED") && mineOrAdmin(x) && <>
                  <button className="btn" type="button" onClick={() => setEditing(x)}>Edit</button>
                  <button className="btn" type="button" onClick={() => act(() => submitDraft(x.id), "Submitted for approval.")}>Submit</button>
                  <button className="btn" type="button" onClick={() => window.confirm("Discard this draft?") && act(() => discardDraft(x.id), "Draft discarded.")}>Discard</button>
                </>}
                {x.status === "SUBMITTED" && checker && <>
                  <button className="btn btn-primary" type="button" disabled={!settings.selfApproval && x.submittedBy === me?.email} title={!settings.selfApproval && x.submittedBy === me?.email ? "You submitted this draft, so someone else needs to approve it." : undefined}
                    onClick={() => act(() => approveDraft(x.id), "Approved and posted.")}>Approve and post</button>
                  <button className="btn" type="button" onClick={() => sendBack(x)}>Send back</button>
                </>}
              </td>
            </tr>
          ))}
          {!drafts.length && !error && <tr><td colSpan={7} className="crm-muted">No drafts.</td></tr>}
        </tbody>
      </table>
    </div>
  );
}
