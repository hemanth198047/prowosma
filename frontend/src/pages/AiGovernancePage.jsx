import { useEffect, useState, useCallback } from "react";
import PageHeader from "../components/PageHeader";
import { useToast } from "../components/ToastContext";
import { apiErrorMessage } from "../utils/apiError";
import { getAiLimits, saveAiLimits, getAiUsage, getAiFeedbackSummary } from "../api/ops";
import AiSafetyControls from "../components/aigov/AiSafetyControls";
import AiPromptsAndEvals from "../components/aigov/AiPromptsAndEvals";
import "../styles/pages/crm.css";
import "../styles/pages/accounting.css";

const n = (v) => Number(v || 0).toLocaleString();

function Table({ title, rows, cols }) {
  return (
    <div style={{ marginTop: 20 }}>
      <h3>{title}</h3>
      {rows.length === 0 ? <p>Nothing yet.</p> : (
        <table className="acc-table" style={{ width: "100%" }}>
          <thead><tr>{cols.map((c) => <th key={c[0]} style={{ textAlign: "left" }}>{c[1]}</th>)}</tr></thead>
          <tbody>{rows.map((r, i) => <tr key={i}>{cols.map((c) => <td key={c[0]}>{typeof r[c[0]] === "number" ? n(r[c[0]]) : r[c[0]]}</td>)}</tr>)}</tbody>
        </table>
      )}
    </div>
  );
}

export default function AiGovernancePage() {
  const { show } = useToast();
  const [limits, setLimits] = useState(null);
  const [form, setForm] = useState({});
  const [usage, setUsage] = useState(null);
  const [fb, setFb] = useState(null);
  const [range, setRange] = useState({ from: "", to: "" });
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    try {
      const l = await getAiLimits();
      setLimits(l);
      setForm({ monthlyTokenCap: l.monthlyTokenCap, perUserMonthlyTokenCap: l.perUserMonthlyTokenCap ?? 0, redact: l.redact, retentionDays: l.retentionDays, priceInPerMillion: l.priceInPerMillion ?? "", priceOutPerMillion: l.priceOutPerMillion ?? "", currency: l.currency ?? "" });
      if (l.manager) {
        const params = {}; if (range.from) params.from = range.from; if (range.to) params.to = range.to;
        setUsage(await getAiUsage(params));
        setFb(await getAiFeedbackSummary());
      }
    } catch (e) { show(apiErrorMessage(e), "error"); }
  }, [range, show]);
  useEffect(() => { load(); }, [load]);

  const save = async (e) => {
    e.preventDefault(); setBusy(true);
    try { await saveAiLimits(form); show("AI settings saved", "success"); await load(); }
    catch (err) { show(apiErrorMessage(err), "error"); }
    finally { setBusy(false); }
  };
  const set = (k) => (e) => setForm({ ...form, [k]: e.target.type === "checkbox" ? e.target.checked : e.target.value });

  if (!limits) return <div className="crm-page"><PageHeader title="AI governance" /></div>;
  const cap = Number(limits.monthlyTokenCap);
  return (
    <div className="crm-page">
      <PageHeader title="AI governance" subtitle="Monthly budget, privacy masking, usage and answer ratings. Only token counts are stored, never prompts or answers." />
      <p>Used this month: <strong>{n(limits.usedThisMonth)}</strong> tokens{cap > 0 ? <> of {n(cap)} ({Math.round((limits.usedThisMonth / cap) * 100)}%)</> : " (no cap set)"}.</p>
      {limits.manager ? (
        <form onSubmit={save} style={{ display: "grid", gap: 10, maxWidth: 460 }}>
          <label>Monthly token cap (0 = no cap)<input type="number" min="0" value={form.monthlyTokenCap} onChange={set("monthlyTokenCap")} /></label>
          <label>Monthly token limit for each person (0 = none)<input type="number" min="0" value={form.perUserMonthlyTokenCap ?? 0} onChange={set("perUserMonthlyTokenCap")} /></label>
          <label><input type="checkbox" checked={!!form.redact} onChange={set("redact")} /> Mask emails, phone, card, Aadhaar and PAN numbers before sending text to the AI</label>
          <label>Keep usage records (days, 30 to 1095)<input type="number" min="30" max="1095" value={form.retentionDays} onChange={set("retentionDays")} /></label>
          <label>Input price per million tokens<input type="number" step="0.0001" min="0" value={form.priceInPerMillion} onChange={set("priceInPerMillion")} placeholder="from your provider's price list" /></label>
          <label>Output price per million tokens<input type="number" step="0.0001" min="0" value={form.priceOutPerMillion} onChange={set("priceOutPerMillion")} /></label>
          <label>Currency (3 letters)<input maxLength={3} value={form.currency} onChange={set("currency")} /></label>
          <button className="btn btn-primary" disabled={busy}>Save</button>
        </form>
      ) : <p>Only owners and admins can change these settings or see detailed usage.</p>}
      {limits.manager && <AiSafetyControls key={JSON.stringify([limits.killSwitch, limits.paidFallbackApproved, limits.routingMode, limits.injectionMode, limits.cacheEnabled])} limits={limits} onChanged={load} />}
      {limits.manager && <AiPromptsAndEvals />}
      {limits.manager && usage && (
        <>
          <div style={{ marginTop: 24, display: "flex", gap: 8, alignItems: "end" }}>
            <label>From<input type="date" value={range.from} onChange={(e) => setRange({ ...range, from: e.target.value })} /></label>
            <label>To<input type="date" value={range.to} onChange={(e) => setRange({ ...range, to: e.target.value })} /></label>
          </div>
          <p>{n(usage.calls)} calls ({n(usage.failedCalls)} failed), {n(usage.inputTokens)} tokens in, {n(usage.outputTokens)} out.
            {usage.estimatedCost != null ? <> Estimated cost: <strong>{usage.estimatedCost} {usage.currency || ""}</strong> (from the prices you entered).</> : " Enter prices above to see an estimated cost."}</p>
          <Table title="By feature" rows={usage.byFeature} cols={[["name", "Feature"], ["calls", "Calls"], ["inputTokens", "Tokens in"], ["outputTokens", "Tokens out"]]} />
          <Table title="By model" rows={usage.byModel} cols={[["name", "Model"], ["calls", "Calls"], ["inputTokens", "Tokens in"], ["outputTokens", "Tokens out"]]} />
          <Table title="By day" rows={usage.byDay} cols={[["name", "Day"], ["calls", "Calls"], ["inputTokens", "Tokens in"], ["outputTokens", "Tokens out"]]} />
        </>
      )}
      {limits.manager && fb && (
        <>
          <Table title="Answer ratings" rows={fb.byFeature} cols={[["feature", "Feature"], ["up", "Helpful"], ["down", "Not helpful"]]} />
          <Table title="Recent complaints" rows={fb.recentComplaints} cols={[["feature", "Feature"], ["comment", "Comment"], ["at", "When"]]} />
        </>
      )}
    </div>
  );
}
