import { useCallback, useEffect, useState } from "react";
import { deleteEmployeeDocument, downloadEmployeeDocument, getEmployeeDocuments, setDocumentExpiry, uploadEmployeeDocument } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const CATEGORIES = [["CONTRACT", "Contract"], ["OFFER_LETTER", "Offer letter"], ["ID_PROOF", "ID proof"], ["CERTIFICATE", "Certificate"], ["OTHER", "Other"]];
const label = (c) => CATEGORIES.find(([v]) => v === c)?.[1] || c;
const size = (n) => (n >= 1048576 ? `${(n / 1048576).toFixed(1)} MB` : `${Math.max(1, Math.round(n / 1024))} KB`);

/** Documents on a profile. Only HR and the employee reach this endpoint; for anyone else the server answers 404 and nothing is shown. */
export default function DocumentsSection({ employeeId, admin }) {
  const { show } = useToast();
  const [docs, setDocs] = useState(null);
  const [category, setCategory] = useState("CONTRACT");
  const [file, setFile] = useState(null);
  const [title, setTitle] = useState("");
  const [expires, setExpires] = useState("");
  const [busy, setBusy] = useState(false);
  const load = useCallback(async () => { try { setDocs(await getEmployeeDocuments(employeeId)); } catch { setDocs(null); } }, [employeeId]);
  useEffect(() => { load(); }, [load]);

  async function upload(e) {
    e.preventDefault(); if (!file) return; setBusy(true);
    try { await uploadEmployeeDocument(employeeId, file, category, title, expires); setFile(null); setTitle(""); setExpires(""); e.target.reset(); show("Document uploaded.", "success"); load(); }
    catch (err) { show(errText(err, "Couldn't upload this file."), "error"); } finally { setBusy(false); }
  }
  async function open(d) {
    try {
      const blob = await downloadEmployeeDocument(d.id);
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a"); a.href = url; a.download = d.fileName; document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (err) { show(errText(err, "Couldn't download this file."), "error"); }
  }
  async function changeExpiry(d) {
    const next = window.prompt("Expiry date (year-month-day). Leave empty to clear it.", d.expiresOn || "");
    if (next === null) return;
    try { await setDocumentExpiry(d.id, next.trim()); show("Expiry date saved.", "success"); load(); } catch (err) { show(errText(err, "Couldn't save the expiry date."), "error"); }
  }
  async function remove(d) {
    try { await deleteEmployeeDocument(d.id); show("Document removed.", "success"); load(); } catch (err) { show(errText(err, "Couldn't remove this document."), "error"); }
  }
  if (docs === null || (docs.length === 0 && !admin)) return null;
  return (
    <section aria-label="Documents">
      <h3>Documents</h3>
      <p className="muted">Only HR and {admin ? "this person" : "you"} can see these.</p>
      {admin && (
        <form className="crm-panel acc-form-grid" onSubmit={upload} aria-label="Upload document">
          <label>File (PDF, Word, text, PNG or JPEG, up to 10 MB)<input type="file" accept=".pdf,.doc,.docx,.txt,.png,.jpg,.jpeg" onChange={(e) => setFile(e.target.files?.[0] || null)} /></label>
          <label>Category<select value={category} onChange={(e) => setCategory(e.target.value)}>{CATEGORIES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
          <label>Title (optional)<input value={title} onChange={(e) => setTitle(e.target.value)} /></label>
          <label>Expires on (optional)<input type="date" value={expires} onChange={(e) => setExpires(e.target.value)} /></label>
          <button className="btn" type="submit" disabled={!file || busy}>Upload</button>
        </form>
      )}
      {docs.length === 0 ? <p className="muted">No documents yet.</p> : (
        <table className="crm-table"><thead><tr><th>Title</th><th>Category</th><th>Size</th><th>Added</th><th>Expires</th><th /></tr></thead>
          <tbody>{docs.map((d) => (
            <tr key={d.id}><td>{d.title}</td><td>{label(d.category)}</td><td>{size(d.size)}</td><td>{(d.uploadedAt || "").slice(0, 10)}</td><td>{d.expiresOn || ""}</td>
              <td><button className="btn" type="button" onClick={() => open(d)}>Download</button>{admin && <> <button className="btn" type="button" onClick={() => changeExpiry(d)}>Set expiry</button> <button className="btn" type="button" onClick={() => remove(d)}>Remove</button></>}</td></tr>))}
          </tbody></table>
      )}
    </section>
  );
}
