import { useCallback, useEffect, useState } from "react";
import { addOvertimeRule, createOvertimeRequest, endOvertimeRule, getOvertimeRequestPolicy, getOvertimeRequests, getOvertimeRules, getUnapprovedOvertime, overtimeRequestAction, previewOvertimeRequest, saveOvertimeRequestPolicy } from "../../api/hr";

const say = (x, fallback) => x?.response?.data?.message || fallback;
const list = (r) => (Array.isArray(r) ? r : []);
const today = () => { const n = new Date(); return `${n.getFullYear()}-${String(n.getMonth() + 1).padStart(2, "0")}-${String(n.getDate()).padStart(2, "0")}`; };
const thisMonth = () => today().slice(0, 7);
const blankReq = { date: "", settleAs: "PAY", exceptionReason: "", exceedCompanyCap: false, capExceptionReason: "", note: "" };
const blankRule = { jurisdiction: "", workerCategory: "ANY", effectiveFrom: "", effectiveTo: "", minWorkdayMultiplier: "", minRestDayMultiplier: "", dailyCapMinutes: "", weeklyCapMinutes: "", sourceUrl: "", verifiedOn: "", note: "" };
const POLICY_KEYS = ["unpaidBreakMinutes", "roundingUnit", "roundingMode", "dailyCapMinutes", "weeklyCapMinutes", "weekStartDay", "compLeaveTypeId", "compMinutesPerHalfDay", "noShiftStandardDailyMinutes", "jurisdiction", "workerCategory"];

/** Overtime asked for one day at a time. Attendance backs it, a supervisor approves, then it is paid or taken as leave. Payroll administrators also manage the policy and the statutory rules here. */
export default function OvertimeRequestsSection({ admin = false }) {
  const [rows, setRows] = useState([]);
  const [policy, setPolicy] = useState({});
  const [rules, setRules] = useState([]);
  const [month, setMonth] = useState(thisMonth());
  const [unapproved, setUnapproved] = useState(null);
  const [r, setR] = useState(blankReq);
  const [preview, setPreview] = useState(null);
  const [rule, setRule] = useState(blankRule);
  const [reason, setReason] = useState("");
  const [error, setError] = useState("");
  const [ok, setOk] = useState("");

  const load = useCallback(async () => {
    try { setRows(list(await getOvertimeRequests({ mine: !admin }))); } catch { setRows([]); }
    if (admin) {
      try { setPolicy((await getOvertimeRequestPolicy()) || {}); } catch { setPolicy({}); }
      try { setRules(list(await getOvertimeRules())); } catch { setRules([]); }
    }
  }, [admin]);
  useEffect(() => { load(); }, [load]);

  async function run(fn, done) {
    setError(""); setOk("");
    try { await fn(); setOk(done); await load(); return true; } catch (x) { setError(say(x, "That didn't work.")); return false; }
  }
  const body = () => ({ date: r.date, settleAs: r.settleAs, ...(r.exceptionReason ? { exceptionReason: r.exceptionReason } : {}), ...(r.exceedCompanyCap ? { exceedCompanyCap: true, capExceptionReason: r.capExceptionReason } : {}), ...(r.note ? { note: r.note } : {}) });
  async function check() {
    setError(""); setOk(""); setPreview(null);
    try { setPreview(await previewOvertimeRequest(body())); } catch (x) { setError(say(x, "That didn't work.")); }
  }
  async function send(e) {
    e.preventDefault();
    if (await run(() => createOvertimeRequest(body()), "Sent to your supervisor.")) { setR(blankReq); setPreview(null); }
  }
  async function showUnapproved() {
    setError("");
    try { setUnapproved(await getUnapprovedOvertime(month)); } catch (x) { setError(say(x, "Couldn't load it.")); }
  }
  async function savePolicy(e) {
    e.preventDefault();
    const b = {}; POLICY_KEYS.forEach((k) => { b[k] = policy[k] ?? ""; });
    await run(() => saveOvertimeRequestPolicy(b), "Policy saved.");
  }
  async function addRule(e) {
    e.preventDefault();
    const b = {}; Object.entries(rule).forEach(([k, v]) => { if (v !== "") b[k] = v; });
    if (await run(() => addOvertimeRule(b), "Rule added.")) setRule(blankRule);
  }
  const setP = (k, v) => setPolicy({ ...policy, [k]: v });

  return (
    <section className="card" aria-label="Overtime requests">
      <h3>Overtime requests</h3>
      <p className="muted">Ask for the overtime attendance shows for a day. Your supervisor approves it, then it is paid or taken as compensatory leave, never both. Overtime nobody asked for is shown but never deducted.</p>
      {error && <p role="alert" className="error">{error}</p>}
      {ok && <p role="status" className="ok">{ok}</p>}

      <form onSubmit={send} aria-label="Ask for overtime">
        <input aria-label="Overtime day" type="date" max={today()} value={r.date} onChange={(e) => setR({ ...r, date: e.target.value })} required />
        <select aria-label="Take it as" value={r.settleAs} onChange={(e) => setR({ ...r, settleAs: e.target.value })}><option value="PAY">Pay</option><option value="COMP_LEAVE">Compensatory leave</option></select>
        <input aria-label="Reason for no-shift overtime" placeholder="Why (only if you have no shift)" value={r.exceptionReason} onChange={(e) => setR({ ...r, exceptionReason: e.target.value })} />
        <label><input aria-label="Exceed the company cap" type="checkbox" checked={r.exceedCompanyCap} onChange={(e) => setR({ ...r, exceedCompanyCap: e.target.checked })} /> Above the company's own cap</label>
        {r.exceedCompanyCap && <input aria-label="Why the cap should be exceeded" placeholder="Why" value={r.capExceptionReason} onChange={(e) => setR({ ...r, capExceptionReason: e.target.value })} />}
        <button className="btn" type="button" onClick={check} disabled={!r.date}>Check</button>
        <button className="btn primary" type="submit">Send for approval</button>
      </form>
      {preview && <p role="status" aria-label="Overtime check">Worked {preview.workedMinutes} min{preview.scheduledMinutes ? ` of a ${preview.scheduledMinutes} min shift` : " with no shift"}: you can ask for {preview.requestedMinutes} min ({String(preview.kind).toLowerCase().replace("_", " ")}).{preview.overCapMinutes > 0 ? ` ${preview.overCapMinutes} min are over the cap and are not part of this request.` : ""}</p>}

      <table className="table"><thead><tr><th>Day</th><th>Person</th><th>Minutes</th><th>Taken as</th><th>Status</th><th /></tr></thead><tbody>
        {rows.map((x) => <tr key={x.id}><td>{x.date}</td><td>{x.employeeName}</td><td>{x.requestedMinutes}{x.overCapMinutes > 0 ? ` (+${x.overCapMinutes} over cap)` : ""}</td><td>{x.settleAs === "PAY" ? "Pay" : "Leave"}</td>
          <td>{x.status}{x.settlementError ? ` - ${x.settlementError}` : ""}{x.payoutMonth ? ` (paid in ${x.payoutMonth})` : ""}{x.status === "SETTLED" && x.settleAs === "COMP_LEAVE" ? ` (${x.compHalves / 2} days credited)` : ""}</td>
          <td>
            {(x.status === "PENDING_APPROVAL" || (x.status === "APPROVED" && x.settlementError)) && <button className="btn" type="button" aria-label={`Cancel overtime ${x.date} ${x.employeeName}`} onClick={() => run(() => overtimeRequestAction(x.id, "cancel"), "Cancelled.")}>Cancel</button>}
            {admin && x.status === "APPROVED" && x.settlementError && <button className="btn" type="button" aria-label={`Retry overtime ${x.date} ${x.employeeName}`} onClick={() => run(() => overtimeRequestAction(x.id, "retry"), "Settled.")}>Retry</button>}
            {admin && x.status === "SETTLED" && <button className="btn" type="button" aria-label={`Reverse overtime ${x.date} ${x.employeeName}`} onClick={() => run(() => overtimeRequestAction(x.id, "reverse", { reason }), "Reversed.")}>Reverse</button>}
          </td></tr>)}
        {rows.length === 0 && <tr><td colSpan={6}>No overtime requests yet.</td></tr>}
      </tbody></table>

      {admin && <>
        <input aria-label="Reason for reversal" placeholder="Reason (needed to reverse)" value={reason} onChange={(e) => setReason(e.target.value)} />
        <h4>Not asked for yet</h4>
        <label>Month <input aria-label="Month to check" type="month" value={month} onChange={(e) => setMonth(e.target.value)} /></label> <button className="btn" type="button" onClick={showUnapproved}>Show overtime nobody asked for</button>
        {unapproved && <><p className="muted">{unapproved.note}</p><ul>{list(unapproved.rows).map((x, i) => <li key={i}>{x.name} on {x.date}: {x.attendanceMinutes} min ({String(x.kind).toLowerCase().replace("_", " ")})</li>)}{list(unapproved.rows).length === 0 && <li>Nothing outstanding.</li>}</ul></>}

        <h4>Policy</h4>
        <form onSubmit={savePolicy} aria-label="Overtime policy">
          <input aria-label="Unpaid break minutes" placeholder="Unpaid break (min)" value={policy.unpaidBreakMinutes ?? ""} onChange={(e) => setP("unpaidBreakMinutes", e.target.value)} />
          <input aria-label="Rounding step minutes" placeholder="Round to (min)" value={policy.roundingUnit ?? ""} onChange={(e) => setP("roundingUnit", e.target.value)} />
          <select aria-label="Rounding mode" value={policy.roundingMode || "DOWN"} onChange={(e) => setP("roundingMode", e.target.value)}><option value="DOWN">Down</option><option value="NEAREST">Nearest</option><option value="UP">Up</option></select>
          <input aria-label="Daily cap minutes" placeholder="Daily cap (min)" value={policy.dailyCapMinutes ?? ""} onChange={(e) => setP("dailyCapMinutes", e.target.value)} />
          <input aria-label="Weekly cap minutes" placeholder="Weekly cap (min)" value={policy.weeklyCapMinutes ?? ""} onChange={(e) => setP("weeklyCapMinutes", e.target.value)} />
          <input aria-label="Ordinary daily minutes for people with no shift" placeholder="No-shift ordinary day (min)" value={policy.noShiftStandardDailyMinutes ?? ""} onChange={(e) => setP("noShiftStandardDailyMinutes", e.target.value)} />
          <input aria-label="Compensatory leave type id" placeholder="Comp leave type id" value={policy.compLeaveTypeId ?? ""} onChange={(e) => setP("compLeaveTypeId", e.target.value)} />
          <input aria-label="Minutes that earn half a day" placeholder="Minutes per half day" value={policy.compMinutesPerHalfDay ?? ""} onChange={(e) => setP("compMinutesPerHalfDay", e.target.value)} />
          <input aria-label="Default jurisdiction" placeholder="Jurisdiction" value={policy.jurisdiction ?? ""} onChange={(e) => setP("jurisdiction", e.target.value)} />
          <input aria-label="Default worker category" placeholder="Worker category" value={policy.workerCategory ?? ""} onChange={(e) => setP("workerCategory", e.target.value)} />
          <button className="btn primary" type="submit">Save policy</button>
        </form>

        <h4>Statutory overtime rules</h4>
        <p className="muted">Enter these only from the official source. Without a verified rule for a person's jurisdiction and worker category, approved overtime waits and is not paid.</p>
        <table className="table"><thead><tr><th>Jurisdiction</th><th>Category</th><th>From</th><th>To</th><th>Minimum rates</th><th>Caps (min)</th><th>Source</th><th /></tr></thead><tbody>
          {rules.map((x) => <tr key={x.id}><td>{x.jurisdiction}</td><td>{x.workerCategory}</td><td>{x.effectiveFrom}</td><td>{x.effectiveTo || "open"}</td><td>{x.minWorkdayMultiplier || "-"} / {x.minRestDayMultiplier || "-"}</td><td>{x.dailyCapMinutes || "-"} / {x.weeklyCapMinutes || "-"}</td><td>{x.sourceUrl} (checked {x.verifiedOn})</td>
            <td>{!x.effectiveTo && <button className="btn" type="button" aria-label={`End rule ${x.jurisdiction} ${x.workerCategory}`} onClick={() => { const d = window.prompt("Last day this rule applies (yyyy-mm-dd)"); if (d) run(() => endOvertimeRule(x.id, { effectiveTo: d }), "Rule ended."); }}>End</button>}</td></tr>)}
          {rules.length === 0 && <tr><td colSpan={8}>No statutory rules yet.</td></tr>}
        </tbody></table>
        <form onSubmit={addRule} aria-label="Add statutory rule">
          <input aria-label="Rule jurisdiction" placeholder="Jurisdiction" value={rule.jurisdiction} onChange={(e) => setRule({ ...rule, jurisdiction: e.target.value })} required />
          <input aria-label="Rule worker category" placeholder="Worker category (ANY)" value={rule.workerCategory} onChange={(e) => setRule({ ...rule, workerCategory: e.target.value })} />
          <input aria-label="Rule first day" type="date" value={rule.effectiveFrom} onChange={(e) => setRule({ ...rule, effectiveFrom: e.target.value })} required />
          <input aria-label="Rule last day" type="date" value={rule.effectiveTo} onChange={(e) => setRule({ ...rule, effectiveTo: e.target.value })} />
          <input aria-label="Minimum working-day multiplier" placeholder="Min working-day rate" value={rule.minWorkdayMultiplier} onChange={(e) => setRule({ ...rule, minWorkdayMultiplier: e.target.value })} />
          <input aria-label="Minimum rest-day multiplier" placeholder="Min rest-day rate" value={rule.minRestDayMultiplier} onChange={(e) => setRule({ ...rule, minRestDayMultiplier: e.target.value })} />
          <input aria-label="Statutory daily cap" placeholder="Daily cap (min)" value={rule.dailyCapMinutes} onChange={(e) => setRule({ ...rule, dailyCapMinutes: e.target.value })} />
          <input aria-label="Statutory weekly cap" placeholder="Weekly cap (min)" value={rule.weeklyCapMinutes} onChange={(e) => setRule({ ...rule, weeklyCapMinutes: e.target.value })} />
          <input aria-label="Official source address" placeholder="https://official source" value={rule.sourceUrl} onChange={(e) => setRule({ ...rule, sourceUrl: e.target.value })} required />
          <input aria-label="Date you checked it" type="date" value={rule.verifiedOn} onChange={(e) => setRule({ ...rule, verifiedOn: e.target.value })} required />
          <button className="btn primary" type="submit">Add rule</button>
        </form>
      </>}
    </section>
  );
}
