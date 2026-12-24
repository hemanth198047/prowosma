import { useEffect, useState } from "react";
import { getQuoteSettings, setQuoteSettings } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

/** Where a second, different approver is required. Blank means one approval is always enough. Quotes already waiting keep what they were submitted with. */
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
      {!canConfigure && <p className="crm-muted">Only a CRM administrator can change this.</p>}
    </section>
  );
}
