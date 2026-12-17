import { Sparkles } from "lucide-react";

const monthName = (ym) => { const [y, m] = String(ym).split("-").map(Number); return new Date(y, m - 1, 1).toLocaleDateString(undefined, { month: "long", year: "numeric" }); };

/** The month's star (or stars, when it's a tie), with what their teammates said. */
export default function StarCard({ month, stars, compact = false, minGivers = 2 }) {
  if (!stars?.length) {
    return (
      <div className="sp-star sp-star--empty">
        <Sparkles size={20} aria-hidden="true" />
        <div>
          <strong>No star yet for {monthName(month)}</strong>
          <p>A star is chosen once at least {minGivers} different teammates have thanked the same person. Be the first to say thanks.</p>
        </div>
      </div>
    );
  }
  return (
    <div className="sp-star">
      <div className="sp-star-head"><Sparkles size={18} aria-hidden="true" /> {stars.length > 1 ? "Stars" : "Star"} of {monthName(month)}</div>
      <div className="sp-star-list">
        {stars.map((s) => (
          <div key={s.email} className="sp-star-one">
            <div className="sp-avatar" aria-hidden="true">{String(s.name || "?").trim().charAt(0).toUpperCase()}</div>
            <div>
              <div className="sp-star-name">{s.name}</div>
              {s.title && <div className="sp-muted">{s.title}</div>}
              <div className="sp-muted">{s.kudos} kudos from {s.givers} teammate{s.givers === 1 ? "" : "s"}</div>
              {!compact && s.values?.length > 0 && <div className="sp-tags">{s.values.map((v) => <span key={v.value} className="sp-tag">{v.label} · {v.count}</span>)}</div>}
              {!compact && s.highlights?.length > 0 && (
                <ul className="sp-quotes">{s.highlights.map((h, i) => <li key={i}>“{h.message}” <span className="sp-muted">{h.from}</span></li>)}</ul>
              )}
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}
