import { useCallback, useEffect, useMemo, useState } from "react";
import { useNavigate, useParams, useSearchParams } from "react-router-dom";
import { LineChart as IcChart } from "lucide-react";
import PageHeader from "../components/PageHeader";
import FilterBar from "../components/insights/FilterBar";
import RecordsDrawer from "../components/insights/RecordsDrawer";
import { DataNotes } from "../components/insights/DataNotes";
import { Overview, Delivery, Workload, Sprints, Goals, People } from "../components/insights/Sections";
import { getInsights } from "../api/insights";
import { useRole } from "../hooks/useRole";
import { SECTIONS, filtersFromSearch, filtersToSearch, toApiParams, formatRange, formatAsOf } from "../utils/insights";
import "../styles/pages/insights.css";

// A response that isn't the report we asked for (empty, wrong shape) is an error, never a half-drawn page.
const wellFormed = (d, section) => !!d && typeof d === "object" && d.section === section && !!d.definitions;

const VIEWS = { overview: Overview, delivery: Delivery, workload: Workload, sprints: Sprints, goals: Goals, people: People };

/** Organisation-wide Reports & Analytics. Every number is calculated on the server from stored data, for what the caller may see. */
export default function Insights() {
  const { section = "overview" } = useParams();
  const [search, setSearch] = useSearchParams();
  const navigate = useNavigate();
  const { isAdmin } = useRole();
  const tabs = SECTIONS.filter((s) => !s.adminOnly || isAdmin);
  const active = tabs.some((t) => t.id === section) ? section : "overview";
  const filters = useMemo(() => filtersFromSearch(search), [search]);
  const sprintId = search.get("sprint") || "";
  // Sprints take their own dates from the sprints themselves, so only the project filter and the chosen sprint apply.
  const params = useMemo(() => (active === "sprints"
    ? { ...(filters.projectId ? { projectId: filters.projectId } : {}), ...(sprintId ? { sprintId } : {}) }
    : toApiParams(filters)), [filters, active, sprintId]);
  const paramKey = JSON.stringify(params);

  const [state, setState] = useState({ key: null, data: null, error: null });
  const [attempt, setAttempt] = useState(0);
  const [drill, setDrill] = useState(null);
  const key = `${active}|${paramKey}|${attempt}`;

  useEffect(() => {
    let live = true;
    getInsights(active, JSON.parse(paramKey))
      .then((res) => live && setState(wellFormed(res?.data, active) ? { key, data: res.data, error: null } : { key, data: null, error: "failed" }))
      .catch((e) => live && setState({ key, data: null, error: e?.response?.status === 403 ? "forbidden" : "failed" }));
    return () => { live = false; };
  }, [active, paramKey, key]);

  const loading = state.key !== key;
  const View = VIEWS[active];
  const onFilters = useCallback((f) => setSearch(filtersToSearch(f, search), { replace: true }), [search, setSearch]);
  const go = (id) => navigate({ pathname: `/insights/${id}`, search: search.toString() });
  const data = !loading ? state.data : null;
  const pickSprint = (id) => { const n = new URLSearchParams(search); if (id) n.set("sprint", id); else n.delete("sprint"); setSearch(n, { replace: true }); };
  const mode = active === "people" ? "dates" : active === "sprints" ? "project" : "full";

  return (
    <div className="ins-page">
      <PageHeader icon={<IcChart size={16} strokeWidth={1.5} aria-hidden="true" />} title="Reports & Analytics"
        description="How work is going across the organisation. Numbers are calculated from stored data and respect what you can see." />
      <div className="admin-tab-bar" role="tablist" aria-label="Report sections">
        {tabs.map((t) => (
          <button key={t.id} id={`ins-tab-${t.id}`} type="button" role="tab" aria-selected={active === t.id} aria-controls="ins-panel"
            tabIndex={active === t.id ? 0 : -1} className={`admin-tab-btn${active === t.id ? " active" : ""}`} onClick={() => go(t.id)}
            onKeyDown={(e) => {
              const i = tabs.findIndex((x) => x.id === t.id);
              const n = e.key === "ArrowRight" ? tabs[(i + 1) % tabs.length] : e.key === "ArrowLeft" ? tabs[(i - 1 + tabs.length) % tabs.length] : null;
              if (n) { e.preventDefault(); go(n.id); document.getElementById(`ins-tab-${n.id}`)?.focus(); }
            }}>{t.label}</button>
        ))}
      </div>
      <FilterBar filters={filters} onChange={onFilters} mode={mode} />
      <div className="ins-meta" aria-live="polite">
        {active !== "sprints" && <span>{formatRange(filters.from, filters.to)}</span>}
        {data?.asOf && <span>As of {formatAsOf(data.asOf)}</span>}
      </div>
      <div id="ins-panel" role="tabpanel" aria-labelledby={`ins-tab-${active}`} aria-busy={loading}>
        {loading && <div className="ins-loading" role="status">Loading report…</div>}
        {!loading && state.error === "forbidden" && <div className="ins-empty" role="alert">You don't have access to this report. People reports are limited to workspace admins and HR.</div>}
        {!loading && state.error === "failed" && (
          <div className="ins-empty" role="alert">Couldn't load this report. <button type="button" className="ins-link-btn" onClick={() => setAttempt((a) => a + 1)}>Try again</button></div>
        )}
        {data && (
          <>
            <DataNotes quality={data.dataQuality} />
            <View data={data} onDrill={setDrill} onSprint={pickSprint} />
          </>
        )}
      </div>
      <RecordsDrawer drill={drill} params={params} onClose={() => setDrill(null)} />
    </div>
  );
}
