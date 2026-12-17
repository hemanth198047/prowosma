import { useEffect, useState } from "react";
import { getCustomFields } from "../../api/crm";

/** The workspace's custom field definitions for one kind of record ("COMPANY", "CONTACT", "LEAD", "DEAL"). Empty while loading or when there are none. */
export function useCustomFields(type) {
  const [defs, setDefs] = useState([]);
  useEffect(() => {
    let live = true;
    if (!["COMPANY", "CONTACT", "LEAD", "DEAL"].includes(type)) return undefined;
    Promise.resolve(getCustomFields()).then((all) => live && setDefs(all?.[type] || [])).catch(() => live && setDefs([]));
    return () => { live = false; };
  }, [type]);
  return defs;
}

/** Inputs for the definitions. Values are kept as typed; {@link cleanCustom} turns them into what the API expects. */
export function CustomFieldInputs({ defs, values, onChange }) {
  if (!defs?.length) return null;
  const set = (k, v) => onChange({ ...values, [k]: v });
  return (
    <fieldset className="crm-custom">
      <legend>Custom fields</legend>
      {defs.map((d) => (
        <label key={d.key} className="crm-field">
          <span>{d.label}{d.required ? " *" : ""}</span>
          {d.type === "SELECT" ? (
            <select value={values[d.key] ?? ""} onChange={(e) => set(d.key, e.target.value)} required={d.required}><option value="">—</option>{d.options.map((o) => <option key={o} value={o}>{o}</option>)}</select>
          ) : d.type === "BOOLEAN" ? (
            <select value={values[d.key] === undefined ? "" : String(values[d.key])} onChange={(e) => set(d.key, e.target.value === "" ? "" : e.target.value === "true")} required={d.required}><option value="">—</option><option value="true">Yes</option><option value="false">No</option></select>
          ) : (
            <input type={d.type === "NUMBER" ? "number" : d.type === "DATE" ? "date" : "text"} value={values[d.key] ?? ""} onChange={(e) => set(d.key, e.target.value)} required={d.required} />
          )}
        </label>
      ))}
    </fieldset>
  );
}

/** Drops blanks and converts numbers, so the server sees real types. */
export function cleanCustom(defs, values) {
  const out = {};
  for (const d of defs || []) {
    const v = values?.[d.key];
    if (v === undefined || v === "" || v === null) continue;
    out[d.key] = d.type === "NUMBER" ? Number(v) : v;
  }
  return out;
}
