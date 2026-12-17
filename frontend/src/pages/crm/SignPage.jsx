import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import { getSignView, signAccept, signDecline } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";
import { money } from "./crmConfig";

/** The page a customer opens from an acceptance link. No account and no CRM data beyond the quote itself. */
export default function SignPage() {
  const { token } = useParams();
  const [q, setQ] = useState(null);
  const [error, setError] = useState("");
  const [name, setName] = useState("");
  const [agree, setAgree] = useState(false);
  const [declining, setDeclining] = useState(false);
  const [reason, setReason] = useState("");
  const [done, setDone] = useState(null);
  const [busy, setBusy] = useState(false);
  useEffect(() => { getSignView(token).then(setQ).catch((e) => setError(apiErrorMessage(e, "This link can't be opened."))); }, [token]);

  const act = async (fn, outcome) => {
    setBusy(true); setError("");
    try { await fn(); setDone(outcome); } catch (e) { setError(apiErrorMessage(e, "That didn't go through.")); } finally { setBusy(false); }
  };
  const shell = (children) => <main className="crm-sign" style={{ maxWidth: 720, margin: "2rem auto", padding: "0 1rem" }}>{children}</main>;
  if (done) return shell(<><h1>{done === "accepted" ? "Thank you, the quote is accepted" : "Your reply has been sent"}</h1><p>{done === "accepted" ? "We've recorded your acceptance and the sender has been told." : "We've recorded that you declined. The sender can follow up with you."}</p></>);
  if (error && !q) return shell(<><h1>This link can't be used</h1><p role="alert">{error}</p></>);
  if (!q) return shell(<p role="status">Loading…</p>);
  return shell(
    <>
      <h1>Quote {q.number}{q.company ? ` for ${q.company}` : ""}</h1>
      {q.title && <p>{q.title}</p>}
      <table className="crm-table" aria-label="Quote lines">
        <thead><tr><th scope="col">Item</th><th scope="col">Qty</th><th scope="col">Price</th><th scope="col">Discount %</th><th scope="col">Amount</th></tr></thead>
        <tbody>{q.lines.map((l, i) => <tr key={i}><td>{l.description}</td><td>{l.quantity}</td><td>{money(l.unitPrice, q.currency)}</td><td>{l.discountPct}</td><td>{money(l.amount, q.currency)}</td></tr>)}</tbody>
        <tfoot>
          <tr><td colSpan={4}>Subtotal</td><td>{money(q.subtotal, q.currency)}</td></tr>
          <tr><td colSpan={4}>Tax</td><td>{money(q.tax, q.currency)}</td></tr>
          <tr><th colSpan={4} scope="row">Total</th><th>{money(q.total, q.currency)}</th></tr>
        </tfoot>
      </table>
      {q.validUntil && <p>Valid until {q.validUntil}.</p>}
      {q.terms && <p>{q.terms}</p>}
      {!declining ? (
        <form aria-label="Accept quote" onSubmit={(e) => { e.preventDefault(); act(() => signAccept(token, name.trim(), agree), "accepted"); }}>
          <label className="crm-field"><span>Your full name</span><input value={name} onChange={(e) => setName(e.target.value)} required /></label>
          <label><input type="checkbox" checked={agree} onChange={(e) => setAgree(e.target.checked)} /> I accept this quote on behalf of {q.company || "my company"}.</label>
          <p className="crm-muted">We record your name, the time, your network address and a fingerprint of this quote. This is a simple acceptance, not a certified electronic signature.</p>
          <button type="submit" className="btn-primary" disabled={busy || !agree || name.trim().length < 2}>Accept quote</button>{" "}
          <button type="button" className="btn-secondary" onClick={() => setDeclining(true)}>I want to decline</button>
        </form>
      ) : (
        <form aria-label="Decline quote" onSubmit={(e) => { e.preventDefault(); act(() => signDecline(token, name.trim(), reason.trim()), "declined"); }}>
          <label className="crm-field"><span>Your name</span><input value={name} onChange={(e) => setName(e.target.value)} /></label>
          <label className="crm-field"><span>Why are you declining?</span><textarea rows={3} value={reason} onChange={(e) => setReason(e.target.value)} required /></label>
          <button type="submit" className="btn-primary" disabled={busy || !reason.trim()}>Decline quote</button>{" "}
          <button type="button" className="btn-secondary" onClick={() => setDeclining(false)}>Back</button>
        </form>
      )}
      {error && <p role="alert" className="crm-error">{error}</p>}
    </>
  );
}
