import { useCallback, useEffect, useRef, useState } from "react";
import { cancelFileApproval, convertFile, downloadFileBackup, fileConversions, fileIndexQueue, fileIndexRun, fileIndexStatus, getFileAudit, getFileApprovals, getFileBackups, getMyFileApprovals, requestFileApproval, respondFileApproval, restoreFileBackup } from "../../api/ops";
import { useToast } from "../ToastContext";
import { saveBlob } from "../../pages/crm/download";
import { apiErrorMessage } from "../../utils/apiError";

const INDEX_TEXT = {
  INDEXED: "Searchable: the words inside this file are searched.",
  PENDING: "Waiting to be read for search.", PROCESSING: "Being read for search now.",
  EMPTY: "No words were found in this file.", UNSUPPORTED: "This kind of file can't be searched inside.",
  OCR_UNAVAILABLE: "This looks like a picture or scan, and text recognition isn't installed on the server.",
  ENCRYPTED: "Password-protected, so it can't be read.", TOO_LARGE: "Too large to read for search.", FAILED: "Reading this file failed.", NOT_INDEXED: "Not read for search yet.",
};
const KIND = { APPROVAL: "Approval", ACCEPTANCE: "Acceptance" };

/** What a person sees about one file beyond the basics: whether it is searchable, conversions, and approvals or acceptances. */
export function FileExtras({ file, me, onChanged }) {
  const { show } = useToast();
  const [targets, setTargets] = useState([]);
  const [reqs, setReqs] = useState([]);
  const [f, setF] = useState({ kind: "APPROVAL", emails: "", message: "" });
  const fail = (e, d) => show(apiErrorMessage(e, d || "That didn't work."), "error");
  const load = useCallback(async () => {
    setTargets((await fileConversions(file.id).catch(() => ({ targets: [] }))).targets || []);
    setReqs(await getFileApprovals(file.id).catch(() => []));
  }, [file.id]);
  useEffect(() => { load(); }, [load]);
  const convert = async (to) => { try { const r = await convertFile(file.id, to); show(`Made ${r.name}. The original is unchanged.`, "success"); onChanged?.(); } catch (e) { fail(e, "That couldn't be converted."); } };
  const ask = async (e) => {
    e.preventDefault();
    try { await requestFileApproval(file.id, { kind: f.kind, emails: f.emails.split(/[\s,;]+/).filter(Boolean), message: f.message }); setF({ ...f, emails: "", message: "" }); show("Request sent.", "success"); await load(); } catch (x) { fail(x, "The request couldn't be sent."); }
  };
  return (
    <section aria-label="Search, conversion and approvals">
      <p className="muted" role="status">{INDEX_TEXT[file.indexStatus] || INDEX_TEXT.NOT_INDEXED}</p>
      {file.convertedFrom && <p className="muted">Converted from {file.convertedFrom.fileName} (version {file.convertedFrom.version}).</p>}
      {file.canEdit && targets.length > 0 && <p>Make a copy as: {targets.map((t) => <button key={t} type="button" className="btn" onClick={() => convert(t)}>{t.toUpperCase()}</button>)} <span className="muted">The original stays as it is.</span></p>}
      <h4>Approvals and acceptances</h4>
      {reqs.length === 0 && <p className="muted">None yet.</p>}
      <ul>{reqs.map((r) => (
        <li key={r.id}>{KIND[r.kind]}: {r.title} · version {r.version} · {r.status.toLowerCase()}{r.status === "APPROVED" || r.status === "ACCEPTED" ? (r.matchesCurrentVersion ? " · covers the current version" : " · the file has changed since") : ""}
          {r.responders && <ul>{r.responders.map((p) => <li key={p.email}>{p.email}: {p.decision.toLowerCase()}{p.typedName ? ` (typed "${p.typedName}")` : ""}{p.comment ? `. ${p.comment}` : ""}</li>)}</ul>}
          {r.status === "OPEN" && (me?.manager || r.requestedBy === me?.email) && <button type="button" className="btn" onClick={async () => { try { await cancelFileApproval(r.id); await load(); } catch (x) { fail(x); } }}>Cancel request</button>}
        </li>))}</ul>
      {file.canEdit && (
        <form aria-label="Ask for approval or acceptance" onSubmit={ask}>
          <label>Ask for<select value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}><option value="APPROVAL">Approval</option><option value="ACCEPTANCE">Acceptance (read and accept)</option></select></label>
          <label>People (workspace emails, separated by commas)<input required value={f.emails} onChange={(e) => setF({ ...f, emails: e.target.value })} /></label>
          <label>Message (optional)<input maxLength={2000} value={f.message} onChange={(e) => setF({ ...f, message: e.target.value })} /></label>
          <button className="btn" type="submit">Send request</button>
          <p className="muted">It covers this version only. Adding a new version closes the request. This records who agreed and when; it is not a legally binding electronic signature.</p>
        </form>)}
    </section>
  );
}

/** Requests waiting for me. */
export function MyApprovals({ onOpen }) {
  const { show } = useToast();
  const [rows, setRows] = useState(null);
  const [resp, setResp] = useState({});
  const load = useCallback(() => getMyFileApprovals().then(setRows).catch(() => setRows([])), []);
  useEffect(() => { load(); }, [load]);
  if (!rows) return <p role="status">Loading…</p>;
  if (rows.length === 0) return <p className="muted">Nothing is waiting for you.</p>;
  const answer = async (r, decision) => {
    const x = resp[r.id] || {};
    try { await respondFileApproval(r.id, { decision, comment: x.comment, typedName: x.typedName, confirm: decision === "ACCEPTED" }); show("Your answer is recorded.", "success"); await load(); } catch (e) { show(apiErrorMessage(e, "That couldn't be recorded."), "error"); }
  };
  return (
    <ul aria-label="Waiting for me">{rows.map((r) => (
      <li key={r.id} className="crm-panel">
        <p><strong>{r.title}</strong> · {r.fileName} version {r.version} · asked by {r.requestedBy}{r.dueOn ? ` · due ${r.dueOn}` : ""} <button type="button" className="btn-link" onClick={() => onOpen?.(r.fileId)}>Open the file</button></p>
        {r.message && <p>{r.message}</p>}
        {r.kind === "ACCEPTANCE" && <p className="muted">{r.statement}</p>}
        <label>Comment<input value={resp[r.id]?.comment || ""} onChange={(e) => setResp({ ...resp, [r.id]: { ...resp[r.id], comment: e.target.value } })} maxLength={1000} /></label>
        {r.kind === "ACCEPTANCE" && <label>Type your full name<input value={resp[r.id]?.typedName || ""} onChange={(e) => setResp({ ...resp, [r.id]: { ...resp[r.id], typedName: e.target.value } })} maxLength={100} /></label>}
        {r.kind === "APPROVAL"
          ? <><button type="button" className="btn" onClick={() => answer(r, "APPROVED")}>Approve</button> <button type="button" className="btn" onClick={() => answer(r, "REJECTED")}>Reject</button></>
          : <><button type="button" className="btn" onClick={() => answer(r, "ACCEPTED")}>I have read it and accept</button> <button type="button" className="btn" onClick={() => answer(r, "DECLINED")}>Decline</button></>}
      </li>))}</ul>
  );
}

/** Managers: what has been read for search, and backup and restore. */
export function FilesAdmin({ onChanged }) {
  const { show } = useToast();
  const [st, setSt] = useState(null); const [hist, setHist] = useState([]); const [audit, setAudit] = useState([]);
  const pick = useRef(null);
  const load = useCallback(async () => { try { setSt(await fileIndexStatus()); setHist(await getFileBackups()); setAudit(await getFileAudit()); } catch { setSt(false); } }, []);
  useEffect(() => { load(); }, [load]);
  const fail = (e, d) => show(apiErrorMessage(e, d || "That didn't work."), "error");
  if (st === false) return <p role="alert">Only managers can see this.</p>;
  if (!st) return <p role="status">Loading…</p>;
  const cap = st.capabilities || {};
  return (
    <div style={{ display: "grid", gap: 12 }}>
      <section className="crm-panel" aria-label="Search index">
        <h3>Reading files for search</h3>
        <p>{st.total} current file version{st.total === 1 ? "" : "s"}: {Object.entries(st.byStatus).map(([k, v]) => `${v} ${k.toLowerCase().replaceAll("_", " ")}`).join(", ") || "none"}.</p>
        <p className="muted">Text recognition for pictures and scans: {cap.ocr ? "installed" : "not installed on this server"}. Office to PDF conversion: {cap.officeConversion ? "installed" : "not installed"}. {cap.notes}</p>
        <button type="button" className="btn" onClick={async () => { try { const r = await fileIndexQueue("MISSING"); show(`${r.queued} older file(s) queued.`, "success"); await load(); } catch (e) { fail(e); } }}>Queue older files</button>{" "}
        <button type="button" className="btn" onClick={async () => { try { const r = await fileIndexQueue("FAILED"); show(`${r.queued} file(s) queued to try again.`, "success"); await load(); } catch (e) { fail(e); } }}>Retry failed</button>{" "}
        <button type="button" className="btn" onClick={async () => { try { const r = await fileIndexRun(25); show(`${r.processed} file(s) read.`, "success"); await load(); onChanged?.(); } catch (e) { fail(e); } }}>Read queued files now</button>
      </section>
      <section className="crm-panel" aria-label="Backup and restore">
        <h3>Backup and restore</h3>
        <p className="muted">The backup holds every file and version you can see as a manager, with holds and retention. Share links and folder permissions are not included. Restoring never overwrites anything: it makes a new "Restored" folder that only managers see until you share it.</p>
        <button type="button" className="btn" onClick={async () => { try { saveBlob(await downloadFileBackup(), `files-backup-${new Date().toISOString().slice(0, 10)}.zip`); await load(); } catch (e) { fail(e, "The backup couldn't be made."); } }}>Download a backup</button>{" "}
        <input ref={pick} type="file" accept=".zip" hidden aria-label="Backup file" onChange={async (e) => { const f = e.target.files[0]; e.target.value = ""; if (!f) return; try { const r = await restoreFileBackup(f); show(`Restored ${r.files} file(s) into "${r.folderName}".`, "success"); await load(); onChanged?.(); } catch (x) { fail(x, "That backup couldn't be restored."); } }} />
        <button type="button" className="btn" onClick={() => pick.current?.click()}>Restore from a backup</button>
        <ul>{hist.map((h, i) => <li key={i}>{new Date(h.at).toLocaleString()} · {h.kind.toLowerCase()} · {h.by} · {h.files} files, {h.versions} versions{h.missing ? `, ${h.missing} missing` : ""}</li>)}</ul>
      </section>
      <section className="crm-panel" aria-label="Activity">
        <h3>Recent activity</h3>
        {audit.length === 0 ? <p className="muted">Nothing yet.</p> : <ul>{audit.slice(0, 30).map((a, i) => <li key={i}>{new Date(a.at).toLocaleString()} · {a.by} · {a.action.toLowerCase().replaceAll("_", " ")}{a.detail ? ` · ${a.detail}` : ""}</li>)}</ul>}
      </section>
    </div>
  );
}
