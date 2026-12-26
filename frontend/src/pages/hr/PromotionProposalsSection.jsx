import { useCallback, useEffect, useState } from "react";
import { applyDuePromotions, approvePromotionProposal, getPayGrades, getPromotionProposals, rejectPromotionProposal, withdrawPromotionProposal } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const STATUS = { PROPOSED: "Waiting for HR", APPROVED: "Approved, applies on its date", APPLIED: "Applied", FAILED: "Could not be applied", REJECTED: "Declined", WITHDRAWN: "Withdrawn", APPLYING: "Being applied" };
const what = (p) => [p.toDesignation && `title ${p.toDesignation}`, p.toDepartment && `department ${p.toDepartment}`, p.toManager && `manager ${p.toManager}`].filter(Boolean).join(", ");

/** Proposed role changes. HR decides (and a payroll administrator can attach the new basic pay); managers see the ones they proposed. */
export default function PromotionProposalsSection({ admin }) {
  const { show } = useToast();
  const [items, setItems] = useState(null);
  const [notes, setNotes] = useState({});
  const [pay, setPay] = useState({});
  const [grades, setGrades] = useState([]);
  useEffect(() => { Promise.resolve().then(() => getPayGrades()).then((g) => setGrades(Array.isArray(g) ? g.filter((x) => x.active) : [])).catch(() => setGrades([])); }, []);
  const load = useCallback(async () => { try { setItems(await getPromotionProposals()); } catch { setItems(null); } }, []);
  useEffect(() => { load(); }, [load]);
  const act = async (fn, ok) => { try { const r = await fn(); show(ok, "success"); load(); return r; } catch (e) { show(errText(e, "That didn't work."), "error"); return null; } };
  if (!items || items.length === 0) return null;
  const open = items.filter((p) => p.status === "PROPOSED");
  const rest = items.filter((p) => p.status !== "PROPOSED");
  const due = items.some((p) => p.status === "APPROVED");
  return (
    <section aria-label="Proposed role changes">
      <h3>Proposed role changes</h3>
      {open.length > 0 && <table className="crm-table" aria-label="Waiting for a decision"><thead><tr><th>Person</th><th>Change</th><th>From</th><th>Reason</th><th>By</th>{admin && <th>Decision</th>}<th /></tr></thead>
        <tbody>{open.map((p) => <tr key={p.id}><td>{p.employee}</td><td>{p.kind.toLowerCase()}: {what(p)}</td><td>{p.effectiveDate}</td><td>{p.reason}</td><td>{p.proposedBy}</td>
          {admin && <td>
            <input aria-label={`Note for ${p.id}`} maxLength={300} placeholder="Note (needed to decline)" value={notes[p.id] ?? ""} onChange={(e) => setNotes({ ...notes, [p.id]: e.target.value })} />
            <input aria-label={`New basic for ${p.id}`} inputMode="decimal" placeholder="New monthly basic (payroll admins)" value={pay[p.id]?.basic ?? ""} onChange={(e) => setPay({ ...pay, [p.id]: { ...pay[p.id], basic: e.target.value } })} />
            {(pay[p.id]?.basic ?? "") !== "" && <input aria-label={`Pay month for ${p.id}`} type="month" value={pay[p.id]?.month ?? ""} onChange={(e) => setPay({ ...pay, [p.id]: { ...pay[p.id], month: e.target.value } })} />}
            {(pay[p.id]?.basic ?? "") !== "" && grades.length > 0 && <select aria-label={`Pay grade for ${p.id}`} value={pay[p.id]?.gradeId ?? ""} onChange={(e) => setPay({ ...pay, [p.id]: { ...pay[p.id], gradeId: e.target.value } })}><option value="">Keep current grade</option>{grades.map((x) => <option key={x.id} value={x.id}>{x.name} ({x.minBasic} to {x.maxBasic})</option>)}</select>}
            {(pay[p.id]?.basic ?? "") !== "" && <input aria-label={`Reason if outside the grade for ${p.id}`} maxLength={300} placeholder="Reason if outside the grade" value={pay[p.id]?.exception ?? ""} onChange={(e) => setPay({ ...pay, [p.id]: { ...pay[p.id], exception: e.target.value } })} />}
            <button className="btn" type="button" onClick={() => act(() => approvePromotionProposal(p.id, { note: notes[p.id] || undefined, ...(pay[p.id]?.basic ? { newMonthlyBasic: pay[p.id].basic, payEffectiveMonth: pay[p.id].month, ...(pay[p.id].gradeId ? { payGradeId: pay[p.id].gradeId } : {}), ...(pay[p.id].exception ? { gradeException: pay[p.id].exception } : {}) } : {}) }), "Approved.")}>Approve</button>{" "}
            <button className="btn" type="button" onClick={() => act(() => rejectPromotionProposal(p.id, notes[p.id] ?? ""), "Declined.")}>Decline</button></td>}
          <td><button className="btn" type="button" aria-label={`Withdraw ${p.id}`} onClick={() => act(() => withdrawPromotionProposal(p.id), "Withdrawn.")}>Withdraw</button></td></tr>)}</tbody></table>}
      {admin && due && <p><button className="btn" type="button" onClick={async () => { const r = await act(() => applyDuePromotions(), "Done."); if (r) show(`Applied ${r.applied}, could not apply ${r.failed}.`, "success"); }}>Apply changes that are due</button></p>}
      {rest.length > 0 && <ul>{rest.slice(0, 30).map((p) => <li key={p.id}>{p.employee}: {p.kind.toLowerCase()} {what(p)} from {p.effectiveDate} — {STATUS[p.status] || p.status}{p.failure ? `: ${p.failure}` : ""}{p.decisionNote ? ` (${p.decisionNote})` : ""}{p.hasPayRevision ? " (with a pay revision)" : ""}{p.payNote ? ` ${p.payNote}` : ""}
        {p.status === "APPROVED" && <>{" "}<button className="btn" type="button" aria-label={`Withdraw ${p.id}`} onClick={() => act(() => withdrawPromotionProposal(p.id), "Withdrawn.")}>Withdraw</button></>}</li>)}</ul>}
    </section>
  );
}
