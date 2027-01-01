import { useState } from "react";
import { quoteProviderRequest, quoteProviderSync } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

/** Asks the TEST signature provider to sign a sent quote and checks the result. The TEST provider is a stand-in: nothing is sent and the result is not legally certified. */
export default function QuoteProviderSign({ quoteId = "", onDecided = () => {} }) {
  const [f, setF] = useState({ name: "", email: "" });
  const [rec, setRec] = useState(null);
  const [error, setError] = useState("");
  const go = async (fn) => { setError(""); try { return await fn(); } catch (e) { setError(apiErrorMessage(e, "That didn't work.")); return null; } };
  return (
    <section aria-label="Signature provider">
      <h4>Sign through a provider</h4>
      <p className="crm-muted">Only a TEST stand-in is available. It sends nothing, and its result is not a certified signature.</p>
      <form style={{ display: "flex", gap: 8, flexWrap: "wrap" }} onSubmit={async (e) => { e.preventDefault(); const r = await go(() => quoteProviderRequest(quoteId, { provider: "TEST", ...f })); if (r) setRec(r); }}>
        <input aria-label="Signer name" placeholder="Signer's full name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} />
        <input aria-label="Signer e-mail" type="email" placeholder="Signer's e-mail" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} />
        <button className="btn-secondary" disabled={!f.name.trim() || !f.email.trim()}>Request</button>
      </form>
      {rec && <p role="status">Requested ({rec.provider}, reference {rec.reference}). <button type="button" className="btn-secondary" onClick={async () => { const r = await go(() => quoteProviderSync(quoteId)); if (r) { setRec(r); onDecided(); } }}>Check the result</button> Status: {rec.status}</p>}
      {error && <p role="alert">{error}</p>}
    </section>
  );
}
