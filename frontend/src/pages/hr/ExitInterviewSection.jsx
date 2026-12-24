import { useCallback, useEffect, useState } from "react";
import { getExitInterview, saveExitInterview } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const REASONS = [["BETTER_PAY", "Better pay"], ["CAREER_GROWTH", "Career growth"], ["MANAGER", "Manager"], ["WORK_CULTURE", "Work culture"], ["RELOCATION", "Relocation"], ["PERSONAL", "Personal reasons"], ["HEALTH", "Health"], ["RETIREMENT", "Retirement"], ["OTHER", "Other"]];
const YMN = [["YES", "Yes"], ["MAYBE", "Maybe"], ["NO", "No"]];
const blank = { conductedOn: "", primaryReason: "PERSONAL", wouldRecommend: "YES", wouldReturn: "MAYBE", whatWorked: "", whatToImprove: "" };

/** What the person said when they left. HR only; shown on the profile of someone whose exit has been recorded. */
export default function ExitInterviewSection({ employeeId, admin, left }) {
  const { show } = useToast();
  const [f, setF] = useState(blank);
  const [saved, setSaved] = useState(false);
  const [state, setState] = useState("loading");   // loading | ok | error: the form can only be saved once we know what is already recorded
  const load = useCallback(async () => {
    setF(blank); setSaved(false); setState("loading");
    try {
      const r = await getExitInterview(employeeId);
      if (r && r.id) { setF({ ...blank, ...r, whatWorked: r.whatWorked || "", whatToImprove: r.whatToImprove || "" }); setSaved(true); }
      setState("ok");
    } catch { setState("error"); }
  }, [employeeId]);
  useEffect(() => { if (admin && left) load(); }, [admin, left, load]);
  if (!admin || !left) return null;
  if (state === "error") return <section aria-label="Exit interview"><h3>Exit interview</h3><p role="alert">Couldn't load the exit interview, so it can't be edited safely.</p><button className="btn" type="button" onClick={load}>Retry</button></section>;
  async function save(e) {
    e.preventDefault();
    try { await saveExitInterview(employeeId, f); setSaved(true); show("Exit interview saved.", "success"); } catch (x) { show(errText(x, "Couldn't save the exit interview."), "error"); }
  }
  const set = (k) => (e) => setF({ ...f, [k]: e.target.value });
  return (
    <section aria-label="Exit interview">
      <h3>Exit interview</h3>
      <p className="muted">Only HR sees this. {saved ? "Saving again replaces what is recorded." : "Nothing is recorded yet."}</p>
      <form className="crm-panel acc-form-grid" onSubmit={save}>
        <label>Interview date<input type="date" required value={f.conductedOn} onChange={set("conductedOn")} /></label>
        <label>Main reason for leaving<select value={f.primaryReason} onChange={set("primaryReason")}>{REASONS.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
        <label>Would recommend us<select value={f.wouldRecommend} onChange={set("wouldRecommend")}>{YMN.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
        <label>Would return<select value={f.wouldReturn} onChange={set("wouldReturn")}>{YMN.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
        <label>What worked well<textarea rows={3} maxLength={3000} value={f.whatWorked} onChange={set("whatWorked")} /></label>
        <label>What we could improve<textarea rows={3} maxLength={3000} value={f.whatToImprove} onChange={set("whatToImprove")} /></label>
        <button className="btn" type="submit" disabled={state !== "ok"}>Save exit interview</button>
      </form>
    </section>
  );
}
