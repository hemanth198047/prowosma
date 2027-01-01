import { useCallback, useEffect, useState } from "react";
import { getDeskRules, saveDeskRules } from "../../api/crmMailbox";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

const DAYS = [["1", "Mon"], ["2", "Tue"], ["3", "Wed"], ["4", "Thu"], ["5", "Fri"], ["6", "Sat"], ["7", "Sun"]];
const arr = (x) => (Array.isArray(x) ? x : []);

/** Rules the desk runs by: when live chat is open, and the periods in which no change may be planned. */
export default function DeskRulesPanel() {
  const { show } = useToast();
  const [freezes, setFreezes] = useState([]);
  const [nf, setNf] = useState({ start: "", end: "", reason: "" });
  const [hours, setHours] = useState({ on: false, days: ["1", "2", "3", "4", "5"], from: "09:00", to: "17:00", zone: "Asia/Kolkata", closedMessage: "" });
  const fail = (e, fb) => show(apiErrorMessage(e, fb), "error");

  const load = useCallback(async () => {
    try {
      const c = await getDeskRules();
      if (!c || typeof c !== "object") return;
      setFreezes(arr(c.freezeWindows));
      const h = c.chatHours;
      if (h && typeof h === "object") setHours({ on: true, days: arr(h.days).map(String), from: h.from || "09:00", to: h.to || "17:00", zone: h.zone || "Asia/Kolkata", closedMessage: h.closedMessage || "" });
    } catch (e) { fail(e, "Couldn't load the desk rules."); }
  }, []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);

  const saveFreezes = async (list) => { try { const r = await saveDeskRules({ freezeWindows: list }); setFreezes(arr(r.freezeWindows)); show("Change freezes saved.", "success"); } catch (e) { fail(e, "Couldn't save the freeze windows."); } };
  const add = () => saveFreezes([...freezes, { start: new Date(nf.start).toISOString(), end: new Date(nf.end).toISOString(), reason: nf.reason }]).then(() => setNf({ start: "", end: "", reason: "" }));
  const saveHours = async () => {
    try {
      const body = hours.on ? { chatHours: { days: hours.days.map(Number), from: hours.from, to: hours.to, zone: hours.zone, closedMessage: hours.closedMessage } } : { chatHours: {} };
      await saveDeskRules(body); show("Chat hours saved.", "success");
    } catch (e) { fail(e, "Couldn't save the chat hours."); }
  };
  const toggleDay = (d) => setHours((h) => ({ ...h, days: h.days.includes(d) ? h.days.filter((x) => x !== d) : [...h.days, d] }));

  return <section aria-label="Desk rules">
    <h3>Change freezes</h3>
    <p>No change can be planned inside a freeze unless it is marked as an emergency change with a reason (it then needs the high-risk number of approvals).</p>
    <ul>{freezes.map((f, i) => <li key={i}>{f.reason}: {f.start} to {f.end} <button type="button" className="btn-secondary" onClick={() => saveFreezes(freezes.filter((_, j) => j !== i))}>Remove</button></li>)}</ul>
    <label>From<input type="datetime-local" value={nf.start} onChange={(e) => setNf({ ...nf, start: e.target.value })} /></label>
    <label>To<input type="datetime-local" value={nf.end} onChange={(e) => setNf({ ...nf, end: e.target.value })} /></label>
    <label>Reason<input value={nf.reason} onChange={(e) => setNf({ ...nf, reason: e.target.value })} /></label>
    <button type="button" className="btn-secondary" disabled={!nf.start || !nf.end || !nf.reason.trim()} onClick={add}>Add freeze</button>
    <h3>Live chat hours</h3>
    <label><input type="checkbox" checked={hours.on} onChange={(e) => setHours({ ...hours, on: e.target.checked })} /> Only offer chat during set hours</label>
    {hours.on && <>
      <div>{DAYS.map(([d, n]) => <label key={d}><input type="checkbox" checked={hours.days.includes(d)} onChange={() => toggleDay(d)} /> {n}</label>)}</div>
      <label>Opens<input value={hours.from} onChange={(e) => setHours({ ...hours, from: e.target.value })} placeholder="09:00" /></label>
      <label>Closes<input value={hours.to} onChange={(e) => setHours({ ...hours, to: e.target.value })} placeholder="17:00" /></label>
      <label>Time zone<input value={hours.zone} onChange={(e) => setHours({ ...hours, zone: e.target.value })} placeholder="Asia/Kolkata" /></label>
      <label>Message outside hours (optional)<input value={hours.closedMessage} onChange={(e) => setHours({ ...hours, closedMessage: e.target.value })} /></label>
    </>}
    <button type="button" className="btn-secondary" onClick={saveHours}>Save chat hours</button>
  </section>;
}
