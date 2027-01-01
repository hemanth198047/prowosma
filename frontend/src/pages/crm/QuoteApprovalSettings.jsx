import { useEffect, useState } from "react";
import { getQuoteSettings, setQuoteChain, setQuoteSettings } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

/** Where a second, different approver is required. Blank means one approval is always enough. Quotes already waiting keep what they were submitted with. */
const mails = (t) => String(t || "").split(/[\s,;]+/).map((x) => x.trim()).filter(Boolean);

/** Named approvers: who gives the first approval, and extra levels (name, discount above which it applies, approvers) in rising order. */
function ApproverChain({ s, canConfigure, onSaved }) {
  const [first, setFirst] = useState((Array.isArray(s.firstApprovers) ? s.firstApprovers : []).join(", "));
  const [levels, setLevels] = useState((Array.isArray(s.levels) ? s.levels : []).map((l) => ({ name: l.name, pct: String(l.fromDiscountPct), who: (Array.isArray(l.approvers) ? l.approvers : []).join(", ") })));
  const [msg, setMsg] = useState("");
  const [error, setError] = useState("");
  const set = (i, k, v) => setLevels((ls) => ls.map((l, j) => (j === i ? { ...l, [k]: v } : l)));
  const save = async (e) => {
    e.preventDefault(); setMsg(""); setError("");
    try {
      const r = await setQuoteChain({ firstApprovers: mails(first), levels: levels.map((l) => ({ name: l.name, fromDiscountPct: l.pct, approvers: mails(l.who) })) });
      onSaved(r); setMsg("Saved. Quotes already waiting keep the approvers they were submitted with.");
    } catch (err) { setError(apiErrorMessage(err, "The approvers could not be saved.")); }
  };
  return (
    <form onSubmit={save} aria-label="Approver chain">
      <h4>Named approvers</h4>
      <p className="crm-muted">Leave empty to let anyone with the approval right approve. Nobody can approve a quote they submitted, and each step needs a different person.</p>
      <label>First approval (e-mail addresses) <input disabled={!canConfigure} value={first} onChange={(e) => setFirst(e.target.value)} placeholder="Anyone with the approval right" /></label>
      {levels.map((l, i) => (
        <fieldset key={i} aria-label={`Level ${i + 1}`}>
          <label>Level name <input disabled={!canConfigure} value={l.name} onChange={(e) => set(i, "name", e.target.value)} /></label>
          <label>Applies above discount (%) <input inputMode="decimal" disabled={!canConfigure} value={l.pct} onChange={(e) => set(i, "pct", e.target.value)} /></label>
          <label>Approvers <input disabled={!canConfigure} value={l.who} onChange={(e) => set(i, "who", e.target.value)} /></label>
          {canConfigure && <button type="button" className="btn-secondary" onClick={() => setLevels((ls) => ls.filter((_, j) => j !== i))}>Remove level</button>}
        </fieldset>
      ))}
      {canConfigure && levels.length < 5 && <button type="button" className="btn-secondary" onClick={() => setLevels((ls) => [...ls, { name: "", pct: "", who: "" }])}>Add level</button>}
      {canConfigure && <button type="submit" className="btn-secondary">Save approvers</button>}
      {msg && <p role="status">{msg}</p>}
      {error && <p role="alert">{error}</p>}
    </form>
  );
}

export default function QuoteApprovalSettings({ canConfigure }) {
  const [s, setS] = useState(null);
  const [value, setValue] = useState("");
  const [msg, setMsg] = useState("");
  const [error, setError] = useState("");
  useEffect(() => { getQuoteSettings().then((r) => { setS(r); setValue(r.secondApprovalDiscountPct == null ? "" : String(r.secondApprovalDiscountPct)); }).catch(() => setError("Couldn't load the approval settings.")); }, []);
  if (error && !s) return <p role="alert">{error}</p>;
  if (!s) return null;
  const save = async (e) => {
    e.preventDefault(); setMsg(""); setError("");
    try { const r = await setQuoteSettings(value.trim() === "" ? null : value.trim()); setS(r); setMsg(r.secondApprovalDiscountPct == null ? "Saved. One approval is enough for every quote." : `Saved. Discounts above ${r.secondApprovalDiscountPct}% need two different approvers.`); }
    catch (err) { setError(apiErrorMessage(err, "The setting could not be saved.")); }
  };
  return (
    <section aria-label="Quote approval settings">
      <h3>Quote approval</h3>
      <p className="crm-muted">Discounts above {s.firstApprovalDiscountPct}% always need a manager's approval. You can also require a second, different approver above a higher discount.</p>
      <form onSubmit={save} aria-label="Second approver">
        <label>Second approver above this discount (%) <input inputMode="decimal" disabled={!canConfigure} placeholder="Not required" value={value} onChange={(e) => setValue(e.target.value)} /></label>
        {canConfigure && <button type="submit" className="btn-secondary">Save</button>}
      </form>
      {msg && <p role="status">{msg}</p>}
      {error && <p role="alert">{error}</p>}
      <ApproverChain s={s} canConfigure={canConfigure} onSaved={setS} />
      {!canConfigure && <p className="crm-muted">Only a CRM administrator can change this.</p>}
    </section>
  );
}
