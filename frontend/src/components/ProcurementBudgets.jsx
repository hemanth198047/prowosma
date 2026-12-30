import { useCallback, useEffect, useState } from "react";
import { addPrcBudget, disablePortalUser, getPortalSettings, getPortalUsers, getPrcBudgets, getPrcBudgetSettings, invitePortalUser, savePortalSettings, savePrcBudgetSettings, voidPrcBudget } from "../api/ops";
import { useToast } from "./ToastContext";

const errText = (e, fallback) => e?.response?.data?.message || fallback;

/** Budget lines for purchasing: what is reserved by approved orders, what was used, what is left. */
export function BudgetPanel() {
  const { show } = useToast();
  const [lines, setLines] = useState(null);
  const [policy, setPolicy] = useState("RECEIPT");
  const blank = { name: "", fromMonth: "", toMonth: "", currency: "INR", amount: "", department: "", costCentre: "", category: "", project: "" };
  const [f, setF] = useState(blank);
  const load = useCallback(async () => { try { const [l, s] = await Promise.all([getPrcBudgets(), getPrcBudgetSettings()]); setLines(l); setPolicy(s.consumeOn); } catch { setLines(null); } }, []);
  useEffect(() => { load(); }, [load]);
  const act = async (fn, ok) => { try { await fn(); show(ok, "success"); load(); return true; } catch (e) { show(errText(e, "That didn't work."), "error"); return false; } };
  if (!lines) return null;
  const dims = (b) => ["department", "costCentre", "category", "project"].filter((k) => b[k]).map((k) => `${k}: ${b[k]}`).join(", ") || "all purchases";
  return <section aria-label="Purchasing budgets">
    <h3>Purchasing budgets</h3>
    <p className="muted">An order that matches a budget line below reserves its amount when it is approved, and can't be approved if it doesn't fit (a finance approver can approve it with a reason). Orders matching no line are not checked.</p>
    <label>Budget is used up when<select aria-label="Budget is used up when" value={policy} onChange={(e) => act(() => savePrcBudgetSettings({ consumeOn: e.target.value }), "Saved.")}><option value="RECEIPT">goods are received</option><option value="INVOICE">the supplier invoice is booked</option></select></label>
    <form className="crm-panel acc-form-grid" aria-label="New budget line" onSubmit={async (e) => { e.preventDefault(); if (await act(() => addPrcBudget(f), "Budget line added.")) setF(blank); }}>
      <label>Name<input required maxLength={100} value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></label>
      <label>From month<input required type="month" value={f.fromMonth} onChange={(e) => setF({ ...f, fromMonth: e.target.value })} /></label>
      <label>To month<input required type="month" value={f.toMonth} onChange={(e) => setF({ ...f, toMonth: e.target.value })} /></label>
      <label>Currency<input required maxLength={3} value={f.currency} onChange={(e) => setF({ ...f, currency: e.target.value })} /></label>
      <label>Amount<input required inputMode="decimal" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} /></label>
      <label>Department (optional)<input value={f.department} onChange={(e) => setF({ ...f, department: e.target.value })} /></label>
      <label>Cost centre (optional)<input value={f.costCentre} onChange={(e) => setF({ ...f, costCentre: e.target.value })} /></label>
      <label>Item category (optional)<input value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })} /></label>
      <label>Project (optional)<input value={f.project} onChange={(e) => setF({ ...f, project: e.target.value })} /></label>
      <button className="btn" type="submit">Add budget line</button>
    </form>
    {lines.length === 0 ? <p className="muted">No budget lines yet.</p> : <table className="crm-table" aria-label="Budget lines"><thead><tr><th>Name</th><th>Applies to</th><th>Period</th><th className="acc-num">Amount</th><th className="acc-num">Reserved</th><th className="acc-num">Used</th><th className="acc-num">Left</th><th /></tr></thead>
      <tbody>{lines.filter((b) => b.status !== "VOID").map((b) => <tr key={b.id}><td>{b.name}</td><td>{dims(b)}</td><td>{b.fromMonth} to {b.toMonth}</td><td className="acc-num">{b.amount} {b.currency}</td><td className="acc-num">{b.reserved}</td><td className="acc-num">{b.consumed}</td><td className="acc-num">{b.remaining}</td>
        <td><button className="btn btn-secondary" type="button" onClick={() => act(() => voidPrcBudget(b.id), "Budget line removed.")}>Remove</button></td></tr>)}</tbody></table>}
  </section>;
}

/** Supplier portal access: invite a person at an approved supplier, see who has access, cut it off. The link is shown once and is not e-mailed from here. */
export function PortalPanel({ suppliers }) {
  const { show } = useToast();
  const [sid, setSid] = useState("");
  const [email, setEmail] = useState("");
  const [users, setUsers] = useState([]);
  const [link, setLink] = useState("");
  const [requireMfa, setRequireMfa] = useState(false);
  useEffect(() => { getPortalSettings().then((s) => setRequireMfa(!!s.requireMfa)).catch(() => {}); }, []);
  const loadUsers = useCallback(async (id) => { try { setUsers(id ? await getPortalUsers(id) : []); } catch { setUsers([]); } }, []);
  useEffect(() => { loadUsers(sid); }, [sid, loadUsers]);
  const act = async (fn, ok) => { try { const r = await fn(); show(ok, "success"); loadUsers(sid); return r; } catch (e) { show(errText(e, "That didn't work."), "error"); return null; } };
  return <section aria-label="Supplier portal access">
    <h3>Supplier portal access</h3>
    <p className="muted">Suppliers you invite can sign in to see the requests for quotation they were invited to, send their quote, and see their own orders. Nothing is e-mailed from here: copy the link and send it yourself.</p>
    <label><input type="checkbox" checked={requireMfa} onChange={async (e) => { const v = e.target.checked; if (await act(() => savePortalSettings({ requireMfa: v }), "Saved.")) setRequireMfa(v); }} /> Require an authenticator code for every supplier user</label>
    <form className="crm-panel acc-form-grid" aria-label="Invite a supplier user" onSubmit={async (e) => { e.preventDefault(); const r = await act(() => invitePortalUser(sid, email), "Invitation created."); if (r) { setLink(window.location.origin + r.invite.path); setEmail(""); } }}>
      <label>Supplier<select required value={sid} onChange={(e) => { setSid(e.target.value); setLink(""); }}><option value="">Choose…</option>{suppliers.filter((s) => s.status === "APPROVED").map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</select></label>
      <label>Person's e-mail<input required type="email" value={email} onChange={(e) => setEmail(e.target.value)} /></label>
      <button className="btn" type="submit">Create invitation link</button>
    </form>
    {link && <p role="status">Send this link to the supplier. It works once, for 7 days, and can't be shown again: <code>{link}</code></p>}
    {users.length > 0 && <table className="crm-table" aria-label="Portal users"><thead><tr><th>E-mail</th><th>Status</th><th>Authenticator</th><th>Last sign-in</th><th /></tr></thead>
      <tbody>{users.map((u) => <tr key={u.id}><td>{u.email}</td><td>{u.status}</td><td>{u.totpEnabled ? "On" : "Off"}</td><td>{u.lastLoginAt ? String(u.lastLoginAt).slice(0, 16).replace("T", " ") : "—"}</td>
        <td>{u.status !== "DISABLED" && <button className="btn btn-secondary" type="button" onClick={() => act(() => disablePortalUser(sid, u.id), "Access removed.")}>Remove access</button>}</td></tr>)}</tbody></table>}
  </section>;
}
