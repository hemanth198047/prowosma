import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import { doUnsub, getUnsub } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

/** The page behind an unsubscribe link. Nothing happens until the button is pressed, so a mail scanner opening the link can't unsubscribe anyone. */
export default function UnsubscribePage() {
  const { token } = useParams();
  const [v, setV] = useState(null);
  const [error, setError] = useState("");
  const [done, setDone] = useState(false);
  useEffect(() => { getUnsub(token).then(setV).catch((e) => setError(apiErrorMessage(e, "This link can't be opened."))); }, [token]);
  const shell = (c) => <main style={{ maxWidth: 520, margin: "2rem auto", padding: "0 1rem" }}>{c}</main>;
  if (!v) return shell(error ? <div role="alert"><h1>This link can't be opened</h1><p>{error}</p></div> : <p role="status">Loading…</p>);
  if (done || v.already) return shell(<><h1>You're unsubscribed</h1><p>{v.address} won't receive marketing messages from us.</p></>);
  return shell(<>
    <h1>Unsubscribe</h1>
    <p>Stop marketing messages to {v.address}?</p>
    {error && <p role="alert">{error}</p>}
    <button type="button" className="btn-primary" onClick={async () => { try { await doUnsub(token); setDone(true); } catch (e) { setError(apiErrorMessage(e, "That didn't go through.")); } }}>Unsubscribe</button>
  </>);
}
