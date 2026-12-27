/** Small SVG charts with no library: a line over recorded values, a bar per label, and a gauge against a limit. Each carries a text summary for screen readers. */

const W = 320, H = 120, PAD = 8;

export function LineChart({ points, label = "Trend" }) {
  const ys = points.map((p) => Number(p.y)).filter((v) => Number.isFinite(v));
  if (ys.length < 2) return <p className="muted">Needs at least two recorded days to draw a line.</p>;
  const lo = Math.min(...ys), hi = Math.max(...ys), span = hi - lo || 1;
  const x = (i) => PAD + (i * (W - 2 * PAD)) / (points.length - 1);
  const y = (v) => H - PAD - ((v - lo) * (H - 2 * PAD)) / span;
  const d = points.map((p, i) => `${i ? "L" : "M"}${x(i).toFixed(1)},${y(Number(p.y)).toFixed(1)}`).join(" ");
  const summary = `${label}: from ${ys[0]} to ${ys[ys.length - 1]} over ${ys.length} days, lowest ${lo}, highest ${hi}.`;
  return (
    <svg role="img" aria-label={summary} viewBox={`0 0 ${W} ${H}`} width="100%" style={{ maxWidth: 420 }}>
      <path d={d} fill="none" stroke="currentColor" strokeWidth="2" />
      <text x={PAD} y={H - 1} fontSize="9" fill="currentColor">{points[0].x}</text>
      <text x={W - PAD} y={H - 1} fontSize="9" fill="currentColor" textAnchor="end">{points[points.length - 1].x}</text>
    </svg>
  );
}

export function BarChart({ labels, values, label = "Values" }) {
  const nums = values.map(Number);
  if (nums.length === 0 || nums.some((v) => !Number.isFinite(v))) return <p className="muted">There is no numeric column to draw.</p>;
  const hi = Math.max(...nums, 0), lo = Math.min(...nums, 0), span = hi - lo || 1;
  const rows = nums.slice(0, 12);
  const bw = (W - 2 * PAD) / rows.length;
  const zero = H - 16 - ((0 - lo) * (H - 28)) / span;
  const summary = `${label}: ${rows.map((v, i) => `${labels[i]} ${v}`).join(", ")}.`;
  return (
    <svg role="img" aria-label={summary} viewBox={`0 0 ${W} ${H}`} width="100%" style={{ maxWidth: 420 }}>
      {rows.map((v, i) => {
        const top = H - 16 - ((Math.max(v, 0) - lo) * (H - 28)) / span, bottom = H - 16 - ((Math.min(v, 0) - lo) * (H - 28)) / span;
        return <g key={i}><rect x={PAD + i * bw + 2} y={top} width={Math.max(2, bw - 4)} height={Math.max(1, bottom - top)} fill="currentColor" opacity="0.75" /><text x={PAD + i * bw + bw / 2} y={H - 3} fontSize="8" textAnchor="middle" fill="currentColor">{String(labels[i]).slice(0, 8)}</text></g>;
      })}
      <line x1={PAD} x2={W - PAD} y1={zero} y2={zero} stroke="currentColor" strokeWidth="0.5" />
    </svg>
  );
}

/** Half-circle gauge. With a limit, the dial runs 0 to twice the limit and the limit is marked; without one it says so instead of inventing a range. */
export function Gauge({ value, limit, op, text }) {
  const v = Number(value), l = limit === undefined || limit === null ? null : Number(limit);
  if (!Number.isFinite(v)) return <p className="muted">No value.</p>;
  if (l === null || !Number.isFinite(l) || l <= 0) return <p className="muted">{text}: set a limit above zero to draw a gauge.</p>;
  const max = l * 2, frac = Math.max(0, Math.min(1, v / max));
  const pt = (f) => { const a = Math.PI * (1 - f); return [60 + 50 * Math.cos(a), 60 - 50 * Math.sin(a)]; };
  const [x, y] = pt(frac), [lx, ly] = pt(0.5);
  const over = op === "GT" ? v > l : v < l;
  return (
    <svg role="img" aria-label={`${text}: ${v}, limit ${op === "GT" ? "above" : "below"} ${l}${over ? ", limit passed" : ""}. Dial runs from 0 to ${max}.`} viewBox="0 0 120 70" width="100%" style={{ maxWidth: 200 }}>
      <path d="M10,60 A50,50 0 0 1 110,60" fill="none" stroke="currentColor" strokeOpacity="0.2" strokeWidth="8" />
      <path d={`M10,60 A50,50 0 0 1 ${x.toFixed(1)},${y.toFixed(1)}`} fill="none" stroke={over ? "#b42318" : "currentColor"} strokeWidth="8" />
      <circle cx={lx} cy={ly} r="3" fill="#b42318" />
    </svg>
  );
}
