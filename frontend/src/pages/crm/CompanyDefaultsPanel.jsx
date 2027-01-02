import { useEffect, useState } from "react";
import { applyCompanyDefaults, getCompanyDefaults, saveCompanyDefaults } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

const KINDS = [["payments", "Payments", ["TEST", "STRIPE"]], ["esign", "E-signature", ["BUILT_IN", "TEST"]], ["messaging", "Messaging", ["WHATSAPP", "SMS", "EMAIL"]], ["cardMachine", "Card machine", ["TEST"]]];

/** Company starter settings: reminder gap and provider choices. Choices are only recorded, no provider is connected. */
export default function CompanyDefaultsPanel({ canConfigure = false }) {
  const [d, setD] = useState(null);
  const [gap, setGap] = useState("72");
  const [prov, setProv] = useState({});
  const [msg, setMsg] = useState("");
  const [error, setError] = useState("");
  const load = (r) => { setD(r); setGap(String(r?.reminderGapHours ?? 72)); setProv(r?.providers && typeof r.providers === "object" ? r.providers : {}); };
  useEffect(() => { getCompanyDefaults().then(load).catch(() => {}); }, []);
  const run = async (fn, ok) => { setMsg(""); setError(""); try { const r = await fn(); load(r); setMsg(typeof ok === "function" ? ok(r) : ok); } catch (e) { setError(apiErrorMessage(e, "That could not be saved.")); } };
  const save = (e) => { e.preventDefault(); run(() => saveCompanyDefaults({ reminderGapHours: Number(gap), providers: prov }), "Saved."); };
  const apply = () => run(applyCompanyDefaults, (r) => `Applied: ${(Array.isArray(r.applied) && r.applied.length ? r.applied : ["nothing new"]).join(", ")}. Anything already set was kept.`);
  return (
    <form onSubmit={save} aria-label="Company settings">
      <h4>Company settings</h4>
      <p className="crm-muted">{d?.providerNote || "Provider choices are only recorded. None is connected."}</p>
      <label>Hours between signing reminders <input inputMode="numeric" disabled={!canConfigure} value={gap} onChange={(e) => setGap(e.target.value)} /></label>
      {KINDS.map(([k, label, opts]) => (
        <label key={k}>{label} <select disabled={!canConfigure} value={prov[k] || ""} onChange={(e) => setProv({ ...prov, [k]: e.target.value })}><option value="">Not chosen</option>{opts.map((o) => <option key={o} value={o}>{o}</option>)}</select></label>
      ))}
      {error && <p role="alert">{error}</p>}
      {msg && <p role="status">{msg}</p>}
      {canConfigure && <><button type="submit">Save company settings</button>{" "}<button type="button" className="btn-secondary" onClick={apply}>Apply starter settings</button></>}
      <p className="crm-muted">Starter settings fill the e-mail footer, support chat hours (Mon-Fri 9:00-18:00, India), the reminder gap and the provider choices, only where nothing is set yet.</p>
    </form>
  );
}
