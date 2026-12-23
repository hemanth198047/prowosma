import { useEffect, useState } from "react";
import { getUmaStats } from "../api/aiMeetingAssistant";

const clock = (ms) => { const s = Math.round(ms / 1000); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`; };

/** Who spoke how much, from the transcript. Cost is worked out only from an hourly rate typed here; nothing is stored. */
export default function MeetingStatsPanel({ meetingId, refreshKey }) {
  const [stats, setStats] = useState(null);
  const [error, setError] = useState("");
  const [rate, setRate] = useState("");
  const [applied, setApplied] = useState("");

  useEffect(() => {
    let live = true;
    setError("");
    getUmaStats(meetingId, applied || undefined).then((r) => { if (live) setStats(r.data); })
      .catch((e) => { if (live) setError(e?.response?.data?.message || "Couldn't load the meeting statistics."); });
    return () => { live = false; };
  }, [meetingId, applied, refreshKey]);

  // A rejected rate keeps the last figures and the form on screen, so the rate can be corrected.
  if (!stats) return error ? <p role="alert">{error}</p> : null;
  if (stats.speakers.length === 0) return null;
  return (
    <section aria-label="Meeting statistics" className="uma-card">
      <h3>Who spoke</h3>
      {!stats.timed && <p className="crm-muted">This transcript has no timings, so shares are by word count.</p>}
      <table>
        <thead><tr><th>Speaker</th><th>Share</th>{stats.timed && <th>Time</th>}<th>Turns</th><th>Questions</th></tr></thead>
        <tbody>
          {stats.speakers.map((s) => (
            <tr key={s.name}><td>{s.name}</td><td>{Math.round(s.talkShare * 100)}%</td>{stats.timed && <td>{clock(s.talkMs)}</td>}<td>{s.turns}</td><td>{s.questions}</td></tr>
          ))}
        </tbody>
      </table>
      {stats.timed && stats.longestMonologueSpeaker && <p>Longest uninterrupted stretch: {stats.longestMonologueSpeaker}, {clock(stats.longestMonologueMs)}.</p>}
      <form onSubmit={(e) => { e.preventDefault(); setApplied(rate); }} aria-label="Meeting cost">
        <label>Hourly rate per person (optional) <input inputMode="decimal" value={rate} onChange={(e) => setRate(e.target.value)} /></label>
        <button type="submit">Work out cost</button>
      </form>
      {error && <p role="alert">{error}</p>}
      {stats.cost && !error && <p role="status">Estimated cost: {stats.cost.total} ({stats.cost.people} people, {stats.cost.hours} h). {stats.cost.assumption}</p>}
    </section>
  );
}
