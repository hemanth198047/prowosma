import { useCallback, useEffect, useState } from "react";
import { getShiftRotations, getShifts, saveShiftRotation } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

const EMPTY = { name: "", anchorDate: "", stepDays: "7", shiftIds: [] };

/** Repeating rosters: shifts that follow each other, each for a number of days, counted from a start date. HR administrators only. */
export default function RotationsSection() {
  const { show } = useToast();
  const [rows, setRows] = useState(null);
  const [shifts, setShifts] = useState([]);
  const [f, setF] = useState(EMPTY);
  const [pick, setPick] = useState("");
  const load = useCallback(() => { Promise.all([getShiftRotations(), getShifts()]).then(([r, s]) => { setRows(r); setShifts(s.filter((x) => x.active)); }).catch(() => setRows(false)); }, []);
  useEffect(() => { load(); }, [load]);
  if (rows === false) return <p role="alert">Couldn't load the rotations.</p>;
  if (!rows) return null;
  const name = (id) => shifts.find((s) => s.id === id)?.name || "?";
  async function save(e) {
    e.preventDefault();
    try { await saveShiftRotation(null, { ...f, stepDays: Number(f.stepDays) }); show("Rotation saved.", "success"); setF(EMPTY); load(); } catch (x) { show(errText(x, "Couldn't save the rotation."), "error"); }
  }
  return (
    <section aria-label="Rotations">
      <h3>Rotations</h3>
      {rows.length > 0 && <ul>{rows.map((r) => <li key={r.id}>{r.name}: {r.steps.join(" then ")}, {r.stepDays} day{r.stepDays === 1 ? "" : "s"} each, from {r.anchorDate}{r.active ? "" : " (inactive)"}</li>)}</ul>}
      <form className="crm-panel acc-form-grid" aria-label="New rotation" onSubmit={save}>
        <label>Name<input required maxLength={60} value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></label>
        <label>Pattern starts on<input type="date" required value={f.anchorDate} onChange={(e) => setF({ ...f, anchorDate: e.target.value })} /></label>
        <label>Days per step<input inputMode="numeric" required value={f.stepDays} onChange={(e) => setF({ ...f, stepDays: e.target.value })} /></label>
        <div>
          <select aria-label="Add a step" value={pick} onChange={(e) => setPick(e.target.value)}><option value="">Choose a shift…</option>{shifts.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</select>
          <button className="btn" type="button" disabled={!pick || f.shiftIds.length >= 12} onClick={() => { setF({ ...f, shiftIds: [...f.shiftIds, pick] }); setPick(""); }}>Add step</button>
          {f.shiftIds.length > 0 && <p>{f.shiftIds.map(name).join(" then ")} <button className="btn" type="button" onClick={() => setF({ ...f, shiftIds: f.shiftIds.slice(0, -1) })}>Remove last step</button></p>}
        </div>
        <button className="btn" type="submit" disabled={f.shiftIds.length < 2}>Save rotation</button>
      </form>
    </section>
  );
}
