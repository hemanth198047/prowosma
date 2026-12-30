import { useCallback, useEffect, useState } from "react";
import PageHeader from "../components/PageHeader";
import { useToast } from "../components/ToastContext";
import { apiErrorMessage } from "../utils/apiError";
import { getAiActions, cancelAiAction, rollbackAiAction, getAiActionPolicy, saveAiActionPolicy } from "../api/approvals";
import "../styles/pages/crm.css";
import "../styles/pages/accounting.css";

const list = (v) => (Array.isArray(v) ? v : []);
const LEVELS = { 1: "1 · Read-only, drafts", 2: "2 · Record changes (you or the owner confirm)", 3: "3 · Manager or designated authority", 4: "4 · Specialist or two people" };
const words = (s) => String(s || "").toLowerCase().replace(/_/g, " ");

/** What the AI has proposed, how each action stands, and (for administrators) the policy that decides who must approve what. */
export default function AiActionsPage() {
  const { show } = useToast();
  const [tab, setTab] = useState("actions");
  const [actions, setActions] = useState([]);
  const [policy, setPolicy] = useState(null);
  const [form, setForm] = useState({});
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    try {
      const [a, p] = await Promise.all([getAiActions(), getAiActionPolicy()]);
      setActions(list(a)); setPolicy(p && typeof p === "object" ? p : null);
      if (p && typeof p === "object") setForm({ autoExecuteReadOnly: !!p.autoExecuteReadOnly, bulkLimit: p.bulkLimit, expiryHours: p.expiryHours, escalateAfterHours: p.escalateAfterHours, rules: Object.fromEntries(list(p.actions).map((r) => [r.key, { level: r.level, enabled: r.enabled, monetaryThreshold: r.monetaryThreshold ?? "", authorityEmails: list(r.authorityEmails).join(", ") }])) });
      setError("");
    } catch (e) { setError(apiErrorMessage(e, "Could not load AI actions.")); }
  }, []);
  useEffect(() => { load(); }, [load]);

  const run = async (fn, ok) => { setBusy(true); try { await fn(); show(ok, "success"); await load(); } catch (e) { show(apiErrorMessage(e, "That didn't go through."), "error"); } finally { setBusy(false); } };
  const setRule = (key, patch) => setForm({ ...form, rules: { ...form.rules, [key]: { ...form.rules[key], ...patch } } });
  const savePolicy = () => run(() => saveAiActionPolicy({
    autoExecuteReadOnly: form.autoExecuteReadOnly, bulkLimit: Number(form.bulkLimit), expiryHours: Number(form.expiryHours), escalateAfterHours: Number(form.escalateAfterHours),
    actions: Object.fromEntries(Object.entries(form.rules || {}).map(([k, r]) => [k, { level: Number(r.level), enabled: r.enabled, monetaryThreshold: r.monetaryThreshold === "" ? null : r.monetaryThreshold, authorityEmails: String(r.authorityEmails || "").split(",").map((x) => x.trim()).filter(Boolean) }])),
  }), "Policy saved.");

  return (
    <div className="page-container">
      <PageHeader title="AI actions" subtitle="Actions the AI proposes for you, who approves them, and what changed." />
      {error && <p role="alert" className="crm-error">{error}</p>}
      <div role="tablist" style={{ display: "flex", gap: 8, margin: "12px 0" }}>
        <button role="tab" aria-selected={tab === "actions"} className={tab === "actions" ? "btn-primary" : "btn-secondary"} onClick={() => setTab("actions")}>Proposals</button>
        <button role="tab" aria-selected={tab === "policy"} className={tab === "policy" ? "btn-primary" : "btn-secondary"} onClick={() => setTab("policy")}>AI action policy</button>
      </div>

      {tab === "actions" && (actions.length === 0 ? <p>The AI hasn't proposed anything yet.</p> : actions.map((a) => (
        <section key={a.id} aria-label={a.preview?.action || a.type} style={{ border: "1px solid var(--border, #ddd)", borderRadius: 8, padding: 12, margin: "10px 0" }}>
          <h3 style={{ margin: 0 }}>{a.preview?.action || a.type} · level {a.level} · {words(a.status)}</h3>
          <p style={{ margin: "4px 0" }}>{a.justification}</p>
          {list(a.preview?.changes).map((c, i) => <div key={i}>{c.record}: {c.field} '{c.from}' → '{c.to}'</div>)}
          {a.preview?.impact && <p>{a.preview.impact}</p>}
          {a.statusDetail && <p role="note">{a.statusDetail}</p>}
          {a.result && <p>{a.result}</p>}
          <div style={{ display: "flex", gap: 8 }}>
            {a.status === "AWAITING_APPROVAL" && <button className="btn-secondary" disabled={busy} onClick={() => run(() => cancelAiAction(a.id, ""), "Cancelled.")}>Cancel</button>}
            {a.status === "EXECUTED" && list(a.applied).length > 0 && <button className="btn-secondary" disabled={busy} onClick={() => run(() => rollbackAiAction(a.id), "Undone.")}>Undo</button>}
          </div>
        </section>
      )))}

      {tab === "policy" && (!policy ? <p>The policy isn't available.</p> : (
        <section aria-label="AI action policy" style={{ display: "grid", gap: 12, maxWidth: 760 }}>
          <p>Only administrators can change this. The AI can never change it, approve its own actions, or run an action marked prohibited: {list(policy.prohibited).join(", ")}.</p>
          <label><input type="checkbox" checked={!!form.autoExecuteReadOnly} onChange={(e) => setForm({ ...form, autoExecuteReadOnly: e.target.checked })} /> Level 1 (read-only, drafts) runs at once</label>
          <label>Bulk limit (more records than this needs level 3)<input type="number" min="1" value={form.bulkLimit ?? ""} onChange={(e) => setForm({ ...form, bulkLimit: e.target.value })} /></label>
          <label>Expire a proposal after (hours)<input type="number" min="1" value={form.expiryHours ?? ""} onChange={(e) => setForm({ ...form, expiryHours: e.target.value })} /></label>
          <label>Escalate after (hours)<input type="number" min="1" value={form.escalateAfterHours ?? ""} onChange={(e) => setForm({ ...form, escalateAfterHours: e.target.value })} /></label>
          {list(policy.actions).map((r) => (
            <fieldset key={r.key} style={{ border: "1px solid var(--border, #ddd)", padding: 10 }}>
              <legend>{r.title}</legend>
              <label>Level<select value={form.rules?.[r.key]?.level ?? r.level} onChange={(e) => setRule(r.key, { level: e.target.value })}>{[1, 2, 3, 4].filter((l) => r.readOnly || l >= 2).map((l) => <option key={l} value={l}>{LEVELS[l]}</option>)}</select></label>
              <label><input type="checkbox" checked={form.rules?.[r.key]?.enabled ?? true} onChange={(e) => setRule(r.key, { enabled: e.target.checked })} /> Allowed</label>
              {!r.readOnly && <label>Amount that needs level 3 or more<input value={form.rules?.[r.key]?.monetaryThreshold ?? ""} onChange={(e) => setRule(r.key, { monetaryThreshold: e.target.value })} /></label>}
              {!r.readOnly && <label>Approvers for levels 3 and 4 (e-mails, comma separated; empty: the person's manager, then administrators)<input value={form.rules?.[r.key]?.authorityEmails ?? ""} onChange={(e) => setRule(r.key, { authorityEmails: e.target.value })} /></label>}
            </fieldset>
          ))}
          <div><button className="btn-primary" disabled={busy} onClick={savePolicy}>Save policy</button></div>
        </section>
      ))}
    </div>
  );
}
