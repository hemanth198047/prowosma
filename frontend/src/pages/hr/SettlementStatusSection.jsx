import { useEffect, useState } from "react";
import { getPaySettlement } from "../../api/hr";

/** For a leaver: whether their full-and-final settlement has been paid, and what is still open (clearance tasks, items not returned). Payroll administrators only. */
export default function SettlementStatusSection({ employeeId }) {
  const [s, setS] = useState(null);
  const [state, setState] = useState("loading");
  useEffect(() => {
    let live = true;
    getPaySettlement(employeeId).then((r) => { if (live) { setS(r); setState("ok"); } }).catch((e) => { if (live) setState([403, 404].includes(e?.response?.status) ? "hidden" : "error"); });
    return () => { live = false; };
  }, [employeeId]);
  if (state === "hidden") return null;
  if (state === "error") return <p role="alert">Couldn't load the settlement status.</p>;
  if (!s) return null;
  return (
    <section aria-label="Final settlement">
      <h3>Final settlement</h3>
      <p>{s.settled ? `Settled, paid in ${s.targetMonth}.` : "Not settled yet."}</p>
      {!s.settled && (s.openOffboardingTasks > 0 || s.unreturnedAssets > 0) && (
        <p role="status">Still open: {[s.openOffboardingTasks > 0 && `${s.openOffboardingTasks} clearance task${s.openOffboardingTasks === 1 ? "" : "s"}`, s.unreturnedAssets > 0 && `${s.unreturnedAssets} item${s.unreturnedAssets === 1 ? "" : "s"} not returned`].filter(Boolean).join(" and ")}.</p>)}
    </section>
  );
}
