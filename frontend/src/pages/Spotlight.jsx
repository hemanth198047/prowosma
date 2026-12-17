import { useCallback, useEffect, useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { Award, Trash2 } from "lucide-react";
import PageHeader from "../components/PageHeader";
import KudosForm from "../components/spotlight/KudosForm";
import { VALUE_LABELS } from "../utils/spotlight";
import StarCard from "../components/spotlight/StarCard";
import { useRole } from "../hooks/useRole";
import { useToast } from "../components/ToastContext";
import { apiErrorMessage } from "../utils/apiError";
import { formatAsOf } from "../utils/insights";
import { deleteKudos, getContributions, getSpotlightFeed, getSpotlightSettings, getSpotlightStar, reactToKudos, setSpotlightEnabled, setSpotlightOptOut } from "../api/spotlight";
import "../styles/pages/spotlight.css";

const thisMonth = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`; };
const PAGE = 20;

export default function Spotlight() {
  const { isAdmin: roleAdmin } = useRole();
  const { show: toast } = useToast();
  const [tab, setTab] = useState("wall");
  const [month, setMonth] = useState(thisMonth());
  const [value, setValue] = useState("");
  const [page, setPage] = useState(0);
  const [feed, setFeed] = useState({ key: null, data: null, error: false });
  const [star, setStar] = useState(null);
  const [settings, setSettings] = useState(null);
  const [open, setOpen] = useState(false);
  const [tick, setTick] = useState(0);
  const key = `${value}|${page}|${tick}`;

  useEffect(() => {
    let live = true;
    getSpotlightFeed({ value: value || undefined, page, size: PAGE })
      .then((r) => live && setFeed({ key, data: r.data, error: false }))
      .catch(() => live && setFeed({ key, data: null, error: true }));
    return () => { live = false; };
  }, [value, page, key]);
  useEffect(() => {
    let live = true;
    getSpotlightStar(month).then((r) => live && setStar(r.data)).catch(() => live && setStar(null));
    return () => { live = false; };
  }, [month, tick]);
  useEffect(() => {
    let live = true;
    getSpotlightSettings().then((r) => live && setSettings(r.data)).catch(() => {});
    return () => { live = false; };
  }, [tick]);

  const loading = feed.key !== key;
  const rows = feed.data?.rows || [];
  const total = feed.data?.total || 0;
  const pages = Math.max(1, Math.ceil(total / PAGE));
  const isAdmin = settings?.isAdmin || roleAdmin;
  const refresh = useCallback(() => setTick((t) => t + 1), []);

  const act = async (fn, ok) => {
    try { await fn(); if (ok) toast(ok, "success"); refresh(); }
    catch (e) { toast(apiErrorMessage(e, "That didn't work. Please try again."), "error"); }
  };

  if (settings && settings.enabled === false) {
    return (
      <div className="sp-page">
        <PageHeader icon={<Award size={16} aria-hidden="true" />} title="Spotlight" description="Recognise the people who make the work better" />
        <div className="sp-empty" role="status">Spotlight is switched off for this workspace.
          {isAdmin && <> <button type="button" className="sp-link-btn" onClick={() => act(() => setSpotlightEnabled(true), "Spotlight is on")}>Switch it on</button></>}
        </div>
      </div>
    );
  }

  return (
    <div className="sp-page">
      <PageHeader icon={<Award size={16} aria-hidden="true" />} title="Spotlight" description="Say thanks, and see who your teammates are celebrating"
        action={<button type="button" className="btn-primary" onClick={() => setOpen(true)}>Give kudos</button>} />
      <div className="admin-tab-bar" role="tablist" aria-label="Spotlight sections">
        {[["wall", "Wall"], ...(isAdmin ? [["contrib", "Contribution view"]] : []), ["settings", "Settings"]].map(([id, label]) => (
          <button key={id} type="button" role="tab" aria-selected={tab === id} className={`admin-tab-btn${tab === id ? " active" : ""}`} onClick={() => setTab(id)}>{label}</button>
        ))}
      </div>

      {tab === "wall" && (
        <>
          <div className="sp-toolbar">
            <label className="sp-inline">Month <input type="month" value={month} max={thisMonth()} onChange={(e) => e.target.value && setMonth(e.target.value)} /></label>
          </div>
          {star && <StarCard month={star.month} stars={star.stars} minGivers={star.minGivers} />}
          <div className="sp-filter" role="group" aria-label="Filter by what it was for">
            <button type="button" className="sp-chip" aria-pressed={!value} onClick={() => { setValue(""); setPage(0); }}>All</button>
            {Object.entries(VALUE_LABELS).map(([k, label]) => (
              <button key={k} type="button" className="sp-chip" aria-pressed={value === k} onClick={() => { setValue(k); setPage(0); }}>{label}</button>
            ))}
          </div>
          {loading && <div className="sp-empty" role="status">Loading…</div>}
          {!loading && feed.error && <div className="sp-empty" role="alert">Couldn't load kudos. <button type="button" className="sp-link-btn" onClick={refresh}>Try again</button></div>}
          {!loading && !feed.error && rows.length === 0 && <div className="sp-empty">No kudos {value ? "for this yet" : "yet"}. Be the first to thank someone.</div>}
          <ul className="sp-feed">
            {rows.map((k) => (
              <li key={k.id} className="sp-post">
                <div className="sp-post-head">
                  <span><strong>{k.fromName}</strong> thanked <strong>{k.toName}</strong></span>
                  <span className="sp-tag">{k.valueLabel}</span>
                </div>
                <p className="sp-post-msg">{k.message}</p>
                <div className="sp-post-foot">
                  <span className="sp-muted">{formatAsOf(k.createdAt)}</span>
                  {k.taskId && <Link className="sp-link" to={`/tasks?highlight=${encodeURIComponent(k.taskId)}`}>View task</Link>}
                  <span className="sp-reacts">
                    {(settings?.emoji || ["👏", "🎉", "❤️", "🚀"]).map((e) => {
                      const r = k.reactions?.find((x) => x.emoji === e);
                      return <button key={e} type="button" className="sp-react" aria-pressed={!!r?.mine} aria-label={`React ${e}${r ? `, ${r.count}` : ""}`} onClick={() => act(() => reactToKudos(k.id, e))}>{e}{r ? <span>{r.count}</span> : null}</button>;
                    })}
                  </span>
                  {k.canDelete && <button type="button" className="sp-icon-btn" aria-label="Remove this kudos" onClick={() => act(() => deleteKudos(k.id), "Removed")}><Trash2 size={14} aria-hidden="true" /></button>}
                </div>
              </li>
            ))}
          </ul>
          {pages > 1 && (
            <nav className="sp-pager" aria-label="Pages">
              <button type="button" className="sp-link-btn" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>Previous</button>
              <span>Page {page + 1} of {pages}</span>
              <button type="button" className="sp-link-btn" disabled={page + 1 >= pages} onClick={() => setPage((p) => p + 1)}>Next</button>
            </nav>
          )}
        </>
      )}
      {tab === "contrib" && isAdmin && <Contributions />}
      {tab === "settings" && settings && (
        <div className="sp-settings">
          <label className="sp-check"><input type="checkbox" checked={!!settings.optedOut} onChange={(e) => act(() => setSpotlightOptOut(e.target.checked))} />
            Don't pick me as Star of the month <span className="sp-muted">(you can still give and receive kudos)</span></label>
          {isAdmin && (
            <label className="sp-check"><input type="checkbox" checked={settings.enabled} onChange={(e) => act(() => setSpotlightEnabled(e.target.checked))} />
              Spotlight is on for this workspace <span className="sp-muted">(admins and HR)</span></label>
          )}
          <p className="sp-muted">Everyone can give up to {settings.dailyLimit} kudos a day, so each one means something. The star is whoever the most different teammates thanked, not who got the most messages.</p>
        </div>
      )}
      {open && <KudosForm onClose={() => setOpen(false)} onGiven={refresh} />}
    </div>
  );
}

function Contributions() {
  const [state, setState] = useState({ data: null, error: false });
  useEffect(() => {
    let live = true;
    getContributions().then((r) => live && setState({ data: r.data, error: false })).catch(() => live && setState({ data: null, error: true }));
    return () => { live = false; };
  }, []);
  const rows = useMemo(() => state.data?.rows || [], [state.data]);
  if (state.error) return <div className="sp-empty" role="alert">Couldn't load the contribution view.</div>;
  if (!state.data) return <div className="sp-empty" role="status">Loading…</div>;
  return (
    <div>
      <div className="sp-banner" role="note">{state.data.note}</div>
      <div className="sp-table-wrap">
        <table className="sp-table">
          <caption className="sp-sr">Contributions in the last 30 days, alphabetical</caption>
          <thead><tr><th scope="col">Person</th><th scope="col" className="num">Tasks finished</th><th scope="col" className="num">Tasks open</th><th scope="col" className="num">Kudos received</th><th scope="col" className="num">Kudos given</th></tr></thead>
          <tbody>{rows.map((r) => <tr key={r.name}><td>{r.name}</td><td className="num">{r.tasksCompleted}</td><td className="num">{r.tasksOpen}</td><td className="num">{r.kudosReceived}</td><td className="num">{r.kudosGiven}</td></tr>)}</tbody>
        </table>
      </div>
    </div>
  );
}
