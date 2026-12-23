import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import { getCsat, answerCsat } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

/** The customer's rating page, opened from a link the agent passes on. No account. */
export default function CsatPage() {
  const { token } = useParams();
  const [t, setT] = useState(null);
  const [error, setError] = useState("");
  const [score, setScore] = useState(0);
  const [nps, setNps] = useState("");
  const [comment, setComment] = useState("");
  const [done, setDone] = useState(false);
  const [busy, setBusy] = useState(false);
  useEffect(() => { getCsat(token).then(setT).catch((e) => setError(apiErrorMessage(e, "This link can't be opened."))); }, [token]);
  const shell = (c) => <main style={{ maxWidth: 560, margin: "2rem auto", padding: "0 1rem" }}>{c}</main>;
  if (error && !t) return shell(<div role="alert"><h1>This link can't be opened</h1><p>{error}</p></div>);
  if (!t) return shell(<p role="status">Loading…</p>);
  if (done || t.answered) return shell(<><h1>Thank you</h1><p>Your feedback on {t.number} has been recorded.</p></>);
  const submit = async (e) => {
    e.preventDefault(); setBusy(true); setError("");
    try { await answerCsat(token, { score, nps: nps === "" ? undefined : nps, comment }); setDone(true); }
    catch (x) { setError(apiErrorMessage(x, "That didn't go through.")); } finally { setBusy(false); }
  };
  return shell(
    <form onSubmit={submit} style={{ display: "grid", gap: 14 }}>
      <h1>How did we do?</h1>
      <p>Ticket {t.number}: {t.subject}</p>
      <fieldset><legend>How satisfied are you with the help you got?</legend>
        {[1, 2, 3, 4, 5].map((n) => <label key={n} style={{ marginRight: 12 }}><input type="radio" name="score" checked={score === n} onChange={() => setScore(n)} /> {n}</label>)}
        <div className="crm-muted">1 is very unhappy, 5 is very happy</div>
      </fieldset>
      <label>How likely are you to recommend us, from 0 to 10? (optional)
        <select value={nps} onChange={(e) => setNps(e.target.value)}><option value="">Skip</option>{Array.from({ length: 11 }, (_, i) => <option key={i} value={i}>{i}</option>)}</select>
      </label>
      <label>Anything else? (optional)<textarea rows={3} maxLength={1000} value={comment} onChange={(e) => setComment(e.target.value)} /></label>
      {error && <p role="alert">{error}</p>}
      <button type="submit" className="btn-primary" disabled={!score || busy}>Send feedback</button>
    </form>
  );
}
