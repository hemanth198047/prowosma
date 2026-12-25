import { useEffect, useState } from "react";
import { getLeaveCalendar } from "../../api/hr";

const iso = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
const span = (r) => (r.fromDate === r.toDate ? r.fromDate : `${r.fromDate} to ${r.toDate}`) + (r.halfDay ? " (half day)" : "");

/** Who is away and which holidays fall in the next weeks. HR sees everyone, a manager their team, anyone else themselves. */
export default function LeaveCalendarSection() {
  const [weeks, setWeeks] = useState(4);
  const [data, setData] = useState(null);
  useEffect(() => {
    const from = new Date(); const to = new Date(); to.setDate(to.getDate() + weeks * 7);
    setData(null); getLeaveCalendar(iso(from), iso(to)).then(setData).catch(() => setData(false));
  }, [weeks]);
  if (data === false) return <section><h3>Away and holidays</h3><p role="alert">Couldn't load the calendar.</p></section>;
  if (!data) return null;
  return (
    <section aria-label="Away and holidays">
      <h3>Away and holidays</h3>
      <label>Look ahead<select value={weeks} onChange={(e) => setWeeks(Number(e.target.value))}>{[2, 4, 8, 12].map((w) => <option key={w} value={w}>{w} weeks</option>)}</select></label>
      {data.away.length === 0 && data.holidays.length === 0 ? <p className="muted">Nobody is away and there are no holidays in this period.</p> : <>
        {data.holidays.length > 0 && <ul>{data.holidays.map((h) => <li key={h.date}>{h.date}: {h.name} (holiday)</li>)}</ul>}
        {data.away.length > 0 && <table className="crm-table"><thead><tr><th>Person</th><th>Dates</th><th>Type</th><th>Status</th></tr></thead>
          <tbody>{data.away.map((r, i) => <tr key={i}><td>{r.employee}</td><td>{span(r)}</td><td>{r.type}</td><td>{r.status === "PENDING" ? "Not yet approved" : "Approved"}</td></tr>)}</tbody></table>}
      </>}
    </section>
  );
}
