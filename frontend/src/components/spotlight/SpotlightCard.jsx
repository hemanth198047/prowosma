import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { Award, HeartHandshake } from "lucide-react";
import { getSpotlightSummary } from "../../api/spotlight";
import KudosForm from "./KudosForm";
import StarCard from "./StarCard";
import "../../styles/pages/spotlight.css";

/** Dashboard card: this month's star, the latest kudos, and a one-click way to thank someone. Renders nothing if Spotlight is off or unavailable. */
export default function SpotlightCard() {
  const [data, setData] = useState(null);
  const [open, setOpen] = useState(false);
  const [tick, setTick] = useState(0);

  useEffect(() => {
    let live = true;
    // A card on the dashboard must never take the dashboard down: any failure just hides it.
    Promise.resolve().then(() => getSpotlightSummary()).then((r) => live && setData(r?.data && typeof r.data === "object" ? r.data : null)).catch(() => live && setData(null));
    return () => { live = false; };
  }, [tick]);

  if (!data || !data.enabled) return null;
  const recent = Array.isArray(data.recent) ? data.recent.slice(0, 3) : [];
  return (
    <section className="sp-card" aria-labelledby="sp-card-title">
      <header className="sp-card-head">
        <h2 id="sp-card-title"><Award size={16} aria-hidden="true" /> Spotlight</h2>
        <Link to="/spotlight" className="sp-link">See all</Link>
      </header>
      {data.receivedThisWeek > 0 && (
        <div className="sp-banner" role="status"><HeartHandshake size={16} aria-hidden="true" /> You were thanked {data.receivedThisWeek} time{data.receivedThisWeek === 1 ? "" : "s"} this week.</div>
      )}
      <StarCard month={data.month} stars={Array.isArray(data.star) ? data.star : []} compact />
      {recent.length > 0 ? (
        <ul className="sp-mini">
          {recent.map((k) => <li key={k.id}><strong>{k.fromName}</strong> thanked <strong>{k.toName}</strong> <span className="sp-muted">· {k.valueLabel}</span><div className="sp-mini-msg">“{k.message}”</div></li>)}
        </ul>
      ) : <p className="sp-muted">No kudos yet this month. Thank someone for something they did.</p>}
      {data.canGive && <button type="button" className="btn-primary sp-give" onClick={() => setOpen(true)}>Give kudos</button>}
      {open && <KudosForm onClose={() => setOpen(false)} onGiven={() => setTick((t) => t + 1)} />}
    </section>
  );
}
