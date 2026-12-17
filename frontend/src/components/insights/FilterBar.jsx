import { useEffect, useState } from "react";
import { getProjects } from "../../api/projects";
import { getUserGroups } from "../../api/insights";
import { PRESETS, PRIORITIES, rangeForPreset, hasNarrowing } from "../../utils/insights";
import { statusText } from "../../utils/statusText";

const STATUSES = ["TODO", "IN_PROGRESS", "DONE"];
const toggle = (list, v) => (list.includes(v) ? list.filter((x) => x !== v) : [...list, v]);

/** Date range, team, project, priority and status. Everything it sets goes into the URL, so a view can be shared. */
export default function FilterBar({ filters, onChange, mode = "full" }) {
  const showDates = mode === "full" || mode === "dates";
  const showDimensions = mode === "full";
  const showProject = mode === "full" || mode === "project";
  const [projects, setProjects] = useState([]);
  const [teams, setTeams] = useState([]);
  useEffect(() => {
    let live = true;
    const items = (res) => { const d = res?.data; return Array.isArray(d) ? d : Array.isArray(d?.content) ? d.content : Array.isArray(d?.data) ? d.data : []; };
    getProjects({ size: 200 }).then((r) => live && setProjects(items(r))).catch(() => {});
    getUserGroups().then((r) => live && setTeams(items(r))).catch(() => {});
    return () => { live = false; };
  }, []);

  const set = (patch) => onChange({ ...filters, ...patch });
  const pickPreset = (id) => {
    if (id === "custom") set({ preset: "custom" });
    else set({ preset: id, ...rangeForPreset(id) });
  };

  return (
    <div className="ins-filters" role="search" aria-label="Report filters">
      {showDates && <div className="ins-filter-group" role="group" aria-label="Date range">
        {PRESETS.map((p) => (
          <button key={p.id} type="button" className="ins-chip" aria-pressed={filters.preset === p.id} onClick={() => pickPreset(p.id)}>{p.label}</button>
        ))}
        {filters.preset === "custom" && (
          <span className="ins-dates">
            <label>From <input type="date" value={filters.from} max={filters.to} onChange={(e) => e.target.value && set({ from: e.target.value })} /></label>
            <label>To <input type="date" value={filters.to} min={filters.from} onChange={(e) => e.target.value && set({ to: e.target.value })} /></label>
          </span>
        )}
      </div>}
      {showProject && (
        <>
          {showDimensions && <label className="ins-select">Team
            <select value={filters.teamId} onChange={(e) => set({ teamId: e.target.value })}>
              <option value="">All teams</option>
              {teams.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}
            </select>
          </label>}
          <label className="ins-select">Project
            <select value={filters.projectId} onChange={(e) => set({ projectId: e.target.value })}>
              <option value="">All projects</option>
              {projects.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
            </select>
          </label>
          {showDimensions && <><div className="ins-filter-group" role="group" aria-label="Priority">
            <span className="ins-filter-label">Priority</span>
            {PRIORITIES.map((p) => (
              <button key={p} type="button" className="ins-chip" aria-pressed={filters.priority.includes(p)} onClick={() => set({ priority: toggle(filters.priority, p) })}>{statusText(p)}</button>
            ))}
          </div>
          <div className="ins-filter-group" role="group" aria-label="Current status">
            <span className="ins-filter-label">Status</span>
            {STATUSES.map((s) => (
              <button key={s} type="button" className="ins-chip" aria-pressed={filters.status.includes(s)} onClick={() => set({ status: toggle(filters.status, s) })}>{statusText(s)}</button>
            ))}
          </div>
          {hasNarrowing(filters) && (
            <button type="button" className="ins-link-btn" onClick={() => set({ projectId: "", teamId: "", priority: [], status: [] })}>Clear filters</button>
          )}</>}
        </>
      )}
    </div>
  );
}
