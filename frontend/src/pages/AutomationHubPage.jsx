import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { createRuleFromTemplate, duplicateRule, getRuleAnalytics, getRuleTemplates, setRuleLimit } from "../api/ops";
import PageHeader from "../components/PageHeader";
import { useToast } from "../components/ToastContext";
import { apiErrorMessage } from "../utils/apiError";
import "../styles/pages/crm.css";
import "../styles/pages/accounting.css";

/** Ready-made rules, copying a rule, and how the rules are doing. Rules themselves are edited on the Automations page. */
export default function AutomationHubPage() {
  const { show } = useToast();
  const [tab, setTab] = useState("templates");
  const [templates, setTemplates] = useState([]);
  const [stats, setStats] = useState(null);
  const fail = (e) => show(apiErrorMessage(e, "That didn't work."), "error");
  const load = useCallback(async () => { try { setTemplates(await getRuleTemplates()); setStats(await getRuleAnalytics()); } catch (e) { fail(e); } }, []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);
  return (
    <div className="acc-page">
      <PageHeader title="Automation hub" description="Start from a ready-made rule, copy one, and see which rules run or fail. Rules react to tasks being created or changing status, to a schedule and to incoming webhooks." />
      <p><Link to="/automations">Open the rule editor</Link></p>
      <div role="tablist" aria-label="Sections">{[["templates", "Ready-made rules"], ["monitor", "Monitoring"]].map(([k, l]) => <button key={k} role="tab" aria-selected={tab === k} type="button" className="btn" onClick={() => setTab(k)}>{l}</button>)}</div>
      {tab === "templates" && <ul>{templates.map((t) => <li key={t.key}><strong>{t.name}</strong>. {t.description} <button className="btn" type="button" onClick={async () => { try { await createRuleFromTemplate(t.key); show("Created, switched off. Turn it on in the rule editor.", "success"); load(); } catch (e) { fail(e); } }}>Add</button></li>)}</ul>}
      {tab === "monitor" && (!stats ? <p role="status">Loading…</p> : <>
        <p>{stats.totalRuns} runs, {stats.totalFailures} failures across all rules.</p>
        {stats.rules.length === 0 ? <p className="muted">No rules yet.</p> :
          <table className="crm-table"><thead><tr><th>Rule</th><th>Trigger</th><th className="acc-num">Runs</th><th className="acc-num">Failures</th><th>Last run</th><th>Hourly limit</th><th /></tr></thead>
            <tbody>{stats.rules.map((r) => <tr key={r.id}><td>{r.name}{r.enabled ? "" : " (off)"}{r.recentFailures.length > 0 && <div className="muted">Recent: {r.recentFailures.map((f) => f.message).join("; ")}</div>}</td><td>{r.trigger}</td><td className="acc-num">{r.runs}</td><td className="acc-num">{r.failures}{r.failurePercent != null ? ` (${r.failurePercent}%)` : ""}</td><td>{r.lastRunAt ? new Date(r.lastRunAt).toLocaleString() : "never"}</td>
              <td><button type="button" className="btn-link" onClick={async () => { const v = window.prompt("Most runs per hour", String(r.maxRunsPerHour)); if (v) { try { await setRuleLimit(r.id, Number(v)); load(); } catch (e) { fail(e); } } }}>{r.maxRunsPerHour} / hour</button></td>
              <td><button className="btn" type="button" onClick={async () => { try { await duplicateRule(r.id); show("Copied, switched off.", "success"); load(); } catch (e) { fail(e); } }}>Copy</button></td></tr>)}</tbody></table>}
      </>)}
    </div>
  );
}
