import { useEffect, useState } from "react";
import { getSlaTiers, listRecords, saveSlaTiers } from "../../api/crm";
import { useToast } from "../../components/ToastContext";

const PRIORITIES = ["URGENT", "HIGH", "MEDIUM", "LOW"];
const STANDARD = { URGENT: "1 / 4", HIGH: "4 / 24", MEDIUM: "8 / 72", LOW: "24 / 168" };
const errText = (e, fallback) => e?.response?.data?.message || e?.response?.data?.error || fallback;

/** Support tiers: faster (or slower) ticket targets for chosen customer companies. A priority a tier leaves blank keeps the standard target. */
export default function SlaTiersPanel() {
  const { show } = useToast();
  const [d, setD] = useState(null);
  const [companies, setCompanies] = useState([]);
  useEffect(() => {
    getSlaTiers().then((t) => setD({ tiers: Array.isArray(t?.tiers) ? t.tiers : [], assignments: t?.assignments || {} })).catch(() => setD(false));
    listRecords("companies", { size: 200 }).then((r) => setCompanies(Array.isArray(r?.items) ? r.items : Array.isArray(r) ? r : [])).catch(() => setCompanies([]));
  }, []);
  if (d === false) return <section role="alert"><p>Couldn't load support tiers.</p></section>;
  if (!d) return <section role="status">Loading…</section>;
  const setTier = (i, p) => setD({ ...d, tiers: d.tiers.map((t, j) => (j === i ? { ...t, ...p } : t)) });
  const setHours = (i, pr, key, v) => {
    const cur = d.tiers[i].targets || {};
    const next = { ...cur };
    const row = { ...(cur[pr] || {}), [key]: v };
    if (row.responseHours === "" && row.resolutionHours === "") delete next[pr]; else next[pr] = row;
    setTier(i, { targets: next });
  };
  async function save() {
    const tiers = d.tiers.map((t) => ({ name: t.name, targets: Object.fromEntries(Object.entries(t.targets || {}).filter(([, v]) => v && v.responseHours !== "" && v.resolutionHours !== "" && v.responseHours != null).map(([k, v]) => [k, { responseHours: Number(v.responseHours), resolutionHours: Number(v.resolutionHours) }])) }));
    try { const r = await saveSlaTiers({ tiers, assignments: d.assignments }); setD({ tiers: r.tiers || [], assignments: r.assignments || {} }); show("Support tiers saved.", "success"); }
    catch (x) { show(errText(x, "Couldn't save."), "error"); }
  }
  const names = d.tiers.map((t) => t.name).filter(Boolean);
  return (
    <section className="crm-panel" aria-label="Support tiers" style={{ display: "grid", gap: 10 }}>
      <h3>Support tiers</h3>
      <p className="muted">Give chosen customers their own ticket targets (hours to first response / hours to resolve). Standard targets, response / resolution in hours: {PRIORITIES.map((p) => `${p.toLowerCase()} ${STANDARD[p]}`).join(", ")}. Applies to tickets created or re-prioritised from now on.</p>
      {d.tiers.map((t, i) => (
        <fieldset key={i}>
          <legend>Tier {i + 1}</legend>
          <label>Name<input aria-label={`Tier ${i + 1} name`} maxLength={40} value={t.name || ""} onChange={(e) => setTier(i, { name: e.target.value })} /></label>
          {PRIORITIES.map((p) => (
            <div key={p}>{p.toLowerCase()}:{" "}
              <input aria-label={`Tier ${i + 1} ${p} response hours`} type="number" min={1} max={2000} style={{ width: 80 }} value={t.targets?.[p]?.responseHours ?? ""} onChange={(e) => setHours(i, p, "responseHours", e.target.value)} /> respond,{" "}
              <input aria-label={`Tier ${i + 1} ${p} resolution hours`} type="number" min={1} max={2000} style={{ width: 80 }} value={t.targets?.[p]?.resolutionHours ?? ""} onChange={(e) => setHours(i, p, "resolutionHours", e.target.value)} /> resolve
            </div>))}
          <button type="button" className="btn" onClick={() => setD({ tiers: d.tiers.filter((_, j) => j !== i), assignments: Object.fromEntries(Object.entries(d.assignments).filter(([, n]) => n !== t.name)) })}>Remove tier</button>
        </fieldset>))}
      {d.tiers.length < 10 && <button type="button" className="btn" onClick={() => setD({ ...d, tiers: [...d.tiers, { name: "", targets: {} }] })}>Add a tier</button>}
      {names.length > 0 && companies.length > 0 && (
        <fieldset><legend>Which customers are on a tier</legend>
          {companies.map((c) => (
            <label key={c.id} style={{ display: "block" }}>{c.name}{" "}
              <select aria-label={`Tier for ${c.name}`} value={d.assignments[c.id] || ""} onChange={(e) => { const a = { ...d.assignments }; if (e.target.value) a[c.id] = e.target.value; else delete a[c.id]; setD({ ...d, assignments: a }); }}>
                <option value="">Standard</option>{names.map((n) => <option key={n} value={n}>{n}</option>)}
              </select>
            </label>))}
        </fieldset>)}
      <button type="button" className="btn-primary" onClick={save}>Save support tiers</button>
    </section>
  );
}
