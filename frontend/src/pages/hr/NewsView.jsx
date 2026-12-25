import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { acknowledgePolicy, archiveAnnouncement, getAnnouncements, getHrDepartments, getHrDesignations, getPolicyAcknowledgments, saveAnnouncement } from "../../api/hr";
import { useToast } from "../../components/ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;
const KINDS = [["COUNTRY", "Country"], ["LOCATION", "Location or branch"], ["DEPARTMENT", "Department"], ["EMPLOYMENT_TYPE", "Employment type"], ["DESIGNATION", "Designation"]];
const TYPES = [["FULL_TIME", "Full time"], ["PART_TIME", "Part time"], ["CONTRACT", "Contract"], ["INTERN", "Intern"]];

/** Announcements and policies. A policy is acknowledged per version; editing its text asks everyone again. */
export default function NewsView() {
  const { admin } = useOutletContext();
  const { show } = useToast();
  const [items, setItems] = useState(null);
  const [deps, setDeps] = useState([]);
  const [desigs, setDesigs] = useState([]);
  const blank = { kind: "ANNOUNCEMENT", title: "", body: "", category: "", match: "ALL", rules: [] };
  const [f, setF] = useState(blank);
  const [category, setCategory] = useState("");
  const [status, setStatus] = useState(null);
  const load = useCallback(async () => {
    try { setItems(await getAnnouncements(admin)); } catch { setItems(false); }
    if (admin) { try { setDeps(await getHrDepartments()); setDesigs(await getHrDesignations()); } catch { /* the lists stay empty; typed values still work for the others */ } }
  }, [admin]);
  useEffect(() => { load(); }, [load]);
  async function run(fn, ok) { try { const r = await fn(); if (ok) show(ok, "success"); await load(); return r; } catch (x) { show(errText(x, "That didn't work."), "error"); return null; } }
  const setRule = (i, patch) => setF({ ...f, rules: f.rules.map((r, j) => (j === i ? { ...r, ...patch } : r)) });

  if (items === false) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load announcements.</p><button className="btn" type="button" onClick={load}>Retry</button></div></div>;
  if (!items) return <div className="crm-page" role="status">Loading…</div>;
  const categories = [...new Set(items.map((a) => a.category).filter(Boolean))].sort();
  const shown = category ? items.filter((a) => a.category === category) : items;
  return (
    <div className="crm-page">
      {admin && <form className="crm-panel acc-form-grid" aria-label="New announcement" onSubmit={async (e) => { e.preventDefault(); if (await run(() => saveAnnouncement(null, { ...f, rules: f.rules.map(({ scope, value }) => ({ scope, value })) }), "Published.")) setF({ ...blank, kind: f.kind, rules: f.rules, match: f.match }); }}>
        <label>Kind<select value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}><option value="ANNOUNCEMENT">Announcement</option><option value="POLICY">Policy (needs acknowledgment)</option></select></label>
        <label>Title<input required maxLength={120} value={f.title} onChange={(e) => setF({ ...f, title: e.target.value })} /></label>
        <label>Category (optional)<input maxLength={40} value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })} /></label>
        <fieldset>
          <legend>Who sees it</legend>
          {f.rules.length === 0 ? <p className="muted">Everyone in the company.</p> : <>
            <label>Match<select value={f.match} onChange={(e) => setF({ ...f, match: e.target.value })}><option value="ALL">People who fit every condition</option><option value="ANY">People who fit at least one</option></select></label>
            {f.rules.map((r, i) => (
              <div key={i}>
                <select aria-label={`Condition ${i + 1} kind`} value={r.scope} onChange={(e) => setRule(i, { scope: e.target.value, value: "" })}>{KINDS.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select>{" "}
                {r.scope === "DEPARTMENT" ? <select required aria-label={`Condition ${i + 1} value`} value={r.value} onChange={(e) => setRule(i, { value: e.target.value })}><option value="">Choose…</option>{deps.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select>
                  : r.scope === "DESIGNATION" ? <select required aria-label={`Condition ${i + 1} value`} value={r.value} onChange={(e) => setRule(i, { value: e.target.value })}><option value="">Choose…</option>{desigs.map((d) => <option key={d.id} value={d.id}>{d.title}</option>)}</select>
                    : r.scope === "EMPLOYMENT_TYPE" ? <select required aria-label={`Condition ${i + 1} value`} value={r.value} onChange={(e) => setRule(i, { value: e.target.value })}><option value="">Choose…</option>{TYPES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select>
                      : <input required aria-label={`Condition ${i + 1} value`} maxLength={120} value={r.value} onChange={(e) => setRule(i, { value: e.target.value })} />}{" "}
                <button className="btn" type="button" aria-label={`Remove condition ${i + 1}`} onClick={() => setF({ ...f, rules: f.rules.filter((_, j) => j !== i) })}>Remove</button>
              </div>))}
          </>}
          {f.rules.length < 5 && <button className="btn" type="button" onClick={() => setF({ ...f, rules: [...f.rules, { scope: "COUNTRY", value: "" }] })}>Add a condition</button>}
        </fieldset>
        <label>Text<textarea required rows={5} value={f.body} onChange={(e) => setF({ ...f, body: e.target.value })} /></label>
        <button className="btn" type="submit">Publish</button>
      </form>}
      {categories.length > 0 && <label>Category<select value={category} onChange={(e) => setCategory(e.target.value)}><option value="">All</option>{categories.map((c) => <option key={c} value={c}>{c}</option>)}</select></label>}
      {shown.length === 0 ? <div className="empty-state"><p>Nothing posted yet.</p></div> : shown.map((a) => (
        <article key={a.id} className="crm-panel">
          <h3>{a.title}{a.kind === "POLICY" ? ` (policy v${a.version})` : ""}{a.archived ? " (archived)" : ""}</h3>
          {a.category && <p className="muted">{a.category}</p>}
          <p style={{ whiteSpace: "pre-wrap" }}>{a.body}</p>
          {a.kind === "POLICY" && !a.archived && (a.acknowledged ? <p className="muted">You acknowledged this version.</p> : <button className="btn" type="button" onClick={() => run(() => acknowledgePolicy(a.id), "Acknowledged.")}>I have read and accept this policy</button>)}
          {admin && <p>
            {a.kind === "POLICY" && <button className="btn" type="button" onClick={async () => { try { setStatus(await getPolicyAcknowledgments(a.id)); } catch (x) { show(errText(x, "Couldn't load."), "error"); } }}>Who has acknowledged</button>}{" "}
            {!a.archived && <button className="btn" type="button" onClick={() => run(() => archiveAnnouncement(a.id), "Archived.")}>Archive</button>}
          </p>}
          {admin && a.scope !== "ALL" && <p className="muted">For: {(a.rules?.length ? a.rules : [{ scope: a.scope, value: a.scopeValue }]).map((r) => `${r.scope.toLowerCase().replace("_", " ")} ${r.scope === "DEPARTMENT" ? (deps.find((d) => d.id === r.value)?.name ?? r.value) : r.scope === "DESIGNATION" ? (desigs.find((d) => d.id === r.value)?.title ?? r.value) : r.scope === "EMPLOYMENT_TYPE" ? (TYPES.find(([k]) => k === r.value)?.[1] ?? r.value) : r.value}`).join(a.match === "ANY" ? " or " : " and ")}</p>}
          {status?.id === a.id && <div><p>{status.acknowledged} of {status.audience} have acknowledged version {status.version}.</p>{status.waiting.length > 0 && <p className="muted">Waiting: {status.waiting.map((w) => w.name).join(", ")}</p>}</div>}
        </article>))}
    </div>
  );
}
