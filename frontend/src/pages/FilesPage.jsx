import { useCallback, useEffect, useRef, useState } from "react";
import { checkInFile, checkOutFile, createFileShare, createFolder, downloadFile, editFile, filesMe, getFile, getFileAnalytics, getFileBin, getFileShares, getFiles, getFolders, purgeFromBin, restoreFileVersion, restoreFromBin, revokeFileShare, searchFiles, setFileHold, setFileRetention, shareFolder, trashFile, trashFolder, uploadFile, uploadVersion } from "../api/ops";
import PageHeader from "../components/PageHeader";
import { FileExtras, FilesAdmin, MyApprovals } from "../components/files/FilesExtras";
import { useToast } from "../components/ToastContext";
import { saveBlob } from "./crm/download";
import { apiErrorMessage } from "../utils/apiError";
import "../styles/pages/crm.css";
import "../styles/pages/accounting.css";

const size = (n) => (n >= 1048576 ? `${(n / 1048576).toFixed(1)} MB` : n >= 1024 ? `${Math.round(n / 1024)} KB` : `${n} B`);

/** The file library: folders with sharing, versions, check-out, share links, recycle bin, retention and legal hold. */
export default function FilesPage() {
  const { show } = useToast();
  const [me, setMe] = useState(null);
  const [path, setPath] = useState([]); // [{id,name}]
  const here = path.length ? path[path.length - 1] : null;
  const [folders, setFolders] = useState([]);
  const [files, setFiles] = useState([]);
  const [view, setView] = useState("files"); // files | search | bin | storage
  const [results, setResults] = useState([]);
  const [bin, setBin] = useState([]);
  const [stats, setStats] = useState(null);
  const [open, setOpen] = useState(null);
  const [shares, setShares] = useState([]);
  const [link, setLink] = useState(null);
  const [off, setOff] = useState(false);
  const [q, setQ] = useState("");
  const [name, setName] = useState("");
  const [sh, setSh] = useState({ days: 7, password: "", maxDownloads: "" });
  const pick = useRef(null);
  const versionPick = useRef(null);
  const fail = (e, d) => show(apiErrorMessage(e, d || "That didn't work."), "error");

  const load = useCallback(async () => {
    try {
      const m = await filesMe(); setMe(m);
      const [fo, fi] = await Promise.all([getFolders(here?.id), getFiles(here?.id)]);
      setFolders(fo); setFiles(fi);
    } catch (e) { if (e?.response?.status === 404 && e.response?.data?.code === "FEATURE_DISABLED") setOff(true); else fail(e, "Couldn't load files."); }
  }, [here?.id]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);

  async function run(fn, ok) { try { const r = await fn(); if (ok) show(ok, "success"); await load(); return r; } catch (e) { fail(e); return null; } }
  async function openFile(id) {
    try { setOpen(await getFile(id)); setShares(await getFileShares(id).catch(() => [])); setLink(null); } catch (e) { fail(e); }
  }
  async function upload(list) {
    for (const f of Array.from(list || [])) {
      try { const r = await uploadFile(f, { folderId: here?.id }); show(r.duplicates?.length ? `${f.name} uploaded. Same content as ${r.duplicates.map((d) => d.name).join(", ")}.` : `${f.name} uploaded.`, "success"); }
      catch (e) { fail(e, `${f.name} wasn't uploaded.`); }
    }
    load();
  }
  async function download(id, version, fname) { try { saveBlob(await downloadFile(id, version), fname); } catch (e) { fail(e, "Couldn't download."); } }
  async function showTab(t) {
    setView(t);
    try { if (t === "bin") setBin(await getFileBin()); if (t === "storage") setStats(await getFileAnalytics()); } catch (e) { fail(e); }
  }

  if (off) return <div className="crm-page"><div className="empty-state"><h2>Files isn't turned on</h2><p>An admin can turn it on under Admin Centre → Feature flags (files).</p></div></div>;
  if (!me) return <div className="crm-page" role="status">Loading…</div>;

  const row = (f) => (
    <tr key={f.id}>
      <td><button type="button" className="btn-link" onClick={() => openFile(f.id)}>{f.name}</button>{f.matchedIn === "content" && <span className="muted"> (found inside the file)</span>}{f.lockedBy && <span title={`Checked out by ${f.lockedBy}`}> 🔒</span>}{f.legalHold && " ⚖"}</td>
      <td>{size(f.size)}</td><td>v{f.version}</td><td>{(f.tags || []).join(", ")}</td>
      <td>{f.updatedAt ? new Date(f.updatedAt).toLocaleDateString() : ""}</td>
      <td><button type="button" className="btn" onClick={() => download(f.id, null, f.name)}>Download</button></td>
    </tr>
  );
  const table = (list) => list.length === 0 ? <p className="muted">Nothing here.</p> : (
    <table className="crm-table"><thead><tr><th>Name</th><th>Size</th><th>Version</th><th>Tags</th><th>Updated</th><th /></tr></thead><tbody>{list.map(row)}</tbody></table>
  );

  return (
    <div className="acc-page">
      <PageHeader title="Files" description="Folders you share with people, versions, secret links with an expiry, and a recycle bin." />
      <div role="tablist" aria-label="Files sections">
        {[["files", "Library"], ["search", "Search"], ["approvals", "Waiting for me"], ["bin", "Recycle bin"], ["storage", "Storage"], ...(me.manager ? [["admin", "Index and backup"]] : [])].map(([k, l]) => <button key={k} role="tab" aria-selected={view === k} className="btn" type="button" onClick={() => showTab(k)}>{l}</button>)}
      </div>

      {view === "files" && <>
        <nav aria-label="Folder path"><button type="button" className="btn-link" onClick={() => setPath([])}>My files and shared folders</button>{path.map((p, i) => <span key={p.id}> / <button type="button" className="btn-link" onClick={() => setPath(path.slice(0, i + 1))}>{p.name}</button></span>)}</nav>
        <div className="crm-panel"
          onDragOver={(e) => e.preventDefault()} onDrop={(e) => { e.preventDefault(); upload(e.dataTransfer.files); }}>
          <input ref={pick} type="file" multiple hidden onChange={(e) => { upload(e.target.files); e.target.value = ""; }} />
          <button className="btn" type="button" onClick={() => pick.current?.click()}>Upload files</button>
          <span className="muted"> or drop files here</span>
          <form onSubmit={async (e) => { e.preventDefault(); if (await run(() => createFolder({ parentId: here?.id, name, visibility: "PRIVATE" }), "Folder created.")) setName(""); }} aria-label="New folder">
            <label>New folder<input required maxLength={150} value={name} onChange={(e) => setName(e.target.value)} /></label> <button className="btn" type="submit">Create</button>
          </form>
        </div>
        {folders.length > 0 && <ul aria-label="Folders">{folders.map((f) => <li key={f.id}><button type="button" className="btn-link" onClick={() => setPath([...path, f])}>📁 {f.name}</button> <span className="muted">{f.visibility === "WORKSPACE" ? "everyone can view" : "private"}</span>{f.level === "EDIT" && <> <button className="btn" type="button" onClick={() => run(() => trashFolder(f.id), "Moved to the recycle bin.")}>Delete</button></>}</li>)}</ul>}
        {table(files)}
        {here && here.level === "EDIT" && <FolderSharing key={here.id} folder={here} onSaved={(f) => setPath([...path.slice(0, -1), f])} onError={fail} />}
      </>}

      {view === "search" && <>
        <form className="crm-panel" onSubmit={async (e) => { e.preventDefault(); try { setResults(await searchFiles({ q })); } catch (x) { fail(x); } }} aria-label="Search files">
          <label>Search names, descriptions, tags and the words inside files<input value={q} onChange={(e) => setQ(e.target.value)} maxLength={100} /></label> <button className="btn" type="submit">Search</button>
          <p className="muted">Text files, PDF, Word, Excel and PowerPoint (docx, xlsx, pptx) are searched inside once they have been read. Pictures and scans are searched when the server has text recognition. Older doc, xls and ppt files are not read.</p>
        </form>
        {table(results)}
      </>}

      {view === "approvals" && <MyApprovals onOpen={(id) => { setView("files"); openFile(id); }} />}
      {view === "admin" && me.manager && <FilesAdmin onChanged={load} />}

      {view === "bin" && (bin.length === 0 ? <p className="muted">The recycle bin is empty. Files are deleted for good after 30 days unless they're on hold or must be retained.</p> :
        <table className="crm-table"><thead><tr><th>Name</th><th>Deleted by</th><th>Size</th><th /></tr></thead><tbody>{bin.map((f) => (
          <tr key={f.id}><td>{f.name}</td><td>{f.deletedBy}</td><td>{size(f.size)}</td>
            <td><button className="btn" type="button" onClick={async () => { try { await restoreFromBin(f.id); show("Restored.", "success"); setBin(await getFileBin()); } catch (e) { fail(e); } }}>Restore</button>{" "}
              <button className="btn" type="button" onClick={async () => { if (!window.confirm(`Delete ${f.name} for good? This can't be undone.`)) return; try { await purgeFromBin(f.id); show("Deleted for good.", "success"); setBin(await getFileBin()); } catch (e) { fail(e); } }}>Delete for good</button></td></tr>))}</tbody></table>)}

      {view === "storage" && stats && <div>
        <p>{size(stats.usedBytes)} used of {size(stats.quotaBytes)}. {size(stats.binBytes)} of that is in the recycle bin. {stats.files} files.</p>
        <progress max={stats.quotaBytes} value={stats.usedBytes} aria-label="Storage used" />
        <h3>Largest files</h3><ul>{stats.largest.map((l) => <li key={l.id}>{l.name}: {size(l.bytes)}</li>)}</ul>
        <h3>{me.manager ? "By person" : "Yours"}</h3><ul>{Object.entries(stats.byPerson).map(([k, v]) => <li key={k}>{k}: {size(v)}</li>)}</ul>
      </div>}

      {open && (
        <aside className="crm-panel" aria-label={`Details for ${open.name}`}>
          <h3>{open.name} <button className="btn" type="button" onClick={() => setOpen(null)}>Close</button></h3>
          <p className="muted">{size(open.size)} · version {open.version}{open.lockedBy ? ` · checked out by ${open.lockedBy}` : ""}{open.legalHold ? ` · legal hold: ${open.legalHoldReason}` : ""}{open.retainUntil ? ` · keep until ${open.retainUntil}` : ""}</p>
          {open.canEdit && <>
            <input ref={versionPick} type="file" hidden onChange={async (e) => { const f = e.target.files[0]; e.target.value = ""; if (f) { try { await uploadVersion(open.id, f); show("New version added.", "success"); openFile(open.id); load(); } catch (x) { fail(x); } } }} />
            <button className="btn" type="button" onClick={() => versionPick.current?.click()}>Upload new version</button>{" "}
            {!open.lockedBy && <button className="btn" type="button" onClick={async () => { try { await checkOutFile(open.id); openFile(open.id); load(); } catch (x) { fail(x); } }}>Check out</button>}
            {open.lockedBy && <button className="btn" type="button" onClick={async () => { try { await checkInFile(open.id); show("Checked in.", "success"); openFile(open.id); load(); } catch (x) { fail(x); } }}>Check in</button>}{" "}
            <button className="btn" type="button" onClick={async () => { try { await trashFile(open.id); show("Moved to the recycle bin.", "success"); setOpen(null); load(); } catch (x) { fail(x); } }}>Delete</button>
            <form aria-label="Details" onSubmit={async (e) => { e.preventDefault(); const f = new FormData(e.target); try { await editFile(open.id, { description: f.get("description"), category: f.get("category"), tags: String(f.get("tags")).split(",").map((t) => t.trim()).filter(Boolean), expiresOn: f.get("expiresOn") }); show("Saved.", "success"); openFile(open.id); load(); } catch (x) { fail(x); } }}>
              <label>Description<input name="description" defaultValue={open.description || ""} maxLength={1000} /></label>
              <label>Category<input name="category" defaultValue={open.category || ""} maxLength={60} /></label>
              <label>Tags (comma separated)<input name="tags" defaultValue={(open.tags || []).join(", ")} /></label>
              <label>Expires on<input type="date" name="expiresOn" defaultValue={open.expiresOn || ""} /></label>
              <button className="btn" type="submit">Save details</button>
            </form>
          </>}
          <FileExtras key={open.id + ":" + open.version} file={open} me={me} onChanged={() => { openFile(open.id); load(); }} />
          <h4>Versions</h4>
          <ul>{[...open.versions].reverse().map((v) => <li key={v.number}>v{v.number} · {size(v.size)} · {v.by} · {new Date(v.at).toLocaleString()}{v.note ? ` · ${v.note}` : ""} <button className="btn" type="button" onClick={() => download(open.id, v.number, open.name)}>Download</button>{open.canEdit && v.number !== open.version && <> <button className="btn" type="button" onClick={async () => { try { await restoreFileVersion(open.id, v.number); show("Restored as a new version.", "success"); openFile(open.id); load(); } catch (x) { fail(x); } }}>Restore</button></>}</li>)}</ul>
          {open.canEdit && <>
            <h4>Share link</h4>
            <form aria-label="New share link" onSubmit={async (e) => { e.preventDefault(); try { const r = await createFileShare(open.id, { days: Number(sh.days), password: sh.password, maxDownloads: sh.maxDownloads ? Number(sh.maxDownloads) : undefined }); setLink(`${window.location.origin}${r.path}`); setShares(await getFileShares(open.id)); setSh({ ...sh, password: "" }); } catch (x) { fail(x); } }}>
              <label>Lasts (days)<input type="number" min={1} max={365} value={sh.days} onChange={(e) => setSh({ ...sh, days: e.target.value })} /></label>
              <label>Password (optional, 8 or more)<input type="password" autoComplete="new-password" value={sh.password} onChange={(e) => setSh({ ...sh, password: e.target.value })} /></label>
              <label>Download limit (optional)<input type="number" min={1} value={sh.maxDownloads} onChange={(e) => setSh({ ...sh, maxDownloads: e.target.value })} /></label>
              <button className="btn" type="submit">Create link</button>
            </form>
            {link && <p role="status">Copy this link now. It can't be shown again: <input readOnly value={link} onFocus={(e) => e.target.select()} aria-label="Share link" /></p>}
            <ul>{shares.map((s) => <li key={s.id}>{s.revoked ? "Revoked" : `Until ${new Date(s.expiresAt).toLocaleDateString()}`} · {s.downloads}{s.maxDownloads ? ` of ${s.maxDownloads}` : ""} downloads{s.passwordProtected ? " · password" : ""} {!s.revoked && <button className="btn" type="button" onClick={async () => { try { await revokeFileShare(s.id); setShares(await getFileShares(open.id)); } catch (x) { fail(x); } }}>Revoke</button>}</li>)}</ul>
          </>}
          {me.manager && <form aria-label="Governance" onSubmit={async (e) => { e.preventDefault(); const f = new FormData(e.target); try { if (f.get("until")) await setFileRetention(open.id, f.get("until")); show("Saved.", "success"); openFile(open.id); } catch (x) { fail(x); } }}>
            <h4>Retention and legal hold</h4>
            <label>Keep until<input type="date" name="until" defaultValue={open.retainUntil || ""} /></label> <button className="btn" type="submit">Set retention</button>{" "}
            {open.legalHold ? <button className="btn" type="button" onClick={async () => { try { await setFileHold(open.id, false); openFile(open.id); } catch (x) { fail(x); } }}>Release legal hold</button>
              : <button className="btn" type="button" onClick={async () => { const r = window.prompt("Reason for the legal hold"); if (r) { try { await setFileHold(open.id, true, r); openFile(open.id); } catch (x) { fail(x); } } }}>Place legal hold</button>}
          </form>}
        </aside>
      )}
    </div>
  );
}

function FolderSharing({ folder, onSaved, onError }) {
  const { show } = useToast();
  const [vis, setVis] = useState(folder.visibility);
  const [acl, setAcl] = useState(folder.acl || {});
  const [add, setAdd] = useState({ email: "", level: "VIEW" });
  async function save(nextAcl, nextVis) {
    try { const f = await shareFolder(folder.id, { visibility: nextVis, acl: nextAcl }); setAcl(f.acl); setVis(f.visibility); onSaved(f); show("Sharing updated.", "success"); } catch (x) { onError(x); }
  }
  return (
    <details className="crm-panel">
      <summary>Share this folder</summary>
      <label>Who can see it<select value={vis} onChange={(e) => save(acl, e.target.value)}><option value="PRIVATE">Only the people listed</option><option value="WORKSPACE">Everyone in the workspace (view)</option></select></label>
      <ul>{Object.entries(acl).map(([em, lv]) => <li key={em}>{em}: {lv.toLowerCase()} <button className="btn" type="button" onClick={() => { const n = { ...acl }; delete n[em]; save(n, vis); }}>Remove</button></li>)}</ul>
      <form onSubmit={(e) => { e.preventDefault(); save({ ...acl, [add.email.toLowerCase()]: add.level }, vis); setAdd({ ...add, email: "" }); }}>
        <label>Add a person (email)<input type="email" required value={add.email} onChange={(e) => setAdd({ ...add, email: e.target.value })} /></label>
        <label>Can<select value={add.level} onChange={(e) => setAdd({ ...add, level: e.target.value })}><option value="VIEW">View</option><option value="EDIT">Edit</option></select></label>
        <button className="btn" type="submit">Add</button>
      </form>
      <p className="muted">Subfolders share the same way unless changed. Only the owner or a workspace admin can change this. Workspace admins can always see every folder.</p>
    </details>
  );
}
