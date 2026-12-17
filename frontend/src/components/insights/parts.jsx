import { CartesianGrid, XAxis, YAxis, Tooltip } from "recharts";
import { HEALTH, SEVERITY } from "../../utils/insights";

/** A headline number. With `drill` it is a button that lists the tasks behind it. */
export function Kpi({ label, value, hint, drill, onDrill }) {
  const body = (
    <>
      <span className="ins-kpi-label">{label}</span>
      <span className="ins-kpi-value">{value}</span>
      {hint && <span className="ins-kpi-hint">{hint}</span>}
    </>
  );
  return drill ? (
    <button type="button" className="ins-kpi ins-kpi--btn" onClick={() => onDrill(drill)} aria-label={`${label}: ${value}. Show the tasks`}>{body}</button>
  ) : (
    <div className="ins-kpi" role="group" aria-label={label}>{body}</div>
  );
}

/** Health always shows a symbol and a word as well as colour. */
export function HealthBadge({ health }) {
  const h = HEALTH[health] || { label: health, symbol: "•", tone: "muted" };
  return <span className={`ins-badge ins-badge--${h.tone}`}><span aria-hidden="true">{h.symbol}</span> {h.label}</span>;
}
export function SeverityBadge({ severity }) {
  const s = SEVERITY[severity] || { label: severity, symbol: "•" };
  return <span className={`ins-badge ins-sev ins-sev--${String(severity).toLowerCase()}`}><span aria-hidden="true">{s.symbol}</span> {s.label}</span>;
}

const axisTick = { fontSize: 12, fill: "var(--text-secondary, #6b7280)" };
const tipStyle = { borderRadius: 8, border: "1px solid var(--border, #e5e7eb)", fontSize: 12 };

/** Shared grid and axes for the recharts charts, with a unit on the value axis. */
export function Axes({ xKey = "label", unit, layout = "horizontal", width }) {
  return layout === "vertical" ? (
    <>
      <CartesianGrid strokeDasharray="3 3" horizontal={false} />
      <XAxis type="number" allowDecimals={false} tick={axisTick} />
      <YAxis type="category" dataKey={xKey} width={width || 130} tick={axisTick} />
      <Tooltip contentStyle={tipStyle} />
    </>
  ) : (
    <>
      <CartesianGrid strokeDasharray="3 3" vertical={false} />
      <XAxis dataKey={xKey} tick={axisTick} />
      <YAxis allowDecimals={false} tick={axisTick} label={unit ? { value: unit, angle: -90, position: "insideLeft", style: { fontSize: 11, fill: "var(--text-secondary, #6b7280)" } } : undefined} />
      <Tooltip contentStyle={tipStyle} />
    </>
  );
}
