import { useEffect, useState } from "react";
import { getHrDepartments, saveLeaveType } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const SCOPES = [["COUNTRY", "Country"], ["LOCATION", "Location or branch"], ["DEPARTMENT", "Department"], ["EMPLOYMENT_TYPE", "Employee category"]];
const TYPES = [["FULL_TIME", "Full time"], ["PART_TIME", "Part time"], ["CONTRACT", "Contract"], ["INTERN", "Intern"]];
const blank = { scope: "COUNTRY", value: "", daysPerYear: "", carryOverMax: "", encashMax: "", encashKeep: "" };
const FIELDS = [["daysPerYear", "Days per year"], ["carryOverMax", "Most days carried over"], ["encashMax", "Most days paid out a year"], ["encashKeep", "Days to keep after a pay-out"]];

/** Different leave amounts for a country, branch, department or employee category. The most specific match wins; anything left empty follows the leave type. */
export default function LeaveOverridesSection({ types, onSaved }) {
  const { show } = useToast();
  const [typeId, setTypeId] = useState("");
  const [deps, setDeps] = useState([]);
  const [f, setF] = useState(blank);
  useEffect(() => { (async () => { try { setDeps((await getHrDepartments()) || []); } catch { setDeps([]); } })(); }, []);
  const type = types.find((t) => t.id === typeId);
  const overrides = type?.overrides ?? [];
  const label = (o) => (o.scope === "DEPARTMENT" ? deps.find((d) => d.id === o.value)?.name : o.scope === "EMPLOYMENT_TYPE" ? TYPES.find(([k]) => k === o.value)?.[1] : null) ?? o.value;
  const save = async (list, ok) => {
    try { await saveLeaveType(typeId, { overrides: list }); show(ok, "success"); onSaved?.(); return true; }
    catch (e) { show(e?.response?.data?.message || "Couldn't save.", "error"); return false; }
  };
  const clean = (o) => ({ scope: o.scope, value: o.value, ...Object.fromEntries(FIELDS.map(([k]) => [k, o[k] === null || o[k] === undefined ? "" : String(o[k])])) });
  return (
    <section aria-label="Leave rules by group">
      <h3>Leave rules by country, branch, department or category</h3>
      <p className="muted">Give part of the workforce different amounts. The most specific match wins (department, then location, then country, then category). Changes apply to balances created from now on, to carry-over runs and to new pay-out requests; existing balances are not changed.</p>
      <label>Leave type<select value={typeId} onChange={(e) => setTypeId(e.target.value)}><option value="">Choose…</option>{types.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}</select></label>
      {type && <>
        {overrides.length === 0 ? <p className="muted">No special rules for {type.name}: everyone follows the type.</p> : (
          <table className="crm-table"><thead><tr><th>Applies to</th><th>Days per year</th><th>Carried over</th><th>Paid out up to</th><th>Keep</th><th /></tr></thead>
            <tbody>{overrides.map((o, i) => (
              <tr key={`${o.scope}:${o.value}`}><td>{SCOPES.find(([k]) => k === o.scope)?.[1]}: {label(o)}</td>
                {["daysPerYear", "carryOverMax", "encashMax", "encashKeep"].map((k) => <td key={k} className="acc-num">{o[k] ?? "same as type"}</td>)}
                <td><button className="btn" type="button" aria-label={`Remove rule for ${label(o)}`} onClick={() => save(overrides.filter((_, j) => j !== i).map(clean), "Rule removed.")}>Remove</button></td></tr>))}
            </tbody></table>)}
        <form className="crm-panel acc-form-grid" aria-label="New leave rule" onSubmit={async (e) => { e.preventDefault(); if (await save([...overrides.map(clean), f], "Rule saved.")) setF(blank); }}>
          <label>Applies to<select value={f.scope} onChange={(e) => setF({ ...blank, ...Object.fromEntries(FIELDS.map(([k]) => [k, f[k]])), scope: e.target.value })}>{SCOPES.map(([k, l]) => <option key={k} value={k}>{l}</option>)}</select></label>
          {f.scope === "DEPARTMENT" ? <label>Department<select required value={f.value} onChange={(e) => setF({ ...f, value: e.target.value })}><option value="">Choose…</option>{deps.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select></label>
            : f.scope === "EMPLOYMENT_TYPE" ? <label>Category<select required value={f.value} onChange={(e) => setF({ ...f, value: e.target.value })}><option value="">Choose…</option>{TYPES.map(([k, l]) => <option key={k} value={k}>{l}</option>)}</select></label>
              : <label>{f.scope === "COUNTRY" ? "Country" : "Location or branch"}<input required maxLength={60} value={f.value} onChange={(e) => setF({ ...f, value: e.target.value })} /></label>}
          {FIELDS.map(([k, l]) => <label key={k}>{l}<input inputMode="decimal" placeholder="same as type" value={f[k]} onChange={(e) => setF({ ...f, [k]: e.target.value })} /></label>)}
          <button className="btn" type="submit">Save rule</button>
        </form>
      </>}
    </section>
  );
}
