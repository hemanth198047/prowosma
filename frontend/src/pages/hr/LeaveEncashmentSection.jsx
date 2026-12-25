import { useCallback, useEffect, useState } from "react";
import { approveEncashment, cancelEncashment, getEncashments, getLeaveTypes, rejectEncashment, reverseEncashment, submitEncashment } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const STATUS = { SUBMITTED: "Waiting", APPROVED: "Approved", REJECTED: "Declined", CANCELLED: "Cancelled", REVERSED: "Reversed" };
const thisMonth = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`; };

/** Paying out unused leave while employed: the person asks, payroll administrators decide and pick the pay month. Hidden when payroll is off. */
export default function LeaveEncashmentSection({ employee, admin }) {
  const { show } = useToast();
  const [types, setTypes] = useState([]);
  const [mine, setMine] = useState([]);
  const [queue, setQueue] = useState(null);
  const [off, setOff] = useState(false);
  const [f, setF] = useState({ typeId: "", days: "" });
  const [months, setMonths] = useState({});
  const [reasons, setReasons] = useState({});
  const [formError, setFormError] = useState("");
  const load = useCallback(async () => {
    try {
      setOff(false);
      setTypes((await getLeaveTypes()).filter((t) => t.active && Number(t.encashMax) > 0));
      if (employee) setMine(await getEncashments("mine"));
      if (admin) { try { setQueue(await getEncashments("all")); } catch { setQueue(null); } }
    } catch { setOff(true); }
  }, [employee, admin]);
  useEffect(() => { load(); }, [load]);
  const act = async (fn, ok) => { try { await fn(); show(ok, "success"); load(); } catch (e) { show(errText(e, "That didn't work."), "error"); } };
  const waiting = (queue || []).filter((x) => x.status === "SUBMITTED");
  const approved = (queue || []).filter((x) => x.status === "APPROVED");
  if (off || (types.length === 0 && waiting.length === 0 && approved.length === 0 && mine.length === 0)) return null;
  return (
    <section aria-label="Leave pay-out">
      <h3>Leave pay-out</h3>
      {employee && types.length > 0 && <form className="crm-panel acc-form-grid" aria-label="Ask for a leave pay-out" onSubmit={async (e) => { e.preventDefault(); setFormError(""); try { await submitEncashment(f); setF({ typeId: "", days: "" }); show("Requested.", "success"); load(); } catch (x) { setFormError(errText(x, "Couldn't request this.")); } }}>
        <label>Leave type<select required value={f.typeId} onChange={(e) => setF({ ...f, typeId: e.target.value })}><option value="">Choose…</option>{types.map((t) => <option key={t.id} value={t.id}>{t.name} (up to {t.encashMax} days a year)</option>)}</select></label>
        <label>Days to be paid<input required inputMode="decimal" value={f.days} onChange={(e) => setF({ ...f, days: e.target.value })} /></label>
        <button className="btn" type="submit">Ask for pay-out</button>
        {formError && <div role="alert" className="acc-error">{formError}</div>}
      </form>}
      {mine.length > 0 && <table className="crm-table" aria-label="My pay-out requests"><thead><tr><th>Type</th><th className="acc-num">Days</th><th>Status</th><th /></tr></thead>
        <tbody>{mine.map((x) => <tr key={x.id}><td>{x.type}</td><td className="acc-num">{x.days}</td>
          <td>{STATUS[x.status] || x.status}{x.status === "APPROVED" && ` in ${x.targetMonth} payroll, ${x.amount}`}{x.decisionNote && <div className="muted">{x.decisionNote}</div>}</td>
          <td>{x.status === "SUBMITTED" && <button className="btn" type="button" onClick={() => act(() => cancelEncashment(x.id), "Withdrawn.")}>Withdraw</button>}</td></tr>)}</tbody></table>}
      {waiting.length > 0 && <>
        <h4>Pay-outs waiting for payroll</h4>
        <table className="crm-table" aria-label="Pay-outs waiting"><thead><tr><th>Person</th><th>Type</th><th className="acc-num">Days</th><th>Pay month</th><th>Reason if declined</th><th /></tr></thead>
          <tbody>{waiting.map((x) => <tr key={x.id}><td>{x.employeeName || x.employeeId}</td><td>{x.type}</td><td className="acc-num">{x.days}</td>
            <td><input type="month" aria-label={`Pay month for ${x.id}`} value={months[x.id] ?? thisMonth()} onChange={(e) => setMonths({ ...months, [x.id]: e.target.value })} /></td>
            <td><input aria-label={`Reason for ${x.id}`} maxLength={300} value={reasons[x.id] ?? ""} onChange={(e) => setReasons({ ...reasons, [x.id]: e.target.value })} /></td>
            <td><button className="btn" type="button" onClick={() => act(() => approveEncashment(x.id, months[x.id] ?? thisMonth()), "Approved.")}>Approve</button>{" "}
              <button className="btn" type="button" onClick={() => act(() => rejectEncashment(x.id, reasons[x.id] ?? ""), "Declined.")}>Decline</button></td></tr>)}</tbody></table>
      </>}
      {approved.length > 0 && <>
        <h4>Approved pay-outs</h4>
        <ul>{approved.map((x) => <li key={x.id}>{x.employeeName || x.employeeId}: {x.days} days of {x.type}, {x.amount} in {x.targetMonth} {" "}
          <button className="btn" type="button" aria-label={`Reverse ${x.id}`} onClick={() => act(() => reverseEncashment(x.id), "Reversed.")}>Reverse</button></li>)}</ul>
      </>}
    </section>
  );
}
