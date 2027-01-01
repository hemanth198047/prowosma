import { useCallback, useEffect, useState } from "react";
import { cdAddObligation, cdAnalytics, cdClauses, cdCreate, cdDecide, cdGet, cdList, cdObligation, cdRedline, cdRemark, cdRemind, cdRequestApproval, cdResolve, cdRevise, cdRisk, cdSaveClause, cdSaveTemplate, cdSend, cdTemplates, cdUpcoming, cdVerify, cdVoid } from "../../api/crm";
import ContractSigningExtras from "./ContractSigningExtras";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

const TABS = [["docs", "Contracts"], ["library", "Clauses and templates"], ["soon", "Due soon and analytics"]];
const VAR = /\{\{\s*([A-Za-z][A-Za-z0-9_.]{0,39})\s*}}/g;

export default function ContractDocsView() {
  const [tab, setTab] = useState("docs");
  return (
    <div className="crm-page" style={{ display: "grid", gap: 16 }}>
      <p className="crm-muted">Signing here is a basic electronic signature: typed name, agreement, time, network address and a fingerprint of the exact text. It is not certificate-backed. Reminders can be e-mailed from a contract; the only signature provider available is a TEST stand-in.</p>
      <div role="tablist">{TABS.map(([k, l]) => <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? "btn" : "btn-secondary"} onClick={() => setTab(k)} style={{ marginRight: 6 }}>{l}</button>)}</div>
      {tab === "docs" && <Docs />}{tab === "library" && <Library />}{tab === "soon" && <Soon />}
    </div>
  );
}

function Docs() {
  const { show } = useToast();
  const [rows, setRows] = useState(null);
  const [open, setOpen] = useState(null);
  const [tpls, setTpls] = useState([]);
  const [f, setF] = useState({ title: "", templateId: "", body: "", vars: {} });
  const load = useCallback(() => cdList().then(setRows).catch((e) => { setRows([]); show(apiErrorMessage(e, "Couldn't load."), "error"); }), [show]);
  useEffect(() => { load(); cdTemplates().then(setTpls).catch(() => setTpls([])); }, [load]);
  const tpl = tpls.find((t) => t.id === f.templateId);
  const [clauseText, setClauseText] = useState({});
  useEffect(() => { cdClauses().then((cs) => setClauseText(Object.fromEntries(cs.map((c) => [c.id, c])))).catch(() => {}); }, []);
  const tplVars = tpl ? [...new Set([...(tpl.body || "").matchAll(VAR), ...tpl.clauseIds.flatMap((id) => [...(clauseText[id]?.body || "").matchAll(VAR)])].map((m) => m[1]))] : [];
  const create = async (e) => {
    e.preventDefault();
    try { const d = await cdCreate({ title: f.title, templateId: f.templateId || undefined, body: f.templateId ? undefined : f.body, variables: f.vars }); setF({ title: "", templateId: "", body: "", vars: {} }); show(`Created ${d.number}`, "success"); load(); setOpen(d.id); }
    catch (x) { show(apiErrorMessage(x, "Couldn't create."), "error"); }
  };
  if (open) return <Doc id={open} onBack={() => { setOpen(null); load(); }} />;
  return (
    <section className="crm-panel">
      <h2>Contracts</h2>
      <form onSubmit={create} style={{ display: "grid", gap: 8, maxWidth: 640 }}>
        <input aria-label="Title" placeholder="Contract title" value={f.title} onChange={(e) => setF({ ...f, title: e.target.value })} />
        <select aria-label="Template" value={f.templateId} onChange={(e) => setF({ ...f, templateId: e.target.value, vars: {} })}><option value="">Write it from scratch</option>{tpls.filter((t) => t.active).map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}</select>
        {tpl ? tplVars.map((v) => <input key={v} aria-label={v} placeholder={v} value={f.vars[v] || ""} onChange={(e) => setF({ ...f, vars: { ...f.vars, [v]: e.target.value } })} />)
          : <textarea aria-label="Contract text" rows={6} placeholder="Contract text" value={f.body} onChange={(e) => setF({ ...f, body: e.target.value })} />}
        <button className="btn" disabled={!f.title.trim() || (!f.templateId && !f.body.trim())}>Create</button>
      </form>
      {!rows ? <p role="status">Loading…</p> : rows.length === 0 ? <p className="crm-muted">No contracts yet.</p> : (
        <table className="acc-table" style={{ width: "100%" }}><thead><tr><th>Number</th><th>Title</th><th>Status</th><th>Signed</th><th /></tr></thead>
          <tbody>{rows.map((r) => <tr key={r.id}><td>{r.number}</td><td>{r.title}</td><td>{r.status.replaceAll("_", " ")}</td><td>{r.signed}/{r.signers}</td><td><button type="button" className="btn-secondary" onClick={() => setOpen(r.id)}>Open</button></td></tr>)}</tbody></table>)}
    </section>
  );
}

function Doc({ id, onBack }) {
  const { show } = useToast();
  const [d, setD] = useState(null);
  const [risk, setRisk] = useState(null);
  const [verify, setVerify] = useState(null);
  const [diff, setDiff] = useState(null);
  const [text, setText] = useState("");
  const [note, setNote] = useState("");
  const [remark, setRemark] = useState("");
  const [approvers, setApprovers] = useState("");
  const [decision, setDecision] = useState("");
  const [signers, setSigners] = useState("");
  const [mode, setMode] = useState("SEQUENTIAL");
  const [links, setLinks] = useState(null);
  const [ob, setOb] = useState({ title: "", dueDate: "" });
  const [voidReason, setVoidReason] = useState("");
  const set = (x) => { setD(x); setText(x.versions[x.versions.length - 1].body); };
  useEffect(() => { cdGet(id).then(set).catch((e) => show(apiErrorMessage(e, "Couldn't open."), "error")); }, [id]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!d) return <p role="status">Loading…</p>;
  const act = async (fn, ok) => { try { const r = await fn(); if (r && r.versions) set(r); if (ok) show(ok, "success"); return r; } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); return null; } };
  const editable = ["DRAFT", "IN_REVIEW"].includes(d.status);
  const cur = d.versions[d.versions.length - 1];
  return (
    <section className="crm-panel" style={{ display: "grid", gap: 12 }}>
      <p><button type="button" className="btn-secondary" onClick={onBack}>← Contracts</button></p>
      <h2>{d.number} · {d.title}</h2>
      <p>Status <strong>{d.status.replaceAll("_", " ")}</strong> · version {cur.n} · fingerprint <code>{cur.hash.slice(0, 16)}…</code>{d.signedAt ? ` · signed ${new Date(d.signedAt).toLocaleString()}` : ""}</p>
      {editable ? (
        <>
          <textarea aria-label="Contract text" rows={14} value={text} onChange={(e) => setText(e.target.value)} />
          <div style={{ display: "flex", gap: 8 }}><input aria-label="What changed" placeholder="What changed (optional)" value={note} onChange={(e) => setNote(e.target.value)} />
            <button type="button" className="btn" disabled={text === cur.body} onClick={() => act(() => cdRevise(id, text, note), "Saved as a new version").then(() => setNote(""))}>Save as new version</button></div>
        </>
      ) : <pre style={{ whiteSpace: "pre-wrap", fontFamily: "inherit", border: "1px solid #ccc", padding: 12 }}>{cur.body}</pre>}
      {d.versions.length > 1 && <div>Compare version <select id="from" defaultValue={d.versions.length - 1}>{d.versions.map((v) => <option key={v.n} value={v.n}>{v.n}</option>)}</select> with <select id="to" defaultValue={d.versions.length}>{d.versions.map((v) => <option key={v.n} value={v.n}>{v.n}</option>)}</select>{" "}
        <button type="button" className="btn-secondary" onClick={async () => { const r = await act(() => cdRedline(id, document.getElementById("from").value, document.getElementById("to").value)); if (Array.isArray(r)) setDiff(r); }}>Show changes</button></div>}
      {diff && <pre style={{ whiteSpace: "pre-wrap", fontFamily: "inherit" }} aria-label="Changes">{diff.map((l, i) => <div key={i} style={{ background: l.op === "add" ? "#e6ffed" : l.op === "del" ? "#ffeef0" : "none", textDecoration: l.op === "del" ? "line-through" : "none" }}>{l.op === "add" ? "+ " : l.op === "del" ? "− " : "  "}{l.text}</div>)}</pre>}

      <h3>Comments</h3>
      <ul>{d.remarks.length === 0 && <li className="crm-muted">No comments.</li>}{d.remarks.map((r) => <li key={r.id}><strong>{r.by}</strong> (v{r.versionN}){r.resolved ? " · resolved" : ""}: {r.text}{" "}<button type="button" className="btn-secondary" onClick={() => act(() => cdResolve(id, r.id, !r.resolved))}>{r.resolved ? "Reopen" : "Resolve"}</button></li>)}</ul>
      <form style={{ display: "flex", gap: 8 }} onSubmit={(e) => { e.preventDefault(); act(() => cdRemark(id, remark, "")).then(() => setRemark("")); }}><input aria-label="Comment" value={remark} onChange={(e) => setRemark(e.target.value)} placeholder="Add a comment" /><button className="btn-secondary" disabled={!remark.trim()}>Add</button></form>

      <h3>Review and approval</h3>
      <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
        <button type="button" className="btn-secondary" onClick={async () => setRisk(await act(() => cdRisk(id)))}>Risk check</button>
        <button type="button" className="btn-secondary" onClick={async () => setVerify(await act(() => cdVerify(id)))}>Verify fingerprints</button>
      </div>
      {risk && <div role="status"><strong>Risk: {risk.level}.</strong> {risk.basis}<ul>{risk.flags.map((x, i) => <li key={i}>{x.level}: {x.note}</li>)}</ul></div>}
      {verify && <p role="status">{verify.intact ? "Everything matches its fingerprint." : `Problems: ${verify.problems.join(" ")}`}</p>}
      {d.approvals.length > 0 && <ul>{d.approvals.map((a) => <li key={a.approver}>{a.approver}: {a.status}{a.comment ? ` · ${a.comment}` : ""}</li>)}</ul>}
      {d.status === "DRAFT" && <form style={{ display: "flex", gap: 8 }} onSubmit={(e) => { e.preventDefault(); act(() => cdRequestApproval(id, approvers.split(",").map((x) => x.trim()).filter(Boolean)), "Sent for approval"); }}><input aria-label="Approvers" placeholder="Approver emails, comma separated" value={approvers} onChange={(e) => setApprovers(e.target.value)} /><button className="btn-secondary" disabled={!approvers.trim()}>Ask for approval</button></form>}
      {d.status === "IN_REVIEW" && <div style={{ display: "flex", gap: 8 }}><input aria-label="Decision comment" placeholder="Comment (required to reject)" value={decision} onChange={(e) => setDecision(e.target.value)} /><button type="button" className="btn" onClick={() => act(() => cdDecide(id, true, decision), "Approved")}>Approve</button><button type="button" className="btn-secondary" disabled={!decision.trim()} onClick={() => act(() => cdDecide(id, false, decision), "Sent back")}>Reject</button></div>}

      {(d.status === "DRAFT" && d.approvals.length === 0 || d.status === "APPROVED") && (
        <form style={{ display: "grid", gap: 8 }} onSubmit={async (e) => { e.preventDefault(); const list = signers.split("\n").map((l) => l.trim()).filter(Boolean).map((l) => { const [name, email] = l.split(","); return { name: (name || "").trim(), email: (email || "").trim() }; }); const r = await act(() => cdSend(id, { signers: list, mode })); if (r?.links) { setLinks(r.links); cdGet(id).then(set); } }}>
          <h3>Send for signature</h3>
          <textarea aria-label="Signers" rows={3} placeholder={"One per line: Full name, email"} value={signers} onChange={(e) => setSigners(e.target.value)} />
          <select aria-label="Signing order" value={mode} onChange={(e) => setMode(e.target.value)}><option value="SEQUENTIAL">One after another, in this order</option><option value="PARALLEL">All at once</option></select>
          <button className="btn" disabled={!signers.trim()}>Create signing links</button>
        </form>
      )}
      {links && <div role="status"><p><strong>Copy these now. They are shown only once, and nothing has been e-mailed.</strong></p><ul>{Object.entries(links).map(([em, p]) => <li key={em}>{em}: <code>{window.location.origin}{p}</code></li>)}</ul></div>}
      {d.signers.length > 0 && <><h3>Signers</h3><ul>{d.signers.map((s) => <li key={s.id}>{s.order}. {s.name} ({s.email}): {s.status}{s.at ? ` · ${new Date(s.at).toLocaleString()}` : ""}{s.declineReason ? ` · ${s.declineReason}` : ""}{d.status === "OUT_FOR_SIGNATURE" && s.status === "PENDING" && <> <button type="button" className="btn-secondary" onClick={async () => { const r = await act(() => cdRemind(id, s.id)); if (r?.link) setLinks({ [s.email]: r.link }); }}>New link / log reminder</button></>}</li>)}</ul></>}

      <ContractSigningExtras doc={d} act={act} onChanged={() => cdGet(id).then(set)} />

      <h3>Obligations</h3>
      <ul>{d.obligations.length === 0 && <li className="crm-muted">None tracked.</li>}{d.obligations.map((o) => <li key={o.id}><input type="checkbox" aria-label={`Done: ${o.title}`} checked={o.status === "DONE"} onChange={(e) => act(() => cdObligation(id, o.id, e.target.checked))} /> {o.title}{o.dueDate ? ` · due ${o.dueDate}` : ""}</li>)}</ul>
      <form style={{ display: "flex", gap: 8 }} onSubmit={(e) => { e.preventDefault(); act(() => cdAddObligation(id, ob)).then(() => setOb({ title: "", dueDate: "" })); }}><input aria-label="Obligation" placeholder="What must be done" value={ob.title} onChange={(e) => setOb({ ...ob, title: e.target.value })} /><input aria-label="Due date" type="date" value={ob.dueDate} onChange={(e) => setOb({ ...ob, dueDate: e.target.value })} /><button className="btn-secondary" disabled={!ob.title.trim()}>Add</button></form>

      {!["SIGNED", "VOIDED"].includes(d.status) && <div style={{ display: "flex", gap: 8 }}><input aria-label="Reason for voiding" placeholder="Reason for voiding" value={voidReason} onChange={(e) => setVoidReason(e.target.value)} /><button type="button" className="btn-secondary" disabled={!voidReason.trim()} onClick={() => act(() => cdVoid(id, voidReason), "Voided")}>Void this contract</button></div>}
    </section>
  );
}

function Library() {
  const { show } = useToast();
  const [clauses, setClauses] = useState([]); const [tpls, setTpls] = useState([]);
  const [c, setC] = useState({ title: "", category: "", body: "", risk: "LOW" });
  const [t, setT] = useState({ name: "", body: "", clauseIds: [] });
  const load = useCallback(() => { cdClauses().then(setClauses).catch(() => {}); cdTemplates().then(setTpls).catch(() => {}); }, []);
  useEffect(() => { load(); }, [load]);
  const run = async (fn, ok) => { try { await fn(); show(ok, "success"); load(); return true; } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); return false; } };
  return (
    <div style={{ display: "grid", gap: 16 }}>
      <section className="crm-panel"><h2>Clause library</h2>
        <ul>{clauses.map((x) => <li key={x.id}><strong>{x.title}</strong> · {x.category || "no category"} · risk {x.risk} · v{x.version}{!x.active ? " · off" : ""}</li>)}</ul>
        <form style={{ display: "grid", gap: 8, maxWidth: 560 }} onSubmit={async (e) => { e.preventDefault(); if (await run(() => cdSaveClause(null, c), "Clause saved")) setC({ title: "", category: "", body: "", risk: "LOW" }); }}>
          <input aria-label="Clause title" placeholder="Title" value={c.title} onChange={(e) => setC({ ...c, title: e.target.value })} />
          <input aria-label="Category" placeholder="Category" value={c.category} onChange={(e) => setC({ ...c, category: e.target.value })} />
          <select aria-label="Risk" value={c.risk} onChange={(e) => setC({ ...c, risk: e.target.value })}>{["LOW", "MEDIUM", "HIGH"].map((r) => <option key={r}>{r}</option>)}</select>
          <textarea aria-label="Clause text" rows={4} placeholder="Clause text. Use {{variables}} where details change." value={c.body} onChange={(e) => setC({ ...c, body: e.target.value })} />
          <button className="btn" disabled={!c.title.trim() || !c.body.trim()}>Add clause</button></form></section>
      <section className="crm-panel"><h2>Templates</h2>
        <ul>{tpls.map((x) => <li key={x.id}><strong>{x.name}</strong> · {x.clauseIds.length} clauses</li>)}</ul>
        <form style={{ display: "grid", gap: 8, maxWidth: 560 }} onSubmit={async (e) => { e.preventDefault(); if (await run(() => cdSaveTemplate(null, t), "Template saved")) setT({ name: "", body: "", clauseIds: [] }); }}>
          <input aria-label="Template name" placeholder="Name" value={t.name} onChange={(e) => setT({ ...t, name: e.target.value })} />
          <textarea aria-label="Template text" rows={5} placeholder="Opening text with {{variables}}, for example {{client_name}} and {{start_date}}" value={t.body} onChange={(e) => setT({ ...t, body: e.target.value })} />
          <fieldset><legend>Clauses to append, in order of selection</legend>{clauses.filter((x) => x.active).map((x) => <label key={x.id} style={{ display: "block" }}><input type="checkbox" checked={t.clauseIds.includes(x.id)} onChange={(e) => setT({ ...t, clauseIds: e.target.checked ? [...t.clauseIds, x.id] : t.clauseIds.filter((i) => i !== x.id) })} /> {x.title}</label>)}</fieldset>
          <button className="btn" disabled={!t.name.trim() || (!t.body.trim() && t.clauseIds.length === 0)}>Add template</button></form></section>
    </div>
  );
}

function Soon() {
  const [u, setU] = useState(null); const [a, setA] = useState(null);
  useEffect(() => { cdUpcoming(30).then(setU).catch(() => setU(false)); cdAnalytics().then(setA).catch(() => setA(false)); }, []);
  return (
    <section className="crm-panel">
      <h2>Due in the next 30 days</h2>
      {u === null ? <p role="status">Loading…</p> : !u ? <p role="alert">Couldn't load.</p> : (
        <>
          <h3>Obligations</h3><ul>{u.obligations.length === 0 && <li className="crm-muted">None due.</li>}{u.obligations.map((o, i) => <li key={i}>{o.number}: {o.title} · due {o.due}{o.overdue ? " (overdue)" : ""}</li>)}</ul>
          <h3>Waiting for signatures</h3><ul>{u.awaitingSignature.length === 0 && <li className="crm-muted">None.</li>}{u.awaitingSignature.map((w, i) => <li key={i}>{w.number} {w.title}: waiting on {w.waitingOn.join(", ")}</li>)}</ul>
          <h3>Renewal notice dates</h3><ul>{u.renewals.length === 0 && <li className="crm-muted">None.</li>}{u.renewals.map((r, i) => <li key={i}>{r.number} {r.title}: notice by {r.noticeBy}, ends {r.endDate}{r.autoRenew ? " (renews automatically)" : ""}</li>)}</ul>
        </>)}
      <h2>Analytics</h2>
      {a === null ? <p role="status">Loading…</p> : !a ? <p role="alert">Couldn't load.</p> : <p>{Object.entries(a.byStatus).map(([k, v]) => `${k.replaceAll("_", " ")} ${v}`).join(" · ") || "No contracts yet"} · signed {a.signed}{a.avgHoursToSign != null ? ` · about ${a.avgHoursToSign} hours from sending to fully signed` : ""} · {a.openObligations} open obligations ({a.overdueObligations} overdue)</p>}
    </section>
  );
}
