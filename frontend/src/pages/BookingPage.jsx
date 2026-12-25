import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import { bookSlot, cancelPublicBooking, getBookingInfo, getBookingPage, getBookingSlots } from "../api/ops";
import { apiErrorMessage } from "../utils/apiError";

const shell = (c) => <main style={{ maxWidth: 560, margin: "3rem auto", padding: "0 1rem" }}>{c}</main>;

/** What a person sees on a booking link. No account needed. Times show in the visitor's own time zone. Nothing is emailed. */
export function BookingPage() {
  const { publicId } = useParams();
  const [page, setPage] = useState(null);
  const [slots, setSlots] = useState([]);
  const [pick, setPick] = useState("");
  const [f, setF] = useState({ name: "", email: "", note: "" });
  const [repeat, setRepeat] = useState(1);
  const [done, setDone] = useState(null);
  const [error, setError] = useState("");
  useEffect(() => {
    const from = new Date().toISOString().slice(0, 10);
    getBookingPage(publicId).then((p) => { setPage(p); const to = new Date(Date.now() + Math.min(p.maxDaysAhead, 30) * 864e5).toISOString().slice(0, 10); return getBookingSlots(publicId, from, to).then(setSlots); })
      .catch((e) => setError(apiErrorMessage(e, "This booking page isn't available.")));
  }, [publicId]);
  if (error && !page) return shell(<><h1>Not available</h1><p role="alert">{error}</p></>);
  if (!page) return shell(<p role="status">Loading…</p>);
  if (done) return shell(<><h1>You're booked</h1><p>{new Date(done.start).toLocaleString()} ({page.name}){done.occurrences?.length > 1 ? `, then every week for ${done.occurrences.length} sessions in all, ending ${new Date(done.occurrences[done.occurrences.length - 1]).toLocaleDateString()}` : ""}. No email is sent, so keep this page's link to cancel:</p><p><a href={done.cancelPath}>{window.location.origin}{done.cancelPath}</a></p></>);
  const byDay = {}; slots.forEach((s) => { const d = new Date(s).toLocaleDateString([], { weekday: "long", month: "short", day: "numeric" }); (byDay[d] ||= []).push(s); });
  return shell(
    <form onSubmit={async (e) => { e.preventDefault(); setError(""); try { setDone(await bookSlot(publicId, { start: pick, ...f, ...(repeat > 1 ? { repeatWeeks: repeat } : {}) })); } catch (x) { setError(apiErrorMessage(x, "That didn't go through.")); } }}>
      <h1>{page.name}</h1><p>{page.durationMin} minutes{page.description ? `. ${page.description}` : ""}</p>
      {slots.length === 0 ? <p>No times are available right now.</p> : Object.entries(byDay).map(([d, list]) => (
        <fieldset key={d}><legend>{d}</legend>{list.map((s) => <label key={s} style={{ marginRight: 12 }}><input type="radio" name="slot" required checked={pick === s} onChange={() => { setPick(s); setRepeat(1); }} /> {new Date(s).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}</label>)}</fieldset>))}
      {slots.length > 0 && <>
        <label>Your name<input required maxLength={100} value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></label>
        <label>Your email<input required type="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} /></label>
        <label>Anything to add<input maxLength={500} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} /></label>
        <label>Repeat<select value={repeat} onChange={(e) => setRepeat(Number(e.target.value))}><option value={1}>Just once</option>{[2, 3, 4, 6, 8, 12].filter((n) => !pick || new Date(pick).getTime() + 7 * (n - 1) * 864e5 <= Date.now() + page.maxDaysAhead * 864e5).map((n) => <option key={n} value={n}>Every week for {n} weeks</option>)}</select></label>
        {error && <p role="alert">{error}</p>}
        <button className="btn" type="submit" disabled={!pick}>Book</button></>}
    </form>
  );
}

export function CancelBookingPage() {
  const { token } = useParams();
  const [info, setInfo] = useState(null);
  const [error, setError] = useState("");
  const [gone, setGone] = useState(false);
  useEffect(() => { getBookingInfo(token).then(setInfo).catch((e) => setError(apiErrorMessage(e, "This booking isn't available."))); }, [token]);
  if (error && !info) return shell(<><h1>Not available</h1><p role="alert">{error}</p></>);
  if (!info) return shell(<p role="status">Loading…</p>);
  if (gone || info.status === "CANCELLED") return shell(<><h1>Cancelled</h1><p>This booking is cancelled. You can <a href={`/book/${info.publicId}`}>book another time</a>.</p></>);
  return shell(<><h1>{info.name}</h1><p>{new Date(info.start).toLocaleString()}{info.occurrences?.length > 1 ? ` and ${info.occurrences.length - 1} more weekly` : ""}</p>{error && <p role="alert">{error}</p>}
    <button className="btn" type="button" onClick={async () => { try { await cancelPublicBooking(token, ""); setGone(true); } catch (x) { setError(apiErrorMessage(x, "Couldn't cancel.")); } }}>{info.occurrences?.length > 1 ? "Cancel all of these bookings" : "Cancel this booking"}</button></>);
}

export default BookingPage;
