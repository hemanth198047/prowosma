import { useEffect, useState } from "react";
import { getExitSummary } from "../../api/hr";

const REASON = { BETTER_PAY: "Better pay", CAREER_GROWTH: "Career growth", MANAGER: "Manager", WORK_CULTURE: "Work culture", RELOCATION: "Relocation", PERSONAL: "Personal", HEALTH: "Health", RETIREMENT: "Retirement", OTHER: "Other" };
const YMN = { YES: "Yes", NO: "No", MAYBE: "Maybe" };

function Counts({ title, data, labels }) {
  const rows = Object.entries(data || {});
  const total = rows.reduce((n, [, v]) => n + v, 0) || 1;
  return (
    <div>
      <h4>{title}</h4>
      <table className="crm-table"><tbody>
        {rows.sort((a, b) => b[1] - a[1]).map(([k, v]) => <tr key={k}><td>{labels[k] || k}</td><td>{v}</td><td>{Math.round((v * 100) / total)}%</td></tr>)}
      </tbody></table>
    </div>
  );
}

/** Why people leave, as counts only. The server shows nothing until there are enough interviews that no one can be picked out. HR administrators only. */
export default function ExitSummarySection() {
  const [s, setS] = useState(null);
  const [state, setState] = useState("loading");
  useEffect(() => {
    let live = true;
    getExitSummary().then((r) => { if (live) { setS(r); setState("ok"); } })
      .catch((e) => { if (live) setState(e?.response?.status === 403 ? "hidden" : "error"); });
    return () => { live = false; };
  }, []);
  if (state === "hidden") return null;
  if (state === "error") return <p role="alert">Couldn't load the exit interview summary.</p>;
  if (!s) return null;
  return (
    <section aria-label="Exit interview summary">
      <h3>Why people leave</h3>
      {s.hidden ? (
        <p className="muted">{s.interviews} of the {s.minimum} exit interviews needed are recorded. The summary appears once there are enough that no one can be picked out.</p>
      ) : (
        <>
          <p className="muted">Based on {s.interviews} exit interviews. Counts only, no names.</p>
          <Counts title="Main reason" data={s.reasons} labels={REASON} />
          <Counts title="Would recommend the company" data={s.wouldRecommend} labels={YMN} />
          <Counts title="Would come back" data={s.wouldReturn} labels={YMN} />
        </>
      )}
    </section>
  );
}
