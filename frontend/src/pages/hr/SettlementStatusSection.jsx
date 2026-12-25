import { useEffect, useState } from "react";
import { getPaySettlement } from "../../api/hr";

/** For a leaver: whether their full-and-final settlement has been paid, and what is still open (clearance tasks, items not returned). Payroll administrators only. */
export default function SettlementStatusSection({ employeeId }) {
  const [s, setS] = useState(null);
  const [state, setState] = useState("loading");
  useEffect(() => {
    let live = true;
    getPaySettlement(employeeId).then((r) => { if (live) { setS(r); setState("ok"); } }).catch((e) => { if (live) setState([403, 404].includes(e?.response?.status) ? "hidden" : e?.response?.data?.code === "CURRENCY_MISSING" ? "nocurrency" : "error"); });
    return () => { live = false; };
  }, [employeeId]);
  if (state === "hidden") return null;
  if (state === "nocurrency") return <section aria-label="Final settlement"><h3>Final settlement</h3><p className="muted">The payroll currency isn't set yet, so the settlement can't be shown. Set it in payroll settings.</p></section>;
  if (state === "error") return <p role="alert">Couldn't load the settlement status.</p>;
  if (!s) return null;
  return (
    <section aria-label="Final settlement">
      <h3>Final settlement</h3>
      <p>{s.settled ? `Settled, paid in ${s.targetMonth}.` : s.hasPay === false ? "No pay is on record for this person, so there is nothing to settle." : "Not settled yet."}</p>
      {!s.settled && (s.openOffboardingTasks > 0 || s.unreturnedAssets > 0) && (
        <p role="status">Still open: {[s.openOffboardingTasks > 0 && `${s.openOffboardingTasks} clearance task${s.openOffboardingTasks === 1 ? "" : "s"}`, s.unreturnedAssets > 0 && `${s.unreturnedAssets} item${s.unreturnedAssets === 1 ? "" : "s"} not returned`].filter(Boolean).join(" and ")}.</p>)}
    </section>
  );
}
