import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import { getApprovalLink, decideApprovalLink } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

/** Deciding an approval from the e-mailed link. No account: the one-time link is the credential. Opening the page decides nothing; only the buttons do. */
export default function ApprovalLinkPage() {
  const { token } = useParams();
  const [a, setA] = useState(null);
  const [error, setError] = useState("");
  const [comment, setComment] = useState("");
  const [result, setResult] = useState("");
  const [busy, setBusy] = useState(false);
  useEffect(() => { getApprovalLink(token).then(setA).catch((e) => setError(apiErrorMessage(e, "This link can't be opened."))); }, [token]);
  const shell = (c) => <main style={{ maxWidth: 560, margin: "2rem auto", padding: "0 1rem" }}>{c}</main>;
  if (error && !a) return shell(<div role="alert"><h1>This link can't be opened</h1><p>It may have been used already, replaced by a newer one, or expired. Open Prowosma CRM, Automation, Approvals to decide there.</p></div>);
  if (!a) return shell(<p role="status">Loading…</p>);
  if (result) return shell(<><h1>{result === "APPROVE" ? "Approved" : "Rejected"}</h1><p>Your decision on "{a.title}" has been recorded. You can close this page.</p></>);
  const decide = async (decision) => {
    setBusy(true); setError("");
    try { await decideApprovalLink(token, decision, comment.trim()); setResult(decision); }
    catch (x) { setError(apiErrorMessage(x, "That didn't go through.")); } finally { setBusy(false); }
  };
  return shell(
    <section style={{ display: "grid", gap: 14 }} aria-label="Approval">
      <h1>{a.title}</h1>
      {a.record && <p>{(a.recordType || "").toLowerCase()}: {a.record}</p>}
      <p>Step {a.step} of {a.of}. You are deciding as {a.approver}.</p>
      <label>Comment (optional)<textarea rows={3} maxLength={500} value={comment} onChange={(e) => setComment(e.target.value)} /></label>
      {error && <p role="alert" className="crm-error">{error}</p>}
      <div><button type="button" className="btn-primary" disabled={busy} onClick={() => decide("APPROVE")}>Approve</button>{" "}<button type="button" className="btn-secondary" disabled={busy} onClick={() => decide("REJECT")}>Reject</button></div>
    </section>
  );
}
