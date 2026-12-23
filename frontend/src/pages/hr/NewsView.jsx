import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { acknowledgePolicy, archiveAnnouncement, getAnnouncements, getPolicyAcknowledgments, saveAnnouncement } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Announcements and policies. A policy is acknowledged per version; editing its text asks everyone again. */
export default function NewsView() {
  const { admin } = useOutletContext();
  const { show } = useToast();
  const [items, setItems] = useState(null);
  const [f, setF] = useState({ kind: "ANNOUNCEMENT", title: "", body: "", scope: "ALL", scopeValue: "" });
  const [status, setStatus] = useState(null);
  const load = useCallback(async () => { try { setItems(await getAnnouncements(admin)); } catch { setItems(false); } }, [admin]);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { const r = await fn(); if (ok) show(ok, "success"); await load(); return r; } catch (x) { show(errText(x, "That didn't work."), "error"); return null; } }

  if (items === false) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load announcements.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  if (!items) return <div className="crm-page" role="status">Loading…</div>;
  return (
    <div className="crm-page">
      {admin && <form className="crm-panel acc-form-grid" aria-label="New announcement" onSubmit={async (e) => { e.preventDefault(); if (await run(() => saveAnnouncement(null, f), "Published.")) setF({ ...f, title: "", body: "" }); }}>
        <label>Kind<select value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}><option value="ANNOUNCEMENT">Announcement</option><option value="POLICY">Policy (needs acknowledgment)</option></select></label>
        <label>Title<input required maxLength={120} value={f.title} onChange={(e) => setF({ ...f, title: e.target.value })} /></label>
        <label>Who sees it<select value={f.scope} onChange={(e) => setF({ ...f, scope: e.target.value })}><option value="ALL">Everyone</option><option value="DEPARTMENT">A department (id)</option><option value="LOCATION">A location</option><option value="EMPLOYMENT_TYPE">An employment type</option><option value="DESIGNATION">A designation (id)</option></select></label>
        {f.scope !== "ALL" && <label>Value<input required value={f.scopeValue} onChange={(e) => setF({ ...f, scopeValue: e.target.value })} /></label>}
        <label>Text<textarea required rows={5} value={f.body} onChange={(e) => setF({ ...f, body: e.target.value })} /></label>
        <button className="btn" type="submit">Publish</button>
      </form>}
      {items.length === 0 ? <div className="empty-state"><p>Nothing posted yet.</p></div> : items.map((a) => (
        <article key={a.id} className="crm-panel">
          <h3>{a.title}{a.kind === "POLICY" ? ` (policy v${a.version})` : ""}{a.archived ? " (archived)" : ""}</h3>
          <p style={{ whiteSpace: "pre-wrap" }}>{a.body}</p>
          {a.kind === "POLICY" && !a.archived && (a.acknowledged ? <p className="muted">You acknowledged this version.</p> : <button className="btn" type="button" onClick={() => run(() => acknowledgePolicy(a.id), "Acknowledged.")}>I have read and accept this policy</button>)}
          {admin && <p>
            {a.kind === "POLICY" && <button className="btn" type="button" onClick={async () => { try { setStatus(await getPolicyAcknowledgments(a.id)); } catch (x) { show(errText(x, "Couldn't load."), "error"); } }}>Who has acknowledged</button>}{" "}
            {!a.archived && <button className="btn" type="button" onClick={() => run(() => archiveAnnouncement(a.id), "Archived.")}>Archive</button>}
          </p>}
          {status?.id === a.id && <div><p>{status.acknowledged} of {status.audience} have acknowledged version {status.version}.</p>{status.waiting.length > 0 && <p className="muted">Waiting: {status.waiting.map((w) => w.name).join(", ")}</p>}</div>}
        </article>))}
    </div>
  );
}
