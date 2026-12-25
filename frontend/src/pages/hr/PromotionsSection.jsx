import { useCallback, useEffect, useState } from "react";
import { getEmployeePromotions, getHrDepartments, getHrDesignations, proposePromotion, recordPromotion } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Promotions and transfers on a profile. A manager or HR proposes a change, HR approves it and it applies on its date; pay is attached by a payroll administrator when approving. */
export default function PromotionsSection({ employeeId, admin, own, onChanged }) {
  const { show } = useToast();
  const [items, setItems] = useState(null);
  const [designations, setDesignations] = useState([]);
  const [departments, setDepartments] = useState([]);
  const [f, setF] = useState({ kind: "PROMOTION", designationId: "", departmentId: "", effectiveDate: "", reason: "" });
  const [pf, setPf] = useState({ kind: "PROMOTION", designationId: "", departmentId: "", effectiveDate: "", reason: "" });
  const load = useCallback(async () => { try { setItems(await getEmployeePromotions(employeeId)); } catch { setItems(null); } }, [employeeId]);
  useEffect(() => { load(); }, [load]);
  useEffect(() => { if (!own) { try { getHrDesignations().then(setDesignations).catch(() => {}); getHrDepartments().then(setDepartments).catch(() => {}); } catch { /* lists stay empty */ } } }, [own]);
  if (!items) return null;
  return (
    <section>
      <h3>Promotions and transfers</h3>
      {items.length === 0 ? <p className="muted">None recorded.</p> : <ul>{items.map((p) => <li key={p.id}>{p.effectiveDate}, {p.kind.toLowerCase()}: {p.fromDesignation || "none"} to {p.toDesignation || "none"}{p.toDepartment !== p.fromDepartment ? `, ${p.fromDepartment || "none"} to ${p.toDepartment || "none"}` : ""}. {p.reason}</li>)}</ul>}
      {!own && <form className="crm-panel acc-form-grid" aria-label="Propose a change" onSubmit={async (e) => { e.preventDefault(); try { await proposePromotion(employeeId, { ...pf, effectiveDate: pf.effectiveDate || undefined }); show("Proposed. HR will decide.", "success"); setPf({ ...pf, designationId: "", departmentId: "", reason: "" }); } catch (x) { show(errText(x, "Couldn't propose it."), "error"); } }}>
        <label>Kind<select value={pf.kind} onChange={(e) => setPf({ ...pf, kind: e.target.value })}><option value="PROMOTION">Promotion</option><option value="TRANSFER">Transfer</option><option value="REVISION">Title change</option></select></label>
        <label>Proposed designation<select value={pf.designationId} onChange={(e) => setPf({ ...pf, designationId: e.target.value })}><option value="">No change</option>{designations.map((d) => <option key={d.id} value={d.id}>{d.title}</option>)}</select></label>
        <label>Proposed department<select value={pf.departmentId} onChange={(e) => setPf({ ...pf, departmentId: e.target.value })}><option value="">No change</option>{departments.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select></label>
        <label>Takes effect<input type="date" value={pf.effectiveDate} onChange={(e) => setPf({ ...pf, effectiveDate: e.target.value })} /></label>
        <label>Why<input required maxLength={500} value={pf.reason} onChange={(e) => setPf({ ...pf, reason: e.target.value })} /></label>
        <button className="btn" type="submit">Propose for HR approval</button>
      </form>}
      {admin && <form className="crm-panel acc-form-grid" aria-label="Record a promotion" onSubmit={async (e) => { e.preventDefault(); try { await recordPromotion(employeeId, f); show("Recorded.", "success"); setF({ ...f, designationId: "", departmentId: "", reason: "" }); load(); onChanged?.(); } catch (x) { show(errText(x, "Couldn't record it."), "error"); } }}>
        <label>Kind<select value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}><option value="PROMOTION">Promotion</option><option value="TRANSFER">Transfer</option><option value="REVISION">Title change</option></select></label>
        <label>New designation<select value={f.designationId} onChange={(e) => setF({ ...f, designationId: e.target.value })}><option value="">No change</option>{designations.map((d) => <option key={d.id} value={d.id}>{d.title}</option>)}</select></label>
        <label>New department<select value={f.departmentId} onChange={(e) => setF({ ...f, departmentId: e.target.value })}><option value="">No change</option>{departments.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select></label>
        <label>Effective<input type="date" value={f.effectiveDate} onChange={(e) => setF({ ...f, effectiveDate: e.target.value })} /></label>
        <label>Reason<input required maxLength={500} value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} /></label>
        <button className="btn" type="submit">Record</button>
      </form>}
    </section>
  );
}
