import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import { cdDeclineSign, cdSign, cdSignView } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

/** The page a signer opens from their link. No account. The text shown is exactly the text that is fingerprinted. */
export default function ContractSignPage() {
  const { token } = useParams();
  const [d, setD] = useState(null);
  const [error, setError] = useState("");
  const [name, setName] = useState("");
  const [initials, setInitials] = useState("");
  const [agree, setAgree] = useState(false);
  const [declining, setDeclining] = useState(false);
  const [reason, setReason] = useState("");
  const [done, setDone] = useState(null);
  const [busy, setBusy] = useState(false);
  useEffect(() => { cdSignView(token).then(setD).catch((e) => setError(apiErrorMessage(e, "This link can't be opened."))); }, [token]);
  const shell = (c) => <main style={{ maxWidth: 780, margin: "2rem auto", padding: "0 1rem" }}>{c}</main>;
  const act = async (fn, outcome) => { setBusy(true); setError(""); try { const r = await fn(); setDone(outcome === "signed" && !r.complete ? "partial" : outcome); } catch (e) { setError(apiErrorMessage(e, "That didn't go through.")); } finally { setBusy(false); } };
  if (done) return shell(<><h1>{done === "declined" ? "Your reply has been sent" : "Thank you, you've signed"}</h1><p>{done === "partial" ? "The sender will collect the remaining signatures." : done === "signed" ? "All signatures are in." : "We've recorded that you declined."}</p></>);
  if (!d) return shell(error ? <div role="alert"><h1>This link can't be used</h1><p>{error}</p></div> : <p role="status">Loading…</p>);
  return shell(
    <>
      <h1>{d.title}</h1>
      <p className="crm-muted">{d.number} · {d.signed} of {d.of} signed · signing as {d.signerName}</p>
      <pre style={{ whiteSpace: "pre-wrap", fontFamily: "inherit", border: "1px solid #ccc", padding: 16, maxHeight: "50vh", overflow: "auto" }} tabIndex={0} aria-label="Contract text">{d.body}</pre>
      <p className="crm-muted">Fingerprint of this text: <code>{d.documentHash}</code></p>
      {!d.yourTurn && <p role="status">Others need to sign before you. You can read the contract now and come back later.</p>}
      {!declining ? (
        <form onSubmit={(e) => { e.preventDefault(); act(() => cdSign(token, { name: name.trim(), initials: initials.trim(), agree }), "signed"); }} style={{ display: "grid", gap: 10 }}>
          <label>Type your full name<input value={name} onChange={(e) => setName(e.target.value)} required /></label>
          {d.requireInitials && <label>Your initials<input value={initials} maxLength={8} onChange={(e) => setInitials(e.target.value)} required /></label>}
          <label><input type="checkbox" checked={agree} onChange={(e) => setAgree(e.target.checked)} /> I have read this contract and agree to sign it.</label>
          <p className="crm-muted">{d.assuranceNote}</p>
          <div><button type="submit" className="btn-primary" disabled={busy || !agree || name.trim().length < 2 || !d.yourTurn}>Sign</button>{" "}<button type="button" className="btn-secondary" onClick={() => setDeclining(true)}>I want to decline</button></div>
        </form>
      ) : (
        <form onSubmit={(e) => { e.preventDefault(); act(() => cdDeclineSign(token, reason.trim()), "declined"); }} style={{ display: "grid", gap: 10 }}>
          <label>Why are you declining?<textarea rows={3} value={reason} onChange={(e) => setReason(e.target.value)} required /></label>
          <div><button type="submit" className="btn-primary" disabled={busy || !reason.trim()}>Decline</button>{" "}<button type="button" className="btn-secondary" onClick={() => setDeclining(false)}>Back</button></div>
        </form>
      )}
      {error && <p role="alert">{error}</p>}
    </>
  );
}
