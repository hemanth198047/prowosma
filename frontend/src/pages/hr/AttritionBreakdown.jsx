const pct = (v) => (v == null ? "n/a" : `${v}%`);

/** Plain SVG trend: headcount as a line, attrition % as bars. Values are also in the table above, so the chart is a summary, not the only source. */
export function TrendChart({ months }) {
  if (!months?.length) return null;
  const W = 640, H = 180, L = 36, B = 24, T = 10, R = 36;
  const pw = W - L - R, ph = H - T - B, step = pw / months.length;
  const maxHead = Math.max(1, ...months.map((m) => m.closingHeadcount));
  const maxAtt = Math.max(1, ...months.map((m) => m.attritionPercent || 0));
  const y = (v) => T + ph - (v / maxHead) * ph;
  const line = months.map((m, i) => `${L + step * i + step / 2},${y(m.closingHeadcount)}`).join(" ");
  const every = Math.ceil(months.length / 8);
  return (
    <figure aria-label="Headcount and attrition trend">
      <svg viewBox={`0 0 ${W} ${H}`} role="img" aria-label={`Headcount from ${months[0].closingHeadcount} to ${months[months.length - 1].closingHeadcount} over ${months.length} months, with monthly attrition bars`} style={{ width: "100%", maxWidth: W }}>
        <line x1={L} y1={T + ph} x2={W - R} y2={T + ph} stroke="currentColor" opacity="0.3" />
        {months.map((m, i) => {
          const h = ((m.attritionPercent || 0) / maxAtt) * ph;
          return <rect key={m.month} data-testid="attrition-bar" x={L + step * i + step * 0.2} y={T + ph - h} width={step * 0.6} height={h} fill="currentColor" opacity="0.25"><title>{`${m.month}: attrition ${pct(m.attritionPercent)}`}</title></rect>;
        })}
        <polyline points={line} fill="none" stroke="currentColor" strokeWidth="2" />
        {months.map((m, i) => (i % every === 0 ? <text key={m.month} x={L + step * i + step / 2} y={H - 6} fontSize="10" textAnchor="middle" fill="currentColor">{m.month.slice(2)}</text> : null))}
        <text x={2} y={T + 8} fontSize="10" fill="currentColor">{maxHead}</text>
        <text x={W - R + 4} y={T + 8} fontSize="10" fill="currentColor">{maxAtt}%</text>
      </svg>
      <figcaption className="muted">Line: people at month end (left scale). Bars: attrition for the month (right scale).</figcaption>
    </figure>
  );
}

const Rates = ({ rows, label }) => rows?.length ? (
  <table className="crm-table"><thead><tr><th>{label}</th><th className="acc-num">Start</th><th className="acc-num">End</th><th className="acc-num">Left</th><th className="acc-num">Attrition</th></tr></thead>
    <tbody>{rows.map((r) => <tr key={r.managerId || r.name}><td>{r.name}</td><td className="acc-num">{r.startHeadcount}</td><td className="acc-num">{r.endHeadcount}</td><td className="acc-num">{r.leavers}</td><td className="acc-num">{pct(r.attritionPercent)}</td></tr>)}</tbody></table>
) : <p className="muted">Nothing to show.</p>;

/** Attrition by department, manager and tenure, early attrition and join-year cohorts, over the same window as the monthly table. */
export default function AttritionBreakdown({ data }) {
  return (
    <section aria-label="Attrition breakdown">
      <h3>Trend</h3>
      <TrendChart months={data.months} />
      <h3>Attrition by department</h3>
      <p className="muted">Attrition is people who left in the period divided by the average of the headcount at its start and end. Department is the one on the record now.</p>
      <Rates rows={data.attritionByDepartment} label="Department" />
      <h3>Attrition by manager</h3>
      <p className="muted">By who the person reported to when they left. Leavers from before this was recorded are not included.</p>
      <Rates rows={data.attritionByManager} label="Manager" />
      <h3>Tenure</h3>
      <table className="crm-table"><thead><tr><th>Time with the company</th><th className="acc-num">Left at that tenure</th><th className="acc-num">People now</th></tr></thead>
        <tbody>{Object.keys(data.currentByTenure || {}).map((b) => <tr key={b}><td>{b}</td><td className="acc-num">{data.leaversByTenure?.[b] ?? 0}</td><td className="acc-num">{data.currentByTenure[b]}</td></tr>)}</tbody></table>
      <p>{data.earlyLeavers} left within their first year ({pct(data.earlyAttritionPercent)} of leavers).{data.averageTenureAtExitMonths != null && ` Average time with the company at exit: ${data.averageTenureAtExitMonths} months.`}</p>
      <h3>Join-year cohorts</h3>
      {data.cohorts?.length ? (
        <table className="crm-table"><thead><tr><th>Joined in</th><th className="acc-num">Hired</th><th className="acc-num">Still here</th><th className="acc-num">Retention</th></tr></thead>
          <tbody>{data.cohorts.map((c) => <tr key={c.year}><td>{c.year}</td><td className="acc-num">{c.hired}</td><td className="acc-num">{c.stillHere}</td><td className="acc-num">{pct(c.retentionPercent)}</td></tr>)}</tbody></table>
      ) : <p className="muted">No hires on record.</p>}
    </section>
  );
}
