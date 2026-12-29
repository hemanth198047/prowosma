import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import { applyPublic, getPublicJobs } from "../../api/recruiting";

const msg = (e, fallback) => e?.response?.data?.message || fallback;

/** The public careers page: open jobs, and a form to apply. No account; the key in the link is the only credential. */
export default function CareersPage() {
  const { key } = useParams();
  const [page, setPage] = useState(null);
  const [open, setOpen] = useState(null);
  const [f, setF] = useState({ firstName: "", lastName: "", email: "", phone: "", note: "", consent: false, website: "" });
  const [error, setError] = useState("");
  const [done, setDone] = useState(false);
  const [busy, setBusy] = useState(false);
  useEffect(() => { getPublicJobs(key).then(setPage).catch(() => setPage(false)); }, [key]);
  const shell = (c) => <main style={{ maxWidth: 680, margin: "2rem auto", padding: "0 1rem" }}>{c}</main>;
  if (page === false) return shell(<><h1>Careers</h1><p role="alert">This careers page isn't available.</p></>);
  if (!page) return shell(<p role="status">Loading…</p>);
  const jobs = Array.isArray(page.jobs) ? page.jobs : [];
  if (done) return shell(<><h1>Thank you</h1><p>We've received your application. A person will look at it.</p></>);
  const submit = async (e) => {
    e.preventDefault(); setBusy(true); setError("");
    try { await applyPublic(key, open.id, { ...f, consent: f.consent ? "true" : "false" }); setDone(true); }
    catch (x) { setError(msg(x, "That didn't go through. Please try again.")); } finally { setBusy(false); }
  };
  const set = (k) => (e) => setF({ ...f, [k]: e.target.value });
  if (open) return shell(
    <form onSubmit={submit} style={{ display: "grid", gap: 12 }} aria-label={`Apply for ${open.title}`}>
      <h1>Apply: {open.title}</h1>
      <label>First name<input required maxLength={80} value={f.firstName} onChange={set("firstName")} /></label>
      <label>Last name<input required maxLength={80} value={f.lastName} onChange={set("lastName")} /></label>
      <label>Email<input type="email" required value={f.email} onChange={set("email")} /></label>
      <label>Phone (optional)<input maxLength={30} value={f.phone} onChange={set("phone")} /></label>
      <label>Anything you'd like us to know (optional)<textarea rows={5} maxLength={2000} value={f.note} onChange={set("note")} /></label>
      <input aria-hidden="true" tabIndex={-1} autoComplete="off" name="website" value={f.website} onChange={set("website")} style={{ position: "absolute", left: "-9999px" }} />
      <label><input type="checkbox" checked={f.consent} onChange={(e) => setF({ ...f, consent: e.target.checked })} /> I agree that {page.companyName || "the company"} may keep my details to consider my application.</label>
      {error && <p role="alert">{error}</p>}
      <div><button type="submit" className="btn-primary" disabled={busy || !f.consent}>{busy ? "Sending…" : "Apply"}</button>{" "}<button type="button" className="btn" onClick={() => setOpen(null)}>Back to jobs</button></div>
    </form>
  );
  return shell(
    <>
      <h1>Careers{page.companyName ? ` at ${page.companyName}` : ""}</h1>
      {page.intro && <p>{page.intro}</p>}
      {jobs.length === 0 ? <p>There are no open jobs right now.</p> : jobs.map((j) => (
        <article key={j.id} style={{ borderTop: "1px solid #ddd", padding: "1rem 0" }}>
          <h2>{j.title}</h2>
          <p className="muted">{[j.location, String(j.employmentType || "").replace("_", " ").toLowerCase()].filter(Boolean).join(" · ")}</p>
          <p style={{ whiteSpace: "pre-wrap" }}>{j.description}</p>
          <button type="button" className="btn-primary" onClick={() => setOpen(j)}>Apply for {j.title}</button>
        </article>))}
    </>
  );
}
