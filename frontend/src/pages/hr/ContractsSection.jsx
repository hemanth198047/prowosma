import { useCallback, useEffect, useState } from "react";
import { getContracts, getEmployeeDocuments, recordContract } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const TYPES = [["PERMANENT", "Permanent"], ["FIXED_TERM", "Fixed term"], ["CONTRACTOR", "Contractor"], ["INTERN", "Intern"]];
const typeLabel = (t) => TYPES.find(([k]) => k === t)?.[1] || t;
const blank = { type: "PERMANENT", startDate: "", endDate: "", noticeDays: "30", weeklyHours: "40", jobTitle: "", documentId: "", reason: "" };

/** Contract terms and their history on a profile. HR records; the person reads their own. Anyone else gets a 404 and sees nothing. */
export default function ContractsSection({ employeeId, admin, left = false }) {
  const { show } = useToast();
  const [rows, setRows] = useState(null);
  const [docs, setDocs] = useState([]);
  const [f, setF] = useState(blank);
  const load = useCallback(async () => {
    try { setRows(await getContracts(employeeId)); } catch { setRows(null); }
    if (admin) { try { setDocs((await getEmployeeDocuments(employeeId)).filter((d) => d.category === "CONTRACT" || d.category === "OFFER_LETTER")); } catch { setDocs([]); } }
  }, [employeeId, admin]);
  useEffect(() => { load(); }, [load]);
  if (rows === null || (rows.length === 0 && (!admin || left))) return null;
  const current = rows.find((r) => r.status === "ACTIVE");
  const submit = async (e) => {
    e.preventDefault();
    const body = { type: f.type, startDate: f.startDate, noticeDays: f.noticeDays, weeklyHours: f.weeklyHours };
    if (f.type !== "PERMANENT") body.endDate = f.endDate;
    for (const k of ["jobTitle", "documentId", "reason"]) if (f[k]) body[k] = f[k];
    try { await recordContract(employeeId, body); show("Contract saved.", "success"); setF(blank); load(); }
    catch (err) { show(err?.response?.data?.message || "Couldn't save the contract.", "error"); }
  };
  return (
    <section aria-label="Contract">
      <h3>Contract</h3>
      {rows.length === 0 ? <p className="muted">No contract terms recorded yet.</p> : (
        <table className="crm-table"><thead><tr><th>Type</th><th>From</th><th>To</th><th>Notice</th><th>Hours a week</th><th>Status</th><th>Why</th></tr></thead>
          <tbody>{rows.map((r) => (
            <tr key={r.id}><td>{typeLabel(r.type)}{r.jobTitle ? `, ${r.jobTitle}` : ""}</td><td>{r.startDate}</td><td>{r.endDate || "No end date"}</td><td>{r.noticeDays} days</td><td>{r.weeklyHours}</td>
              <td>{r.status === "ACTIVE" ? "Current" : `Replaced on ${r.supersededOn}`}</td><td>{r.reason || ""}</td></tr>))}
          </tbody></table>
      )}
      {admin && !left && (
        <form className="crm-panel acc-form-grid" aria-label="Record contract" onSubmit={submit}>
          <p className="muted">{current ? "This replaces the current contract; the earlier terms stay in the history." : "Record the first contract."}</p>
          <label>Type<select value={f.type} onChange={(e) => setF({ ...f, type: e.target.value })}>{TYPES.map(([k, l]) => <option key={k} value={k}>{l}</option>)}</select></label>
          <label>Starts<input type="date" required value={f.startDate} onChange={(e) => setF({ ...f, startDate: e.target.value })} /></label>
          {f.type !== "PERMANENT" && <label>Ends<input type="date" required value={f.endDate} onChange={(e) => setF({ ...f, endDate: e.target.value })} /></label>}
          <label>Notice period (days)<input inputMode="numeric" required value={f.noticeDays} onChange={(e) => setF({ ...f, noticeDays: e.target.value })} /></label>
          <label>Hours a week<input inputMode="numeric" required value={f.weeklyHours} onChange={(e) => setF({ ...f, weeklyHours: e.target.value })} /></label>
          <label>Job title (optional)<input maxLength={100} value={f.jobTitle} onChange={(e) => setF({ ...f, jobTitle: e.target.value })} /></label>
          <label>Signed document (optional)<select value={f.documentId} onChange={(e) => setF({ ...f, documentId: e.target.value })}><option value="">None</option>{docs.map((d) => <option key={d.id} value={d.id}>{d.title}</option>)}</select></label>
          {current && <label>Why it changes<input required maxLength={300} value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} /></label>}
          <button className="btn" type="submit">Save contract</button>
        </form>
      )}
    </section>
  );
}
