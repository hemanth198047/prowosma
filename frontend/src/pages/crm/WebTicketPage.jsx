import { useState } from "react";
import { useParams } from "react-router-dom";
import { submitWebTicket } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

/** The public "contact support" form. Anyone with the link can open a ticket; there is no account and nothing else is visible. */
export default function WebTicketPage() {
  const { key } = useParams();
  const [f, setF] = useState({ name: "", email: "", subject: "", message: "", website: "" });
  const [error, setError] = useState("");
  const [done, setDone] = useState(null);
  const [busy, setBusy] = useState(false);
  const set = (k) => (e) => setF({ ...f, [k]: e.target.value });
  const shell = (c) => <main style={{ maxWidth: 560, margin: "2rem auto", padding: "0 1rem" }}>{c}</main>;
  if (done) return shell(<><h1>We've got your request</h1><p>{done.number ? `Your reference is ${done.number}. ` : ""}We'll reply to {f.email}.</p></>);
  const submit = async (e) => {
    e.preventDefault(); setBusy(true); setError("");
    try { setDone(await submitWebTicket(key, f)); } catch (x) { setError(apiErrorMessage(x, "That didn't go through.")); } finally { setBusy(false); }
  };
  return shell(
    <form onSubmit={submit} style={{ display: "grid", gap: 12 }}>
      <h1>Contact support</h1>
      <label>Your name<input value={f.name} maxLength={120} onChange={set("name")} /></label>
      <label>Email<input type="email" required value={f.email} onChange={set("email")} /></label>
      <label>Subject<input required maxLength={200} value={f.subject} onChange={set("subject")} /></label>
      <label>How can we help?<textarea required rows={6} maxLength={5000} value={f.message} onChange={set("message")} /></label>
      <input aria-hidden="true" tabIndex={-1} autoComplete="off" name="website" value={f.website} onChange={set("website")} style={{ position: "absolute", left: "-9999px" }} />
      {error && <p role="alert">{error}</p>}
      <button type="submit" className="btn-primary" disabled={busy}>{busy ? "Sending…" : "Send"}</button>
    </form>
  );
}
