import { useCallback, useEffect, useState } from "react";
import { getSupportConfig, saveSupportConfig, supportPortalUsers, supportInvite, supportUserEnabled, supportCatalog, supportSaveItem,
  supportItsmList, supportItsmCreate, supportItsmUpdate, supportItsmMove, supportItsmDecide, supportChats, supportChat, supportChatClaim,
  supportChatReply, supportChatEnd, supportChatTicket, listRecords } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import MailboxPanel from "./MailboxPanel";
import DeskRulesPanel from "./DeskRulesPanel";
import { setCompanyView } from "../../api/crmMailbox";

const NEXT = {
  INCIDENT: { NEW: ["INVESTIGATING", "MITIGATED", "RESOLVED"], INVESTIGATING: ["MITIGATED", "RESOLVED"], MITIGATED: ["INVESTIGATING", "RESOLVED"], RESOLVED: ["CLOSED", "INVESTIGATING"] },
  PROBLEM: { NEW: ["ANALYSIS"], ANALYSIS: ["KNOWN_ERROR", "RESOLVED"], KNOWN_ERROR: ["RESOLVED", "ANALYSIS"], RESOLVED: ["CLOSED", "ANALYSIS"] },
  CHANGE: { DRAFT: ["SUBMITTED", "CANCELLED"], SUBMITTED: ["DRAFT"], APPROVED: ["SCHEDULED", "CANCELLED"], SCHEDULED: ["IMPLEMENTING", "CANCELLED"], IMPLEMENTING: ["COMPLETED", "FAILED"], REJECTED: ["DRAFT"], COMPLETED: ["CLOSED"], FAILED: ["CLOSED"] },
};

const iso = (v) => (v ? new Date(v).toISOString() : "");
/** Builds the request body; for a change the local date-times become UTC and the asset list is split. */
function changeBody(type, nr) {
  if (type !== "CHANGE") return { type, title: nr.title, description: nr.description };
  const { assets, ...rest } = nr;
  return { type, ...rest, plannedStart: iso(nr.plannedStart), plannedEnd: iso(nr.plannedEnd), affectedAssets: String(assets || "").split(",").map((x) => x.trim()).filter(Boolean) };
}

/** Support hub: customer portal, mail intake, service catalog, incident / problem / change records, and live chats. */
export default function SupportHubView() {
  const { show } = useToast();
  const [tab, setTab] = useState("settings");
  const [cfg, setCfg] = useState(null);
  const [denied, setDenied] = useState("");
  const [secret, setSecret] = useState("");
  const [mailbox, setMailbox] = useState("");
  const [approvers, setApprovers] = useState("");
  const [users, setUsers] = useState([]);
  const [cq, setCq] = useState("");
  const [found, setFound] = useState([]);
  const [invited, setInvited] = useState(null);
  const [items, setItems] = useState([]);
  const [ni, setNi] = useState({ name: "", description: "", questions: "" });
  const [type, setType] = useState("INCIDENT");
  const [records, setRecords] = useState([]);
  const EMPTY_NR = { title: "", description: "", risk: "LOW", plannedStart: "", plannedEnd: "", rollbackPlan: "", assets: "", emergency: false, emergencyReason: "" };
  const [nr, setNr] = useState(EMPTY_NR);
  const [chats, setChats] = useState([]);
  const [openChat, setOpenChat] = useState(null);
  const [say, setSay] = useState("");
  const fail = (e, fb) => show(apiErrorMessage(e, fb), "error");

  const loadCfg = useCallback(async () => {
    try { const c = await getSupportConfig(); setCfg(c); setMailbox(c.mailboxAddress || ""); setApprovers((c.changeApprovers || []).join(", ")); }
    catch (e) { setDenied(apiErrorMessage(e, "Couldn't load the support hub.")); }
  }, []);
  useEffect(() => { loadCfg(); }, [loadCfg]);
  useEffect(() => { if (tab === "people") supportPortalUsers().then(setUsers).catch(() => setUsers([])); }, [tab]);
  useEffect(() => { if (tab === "catalog") supportCatalog().then(setItems).catch(() => setItems([])); }, [tab]);
  useEffect(() => { if (tab === "records") supportItsmList(type).then((p) => setRecords(p.items || [])).catch(() => setRecords([])); }, [tab, type]);
  const loadChats = useCallback(() => supportChats().then(setChats).catch(() => setChats([])), []);
  useEffect(() => { if (tab !== "chats") return undefined; loadChats(); const t = setInterval(loadChats, 5000); return () => clearInterval(t); }, [tab, loadChats]);

  if (denied) return <div className="crm-page"><div role="alert" className="empty-state"><p>{denied}</p></div></div>;
  if (!cfg) return <div className="crm-page" role="status">Loading…</div>;

  const save = async (b, ok = "Saved.") => { try { const r = await saveSupportConfig(b); if (r.inboundSecret) setSecret(r.inboundSecret); setCfg(r); show(ok, "success"); } catch (e) { fail(e, "Couldn't save."); } };

  return <div className="crm-page">
    <h1>Support hub</h1>
    <div role="tablist">{[["settings", "Portal and mail"], ["people", "Portal people"], ["catalog", "Service catalog"], ["records", "Incidents, problems, changes"], ["chats", "Live chats"]].map(([k, l]) => <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? "btn-primary" : "btn-secondary"} onClick={() => setTab(k)}>{l}</button>)}</div>

    {tab === "settings" && <section>
      <label><input type="checkbox" checked={cfg.portalEnabled} onChange={(e) => save({ portalEnabled: e.target.checked })} /> Customer portal (customers sign in with their own login)</label>
      {cfg.portalPath && <p>Portal address: <code>{window.location.origin}{cfg.portalPath}</code></p>}
      <label><input type="checkbox" checked={cfg.chatEnabled} onChange={(e) => save({ chatEnabled: e.target.checked })} /> Live chat in the portal</label>
      <label><input type="checkbox" checked={cfg.chatbotEnabled} onChange={(e) => save({ chatbotEnabled: e.target.checked })} /> Offer the automated helper (off by default; each customer still has to choose it, and it answers only from published portal articles)</label>
      <h2>Support mailbox</h2>
      <p>{cfg.connectorNote}</p>
      <label>Mailbox address<input value={mailbox} onChange={(e) => setMailbox(e.target.value)} placeholder="support@your-company.com" /></label>
      <button type="button" className="btn-secondary" onClick={() => save({ mailboxAddress: mailbox }, "Mailbox address saved.")}>Save address</button>
      <label><input type="checkbox" checked={cfg.inboundEnabled} disabled={!cfg.mailboxAddress} onChange={(e) => save({ inboundEnabled: e.target.checked })} /> Accept messages from the mailbox as tickets</label>
      {cfg.inboundPath && <p>Intake address for the connector: <code>{cfg.inboundPath}</code> (send the secret in the X-Inbound-Secret header)</p>}
      {secret && <p role="status">Intake secret, shown only now: <code>{secret}</code></p>}
      {cfg.inboundEnabled && <button type="button" className="btn-secondary" onClick={() => save({ rotateInboundSecret: true }, "New secret made.")}>Make a new secret</button>}
      <MailboxPanel />
      <DeskRulesPanel />
      <h2>Change approvals</h2>
      <label>People who approve changes (comma separated)<input value={approvers} onChange={(e) => setApprovers(e.target.value)} /></label>
      <button type="button" className="btn-secondary" onClick={() => save({ changeApprovers: approvers.split(",").map((x) => x.trim()).filter(Boolean) }, "Approvers saved.")}>Save approvers</button>
    </section>}

    {tab === "people" && <section>
      <label>Find a contact to invite<input value={cq} onChange={(e) => setCq(e.target.value)} /></label>
      <button type="button" className="btn-secondary" onClick={async () => { try { const r = await listRecords("contacts", { q: cq, size: 8 }); setFound(r.items || []); } catch (e) { fail(e, "Search failed."); } }}>Search</button>
      <ul>{found.map((c) => <li key={c.id}>{c.displayName || c.firstName} {(c.emails || [])[0]} <button type="button" className="btn-secondary" onClick={async () => { try { const r = await supportInvite(c.id); setInvited(r); setUsers(await supportPortalUsers()); } catch (e) { fail(e, "Couldn't invite."); } }}>Invite</button></li>)}</ul>
      {invited && <p role="status">{invited.emailed ? `Invitation e-mailed to ${invited.email}.` : `Not e-mailed to ${invited.email}.`} Link (shown only now): <code>{window.location.origin}{invited.path}</code></p>}
      <table><thead><tr><th>E-mail</th><th>Status</th><th>Last sign-in</th><th>Company view</th><th /></tr></thead><tbody>{users.map((u) => <tr key={u.id}><td>{u.email}</td><td>{u.status}</td><td>{u.lastLoginAt || "never"}</td>
        <td><label><input type="checkbox" checked={!!u.seeCompany} onChange={async (e) => { try { await setCompanyView(u.id, e.target.checked); setUsers(await supportPortalUsers()); } catch (x) { fail(x, "Couldn't change that."); } }} /> Sees colleagues' requests</label></td>
        <td><button type="button" className="btn-secondary" onClick={async () => { try { await supportUserEnabled(u.id, u.status === "DISABLED"); setUsers(await supportPortalUsers()); } catch (e) { fail(e, "Couldn't change that."); } }}>{u.status === "DISABLED" ? "Enable" : "Disable"}</button></td></tr>)}</tbody></table>
    </section>}

    {tab === "catalog" && <section>
      <ul>{items.map((i) => <li key={i.id}><strong>{i.name}</strong> ({i.status}) {i.fields.length} question(s) <button type="button" className="btn-secondary" onClick={async () => { try { await supportSaveItem(i.id, { status: i.status === "ACTIVE" ? "RETIRED" : "ACTIVE" }); setItems(await supportCatalog()); } catch (e) { fail(e, "Couldn't change that."); } }}>{i.status === "ACTIVE" ? "Retire" : "Restore"}</button></li>)}</ul>
      <h2>New service</h2>
      <label>Name<input value={ni.name} onChange={(e) => setNi({ ...ni, name: e.target.value })} /></label>
      <label>Description<input value={ni.description} onChange={(e) => setNi({ ...ni, description: e.target.value })} /></label>
      <label>Questions, one per line (add * for required, :a|b for a choice)<textarea value={ni.questions} onChange={(e) => setNi({ ...ni, questions: e.target.value })} placeholder={"Model*:Air|Pro\nQuantity*\nNotes"} /></label>
      <button type="button" className="btn-primary" disabled={!ni.name.trim()} onClick={async () => {
        const fields = ni.questions.split("\n").map((l) => l.trim()).filter(Boolean).map((l) => { const [lab, opts] = l.split(":"); const required = lab.trim().endsWith("*"); const label = lab.replace("*", "").trim(); return opts ? { label, required, type: "CHOICE", options: opts.split("|").map((x) => x.trim()) } : { label, required }; });
        try { await supportSaveItem(null, { name: ni.name, description: ni.description, fields }); setNi({ name: "", description: "", questions: "" }); setItems(await supportCatalog()); show("Service added.", "success"); } catch (e) { fail(e, "Couldn't add it."); }
      }}>Add service</button>
    </section>}

    {tab === "records" && <section>
      <div>{["INCIDENT", "PROBLEM", "CHANGE"].map((t) => <button key={t} type="button" className={type === t ? "btn-primary" : "btn-secondary"} onClick={() => setType(t)}>{t.charAt(0) + t.slice(1).toLowerCase()}s</button>)}</div>
      <ul>{records.map((r) => <li key={r.id}><strong>{r.number}</strong> {r.title} — {r.status}
        {(NEXT[r.type][r.status] || []).map((s) => <button key={s} type="button" className="btn-secondary" onClick={async () => { try { await supportItsmMove(r.id, s); setRecords((await supportItsmList(type)).items || []); } catch (e) { fail(e, "Couldn't move it."); } }}>{s.replace("_", " ")}</button>)}
        {r.type === "CHANGE" && r.status === "SUBMITTED" && <> <button type="button" className="btn-primary" onClick={async () => { try { await supportItsmDecide(r.id, "APPROVE"); setRecords((await supportItsmList(type)).items || []); } catch (e) { fail(e, "Couldn't approve."); } }}>Approve</button>
          <button type="button" className="btn-secondary" onClick={async () => { const note = window.prompt("Why are you rejecting this change?"); if (!note) return; try { await supportItsmDecide(r.id, "REJECT", note); setRecords((await supportItsmList(type)).items || []); } catch (e) { fail(e, "Couldn't reject."); } }}>Reject</button></>}
        {r.type === "CHANGE" && r.emergency && <small> emergency: {r.emergencyReason}</small>}
        {r.type === "CHANGE" && Array.isArray(r.conflicts) && r.conflicts.length > 0 && <small role="alert"> clashes with {r.conflicts.join("; ")}</small>}
        {r.type === "CHANGE" && r.approvals.length > 0 && <small> approvals: {r.approvals.map((a) => `${a.email} ${a.decision.toLowerCase()}d`).join(", ")}</small>}
        {r.status !== "CLOSED" && <button type="button" className="btn-secondary" onClick={async () => { const t = window.prompt(r.type === "PROBLEM" ? "Root cause, then resolution separated by |" : "Resolution / note"); if (t == null) return; const [a, b] = t.split("|"); try { await supportItsmUpdate(r.id, r.type === "PROBLEM" ? { rootCause: (a || "").trim(), resolution: (b || "").trim() } : { resolution: t }); setRecords((await supportItsmList(type)).items || []); } catch (e) { fail(e, "Couldn't save."); } }}>Add details</button>}
      </li>)}</ul>
      <h2>New {type.toLowerCase()}</h2>
      <label>Title<input value={nr.title} onChange={(e) => setNr({ ...nr, title: e.target.value })} /></label>
      <label>Description<textarea value={nr.description} onChange={(e) => setNr({ ...nr, description: e.target.value })} /></label>
      {type === "CHANGE" && <>
        <label>Risk<select value={nr.risk} onChange={(e) => setNr({ ...nr, risk: e.target.value })}>{["LOW", "MEDIUM", "HIGH"].map((x) => <option key={x}>{x}</option>)}</select></label>
        <label>Planned start<input type="datetime-local" value={nr.plannedStart} onChange={(e) => setNr({ ...nr, plannedStart: e.target.value })} /></label>
        <label>Planned end<input type="datetime-local" value={nr.plannedEnd} onChange={(e) => setNr({ ...nr, plannedEnd: e.target.value })} /></label>
        <label>Rollback plan<textarea value={nr.rollbackPlan} onChange={(e) => setNr({ ...nr, rollbackPlan: e.target.value })} /></label>
        <label>What it touches (servers, systems or asset numbers, comma separated)<input value={nr.assets} onChange={(e) => setNr({ ...nr, assets: e.target.value })} /></label>
        <label><input type="checkbox" checked={nr.emergency} onChange={(e) => setNr({ ...nr, emergency: e.target.checked })} /> Emergency change (may be planned inside a freeze; needs extra approvals)</label>
        {nr.emergency && <label>Why it can't wait<input value={nr.emergencyReason} onChange={(e) => setNr({ ...nr, emergencyReason: e.target.value })} /></label>}
      </>}
      <button type="button" className="btn-primary" disabled={!nr.title.trim()} onClick={async () => { try { await supportItsmCreate(changeBody(type, nr)); setNr(EMPTY_NR); setRecords((await supportItsmList(type)).items || []); } catch (e) { fail(e, "Couldn't create it."); } }}>Create</button>
    </section>}

    {tab === "chats" && <section>
      {chats.length === 0 ? <p>No open chats.</p> : <ul>{chats.map((c) => <li key={c.id}><button type="button" className="link" onClick={async () => setOpenChat(await supportChat(c.id))}>{c.name}</button> — {c.status}{c.agentEmail ? ` (${c.agentEmail})` : ""}</li>)}</ul>}
      {openChat && <div><h2>{openChat.name}</h2>
        {openChat.messages.map((m) => <p key={m.n}><strong>{m.from === "VISITOR" ? openChat.name : m.author}:</strong> {m.body}</p>)}
        {openChat.status === "WAITING" && <button type="button" className="btn-primary" onClick={async () => { try { setOpenChat(await supportChatClaim(openChat.id)); loadChats(); } catch (e) { fail(e, "Couldn't take it."); } }}>Take this chat</button>}
        {openChat.status === "ACTIVE" && <><input aria-label="Reply" value={say} onChange={(e) => setSay(e.target.value)} /><button type="button" className="btn-primary" onClick={async () => { try { setOpenChat(await supportChatReply(openChat.id, say)); setSay(""); } catch (e) { fail(e, "Couldn't send."); } }}>Send</button></>}
        {!openChat.ticketId && <button type="button" className="btn-secondary" onClick={async () => { try { const r = await supportChatTicket(openChat.id); show(`Ticket ${r.number} created.`, "success"); setOpenChat(await supportChat(openChat.id)); } catch (e) { fail(e, "Couldn't make a ticket."); } }}>Turn into a ticket</button>}
        {openChat.status !== "CLOSED" && <button type="button" className="btn-secondary" onClick={async () => { setOpenChat(await supportChatEnd(openChat.id)); loadChats(); }}>End chat</button>}
      </div>}
    </section>}
  </div>;
}
