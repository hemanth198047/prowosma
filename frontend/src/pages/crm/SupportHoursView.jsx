import { useEffect, useState } from "react";
import { getSupportHours, saveSupportHours } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import SlaTiersPanel from "./SlaTiersPanel";

const DAYS = [[1, "Mon"], [2, "Tue"], [3, "Wed"], [4, "Thu"], [5, "Fri"], [6, "Sat"], [7, "Sun"]];
const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Support hours for ticket targets. When on, response and resolution targets count only time inside these hours. Applies to tickets created or re-prioritised from then on. */
export default function SupportHoursView() {
  const { show } = useToast();
  const [h, setH] = useState(null);
  useEffect(() => { getSupportHours().then(setH).catch(() => setH(false)); }, []);
  if (h === false) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load support hours.</p></div></div>;
  if (!h) return <div className="crm-page" role="status">Loading…</div>;
  return (
    <>
    <form className="crm-panel acc-form-grid" aria-label="Support hours" onSubmit={async (e) => { e.preventDefault(); try { setH(await saveSupportHours(h)); show("Saved.", "success"); } catch (x) { show(errText(x, "Couldn't save."), "error"); } }}>
      <label><input type="checkbox" checked={h.enabled} onChange={(e) => setH({ ...h, enabled: e.target.checked })} /> Count only support hours toward ticket targets</label>
      <label>Opens<input type="time" value={h.startTime} onChange={(e) => setH({ ...h, startTime: e.target.value })} /></label>
      <label>Closes<input type="time" value={h.endTime} onChange={(e) => setH({ ...h, endTime: e.target.value })} /></label>
      <label>Time zone<input value={h.timezone} onChange={(e) => setH({ ...h, timezone: e.target.value })} /></label>
      <fieldset><legend>Days</legend>{DAYS.map(([n, l]) => <label key={n}><input type="checkbox" checked={h.workdays.includes(n)} onChange={(e) => setH({ ...h, workdays: e.target.checked ? [...h.workdays, n] : h.workdays.filter((x) => x !== n) })} /> {l}</label>)}</fieldset>
      <button className="btn" type="submit">Save</button>
    </form>
    <SlaTiersPanel />
    </>
  );
}
