import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import { getLeadForm, submitLeadForm } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

/** A public lead-capture form. Reads utm_* from the address so the lead remembers where it came from. */
export default function LeadFormPage() {
  const { key } = useParams();
  const [form, setForm] = useState(null);
  const [f, setF] = useState({ firstName: "", lastName: "", email: "", phone: "", company: "", message: "", consent: false, website: "" });
  const [error, setError] = useState("");
  const [done, setDone] = useState(false);
  const [busy, setBusy] = useState(false);
  useEffect(() => { getLeadForm(key).then(setForm).catch((e) => setError(apiErrorMessage(e, "This form isn't available."))); }, [key]);
  const set = (k) => (e) => setF({ ...f, [k]: e.target.value });
  const shell = (c) => <main style={{ maxWidth: 560, margin: "2rem auto", padding: "0 1rem" }}>{c}</main>;
  if (!form) return shell(error ? <div role="alert"><h1>This form isn't available</h1><p>{error}</p></div> : <p role="status">Loading…</p>);
  if (done) return shell(<><h1>Thank you</h1><p>We've received your details.</p></>);
  const submit = async (e) => {
    e.preventDefault(); setBusy(true); setError("");
    const q = new URLSearchParams(window.location.search); const utm = {};
    ["source", "medium", "campaign", "term", "content"].forEach((k) => { const v = q.get(`utm_${k}`); if (v) utm[`utm_${k}`] = v; });
    try { await submitLeadForm(key, { ...f, ...utm }); setDone(true); } catch (x) { setError(apiErrorMessage(x, "That didn't go through.")); } finally { setBusy(false); }
  };
  return shell(
    <form onSubmit={submit} style={{ display: "grid", gap: 12 }}>
      <h1>{form.pageHeadline || form.name}</h1>
      {form.pageBody && form.pageBody.split(/\n\s*\n/).map((para, i) => <p key={i} style={{ whiteSpace: "pre-line" }}>{para}</p>)}
      <label>First name<input value={f.firstName} maxLength={100} onChange={set("firstName")} /></label>
      <label>Last name<input value={f.lastName} maxLength={100} onChange={set("lastName")} /></label>
      <label>Email<input type="email" required value={f.email} onChange={set("email")} /></label>
      <label>Phone<input value={f.phone} maxLength={40} onChange={set("phone")} /></label>
      <label>Company<input value={f.company} maxLength={160} onChange={set("company")} /></label>
      <label>Message<textarea rows={4} maxLength={2000} value={f.message} onChange={set("message")} /></label>
      <input aria-hidden="true" tabIndex={-1} autoComplete="off" name="website" value={f.website} onChange={set("website")} style={{ position: "absolute", left: "-9999px" }} />
      <label><input type="checkbox" checked={f.consent} onChange={(e) => setF({ ...f, consent: e.target.checked })} /> {form.consentText}{form.requireConsent ? "" : " (optional)"}</label>
      {error && <p role="alert">{error}</p>}
      <button type="submit" className="btn-primary" disabled={busy || (form.requireConsent && !f.consent)}>{busy ? "Sending…" : form.buttonText || "Send"}</button>
    </form>
  );
}
