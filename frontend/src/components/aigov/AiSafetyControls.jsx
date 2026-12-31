import { useState } from "react";
import { useToast } from "../ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import { saveAiLimits, setAiKillSwitch, setAiPaidFallback, getAiCache, clearAiCache } from "../../api/ops";

/** Kill switch, spending ceiling, injection protection, answer cache and free-first routing. Managers only. */
export default function AiSafetyControls({ limits, onChanged }) {
  const { show } = useToast();
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  const [f, setF] = useState({
    monthlyBudget: limits.monthlyBudget ?? "",
    perServiceMonthlyTokenCap: limits.perServiceMonthlyTokenCap ?? 0,
    injectionMode: limits.injectionMode || "FLAG",
    cacheEnabled: !!limits.cacheEnabled,
    cacheHours: limits.cacheHours ?? 24,
    routingMode: limits.routingMode || "DEFAULT",
    freeTargets: (limits.freeTargets || []).join(", "),
    featureRoutes: Object.entries(limits.featureRoutes || {}).map(([k, v]) => `${k}=${v}`).join(", "),
  });
  const [cacheInfo, setCacheInfo] = useState(null);
  const set = (k) => (e) => setF({ ...f, [k]: e.target.type === "checkbox" ? e.target.checked : e.target.value });

  const run = async (fn, ok) => {
    setBusy(true);
    try { await fn(); if (ok) show(ok, "success"); await onChanged(); }
    catch (e) { show(apiErrorMessage(e), "error"); }
    finally { setBusy(false); }
  };

  const save = (e) => {
    e.preventDefault();
    run(() => saveAiLimits({
      monthlyBudget: f.monthlyBudget === "" ? "" : f.monthlyBudget,
      perServiceMonthlyTokenCap: f.perServiceMonthlyTokenCap,
      injectionMode: f.injectionMode, cacheEnabled: f.cacheEnabled, cacheHours: f.cacheHours,
      routingMode: f.routingMode, freeTargets: f.freeTargets.split(",").map((s) => s.trim()).filter(Boolean),
      featureRoutes: Object.fromEntries(f.featureRoutes.split(",").map((s) => s.trim()).filter(Boolean).map((s) => { const i = s.indexOf("="); return [s.slice(0, i).trim(), s.slice(i + 1).trim()]; }).filter(([k, v]) => k && v)),
    }), "Safety settings saved");
  };

  return (
    <section style={{ marginTop: 24, maxWidth: 560 }} aria-label="AI safety controls">
      <h3>Emergency stop</h3>
      {limits.killSwitch ? (
        <>
          <p role="alert"><strong>AI is switched off</strong>{limits.killReason ? <> — {limits.killReason}</> : null} (by {limits.killBy}).</p>
          <button className="btn btn-primary" disabled={busy} onClick={() => run(() => setAiKillSwitch({ on: false }), "AI switched back on")}>Switch AI back on</button>
        </>
      ) : (
        <div style={{ display: "flex", gap: 8, alignItems: "end" }}>
          <label style={{ flex: 1 }}>Why are you switching it off?<input value={reason} maxLength={200} onChange={(e) => setReason(e.target.value)} /></label>
          <button className="btn" disabled={busy || !reason.trim()} onClick={() => run(() => setAiKillSwitch({ on: true, reason }), "AI switched off")}>Switch AI off</button>
        </div>
      )}

      <form onSubmit={save} style={{ display: "grid", gap: 10, marginTop: 20 }}>
        <h3>Spending, protection and routing</h3>
        <label>Monthly budget in money (needs the prices above; empty = none)<input type="number" min="0" step="0.01" value={f.monthlyBudget} onChange={set("monthlyBudget")} /></label>
        {limits.spentThisMonth != null && <p>Spent so far this month: <strong>{limits.spentThisMonth} {limits.currency || ""}</strong> (from your prices).</p>}
        <label>Monthly token limit for each background service (0 = none)<input type="number" min="0" value={f.perServiceMonthlyTokenCap} onChange={set("perServiceMonthlyTokenCap")} /></label>
        <label>Text that tries to give the AI orders
          <select value={f.injectionMode} onChange={set("injectionMode")}>
            <option value="OFF">Do nothing</option>
            <option value="FLAG">Count it and add a protective instruction</option>
            <option value="BLOCK">Refuse to send it</option>
          </select>
        </label>
        <label><input type="checkbox" checked={f.cacheEnabled} onChange={set("cacheEnabled")} /> Keep answers so the same person asking the same thing is not charged twice (stored encrypted, never shared between people)</label>
        <label>Keep answers for (hours, 1 to 168)<input type="number" min="1" max="168" value={f.cacheHours} onChange={set("cacheHours")} /></label>
        <label>Provider order
          <select value={f.routingMode} onChange={set("routingMode")}>
            <option value="DEFAULT">As set in AI Settings</option>
            <option value="FREE_FIRST">Free or local providers first</option>
          </select>
        </label>
        <label>Providers that are free or local (labels from AI Settings, comma separated; "main provider" is the first one)<input value={f.freeTargets} onChange={set("freeTargets")} /></label>
        <label>Send a feature to one provider first (feature=provider label, comma separated)<input value={f.featureRoutes} onChange={set("featureRoutes")} placeholder="meeting_intelligence=LocalFree" /></label>
        <button className="btn btn-primary" disabled={busy}>Save safety settings</button>
      </form>

      <div style={{ marginTop: 16 }}>
        <h3>Paid providers as a fallback</h3>
        <p>{limits.paidFallbackApproved ? <>Approved by {limits.paidApprovedBy}. When free providers fail, paid ones may be used within the money budget.</> : "Not approved. With free-first routing, paid providers are never used."}</p>
        <button className="btn" disabled={busy} onClick={() => run(() => setAiPaidFallback({ approved: !limits.paidFallbackApproved }), limits.paidFallbackApproved ? "Approval withdrawn" : "Paid fallback approved")}>
          {limits.paidFallbackApproved ? "Withdraw approval" : "Approve paid fallback"}
        </button>
      </div>

      <div style={{ marginTop: 16 }}>
        <h3>Kept answers</h3>
        <button className="btn" disabled={busy} onClick={async () => { try { setCacheInfo(await getAiCache()); } catch (e) { show(apiErrorMessage(e), "error"); } }}>Show how many</button>{" "}
        <button className="btn" disabled={busy} onClick={() => run(async () => { const r = await clearAiCache(); setCacheInfo({ keptAnswers: 0, timesReused: 0, removed: r.removed }); }, "Kept answers cleared")}>Clear all</button>
        {cacheInfo && <p>{cacheInfo.keptAnswers} kept, reused {cacheInfo.timesReused} times.</p>}
      </div>
    </section>
  );
}
