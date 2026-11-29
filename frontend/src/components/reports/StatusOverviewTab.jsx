import { useEffect, useMemo, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { ChevronDown, ChevronRight, Download } from "lucide-react";
import { getStatusReport } from "../../api/reports";
import { fetchTasksByProject } from "../../api/tasks";
import StatusPill from "../ui/StatusPill";
import { exportToCSV } from "../../utils/exportUtils";
import { statusText } from "../../utils/statusText";
import {
  filtersFromSearch, filtersToSearch, filtersToApiParams, hasActiveFilters,
  tasksLink, projectsLink, statusColour, reportToCsvRows,
} from "../../utils/statusReport";
import "../../styles/pages/status-report.css";

const PRIORITIES = ["LOW", "MEDIUM", "HIGH"];

function toggle(list, value) {
  return list.includes(value) ? list.filter((x) => x !== value) : [...list, value];
}

function Tile({ value, label, to, bad }) {
  const body = (
    <>
      <div className="ss-tile-num">{value}</div>
      <div className="ss-tile-label">{label}</div>
    </>
  );
  const cls = `ss-tile${bad && value > 0 ? " ss-tile--bad" : ""}`;
  return to ? <Link className={cls} to={to}>{body}</Link> : <div className={cls}>{body}</div>;
}

function Distribution({ title, items, linkFor }) {
  const total = items.reduce((n, i) => n + i.count, 0);
  return (
    <div className="ss-card">
      <h2>{title}</h2>
      {total === 0 ? <div className="ss-note">Nothing to show.</div> : (
        <>
          <div className="ss-bar" role="img" aria-label={items.map((i) => `${statusText(i.status)} ${i.count}`).join(", ")}>
            {items.filter((i) => i.count > 0).map((i, idx) => (
              <span key={i.status} style={{ width: `${(i.count / total) * 100}%`, background: statusColour(i.status, idx) }} />
            ))}
          </div>
          <div className="ss-legend">
            {items.map((i, idx) => (
              <Link key={i.status} to={linkFor(i.status)}>
                <span className="ss-dot" style={{ background: statusColour(i.status, idx) }} />
                {statusText(i.status)} · {i.count}
              </Link>
            ))}
          </div>
        </>
      )}
    </div>
  );
}

function ProjectTasks({ projectId, colSpan }) {
  const [state, setState] = useState({ loading: true, tasks: [], failed: false });
  useEffect(() => {
    let live = true;
    fetchTasksByProject(projectId, { size: 50 })
      .then((tasks) => live && setState({ loading: false, tasks, failed: false }))
      .catch(() => live && setState({ loading: false, tasks: [], failed: true }));
    return () => { live = false; };
  }, [projectId]);
  return (
    <>
      {state.loading && <tr className="ss-sub"><td colSpan={colSpan}>Loading tasks…</td></tr>}
      {state.failed && <tr className="ss-sub"><td colSpan={colSpan}>Couldn't load this project's tasks.</td></tr>}
      {!state.loading && !state.failed && state.tasks.length === 0 && <tr className="ss-sub"><td colSpan={colSpan}>No tasks yet.</td></tr>}
      {state.tasks.map((t) => (
        <tr key={t.id} className="ss-sub">
          <td colSpan={2} style={{ paddingLeft: 34 }}><Link to={`/tasks?highlight=${encodeURIComponent(t.id)}`}>{t.title}</Link></td>
          <td colSpan={colSpan - 2}>
            <StatusPill status={t.status} />
            {t.dueDate && <span className="ss-note" style={{ marginLeft: 8 }}>due {String(t.dueDate).slice(0, 10)}</span>}
          </td>
        </tr>
      ))}
    </>
  );
}

export default function StatusOverviewTab() {
  const [search, setSearch] = useSearchParams();
  const filters = useMemo(() => filtersFromSearch(search), [search]);
  const [open, setOpen] = useState(() => new Set());
  // Loading is derived: the answer on screen belongs to an older request until its key matches the current one.
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState({ key: null, data: null, error: false });
  // Every status seen so far, so a filter chip doesn't vanish once it filters its own status out.
  const [seen, setSeen] = useState({ project: [], task: [] });

  const apiParams = useMemo(() => filtersToApiParams(filters), [filters]);
  const key = `${JSON.stringify(apiParams)}#${attempt}`;

  useEffect(() => {
    let live = true;
    getStatusReport(apiParams)
      .then((res) => {
        if (!live) return;
        const data = res.data || {};
        setSeen((prev) => ({
          project: [...new Set([...prev.project, ...(data.projectsByStatus || []).map((x) => x.status)])],
          task: [...new Set([...prev.task, ...(data.tasksByStatus || []).map((x) => x.status)])],
        }));
        setResult({ key, data, error: false });
      })
      .catch(() => live && setResult({ key, data: null, error: true }));
    return () => { live = false; };
  }, [apiParams, key]);

  const report = result.data;
  const state = result.error && result.key === key ? "error" : result.key === key ? "ready" : "loading";
  const load = () => setAttempt((n) => n + 1);

  const setFilters = (next) => setSearch(filtersToSearch(next, search), { replace: true });
  const projectStatusOptions = [...new Set([...seen.project, ...filters.projectStatus])];
  const taskStatusOptions = [...new Set([...seen.task, ...filters.taskStatus])];

  const summary = report?.summary || {};
  const taskStatuses = report?.taskStatuses || [];
  const colSpan = taskStatuses.length + 5;

  const toggleRow = (id) => setOpen((prev) => {
    const n = new Set(prev);
    if (n.has(id)) n.delete(id); else n.add(id);
    return n;
  });

  return (
    <div id="status-overview-content">
      <div className="ss-filters">
        {projectStatusOptions.length > 0 && (
          <div className="ss-filter-group" role="group" aria-label="Project status">
            <span className="ss-filter-label">Projects</span>
            {projectStatusOptions.map((s) => (
              <button key={s} type="button" className="ss-chip" aria-pressed={filters.projectStatus.includes(s)}
                onClick={() => setFilters({ ...filters, projectStatus: toggle(filters.projectStatus, s) })}>{statusText(s)}</button>
            ))}
          </div>
        )}
        {taskStatusOptions.length > 0 && (
          <div className="ss-filter-group" role="group" aria-label="Task status">
            <span className="ss-filter-label">Tasks</span>
            {taskStatusOptions.map((s) => (
              <button key={s} type="button" className="ss-chip" aria-pressed={filters.taskStatus.includes(s)}
                onClick={() => setFilters({ ...filters, taskStatus: toggle(filters.taskStatus, s) })}>{statusText(s)}</button>
            ))}
          </div>
        )}
        <div className="ss-filter-group" role="group" aria-label="Priority">
          <span className="ss-filter-label">Priority</span>
          {PRIORITIES.map((p) => (
            <button key={p} type="button" className="ss-chip" aria-pressed={filters.priority.includes(p)}
              onClick={() => setFilters({ ...filters, priority: toggle(filters.priority, p) })}>{statusText(p)}</button>
          ))}
        </div>
        <label className="ss-check">
          <input type="checkbox" checked={filters.includeArchived}
            onChange={(e) => setFilters({ ...filters, includeArchived: e.target.checked })} />
          Include archived
        </label>
        {hasActiveFilters(filters) && (
          <button type="button" className="btn-secondary" style={{ fontSize: 12 }}
            onClick={() => setFilters({ projectStatus: [], taskStatus: [], priority: [], includeArchived: false })}>Clear filters</button>
        )}
        <div className="ss-actions">
          <button type="button" className="btn-secondary" style={{ fontSize: 12 }} disabled={!report?.rows?.length}
            onClick={() => exportToCSV(reportToCsvRows(report), "status-overview")}>
            <Download size={13} aria-hidden="true" /> CSV
          </button>
        </div>
      </div>

      {state === "error" && (
        <div className="ss-card ss-empty">
          Couldn't load the status report. <button type="button" className="btn-secondary" onClick={load}>Try again</button>
        </div>
      )}
      {state === "loading" && !report && <div className="analytics-loading"><div className="analytics-spinner" /></div>}

      {report && state !== "error" && (
        <div style={{ opacity: state === "loading" ? 0.6 : 1 }} aria-busy={state === "loading"}>
          <div className="ss-tiles">
            <Tile value={summary.totalProjects ?? 0} label="Projects" to="/projects" />
            <Tile value={summary.totalTasks ?? 0} label="Tasks" to="/tasks" />
            <Tile value={summary.inProgressTasks ?? 0} label="In progress" to={tasksLink({ status: "IN_PROGRESS" })} />
            <Tile value={summary.overdueTasks ?? 0} label="Overdue tasks" to={tasksLink({ filter: "overdue" })} bad />
            <Tile value={summary.blockedTasks ?? 0} label="Blocked tasks" bad />
            <Tile value={summary.recentlyDone ?? 0} label="Done in last 7 days" />
          </div>

          <div className="ss-dist">
            <Distribution title="Projects by status" items={report.projectsByStatus || []} linkFor={projectsLink} />
            <Distribution title="Tasks by status" items={report.tasksByStatus || []} linkFor={(s) => tasksLink({ status: s })} />
          </div>

          {(report.rows || []).length === 0 ? (
            <div className="ss-card ss-empty">
              {hasActiveFilters(filters) ? "No projects match these filters." : "No projects yet. Create one and its status will show up here."}
            </div>
          ) : (
            <div className="ss-table-wrap">
              <table className="ss-table">
                <thead>
                  <tr>
                    <th>Project</th>
                    <th>Status</th>
                    {taskStatuses.map((s) => <th key={s} className="num">{statusText(s)}</th>)}
                    <th className="num">Overdue</th>
                    <th className="num">Blocked</th>
                    <th>Progress</th>
                  </tr>
                </thead>
                <tbody>
                  {report.rows.map((r) => {
                    const key = r.projectId || "none";
                    const isOpen = open.has(key);
                    return (
                      <RowGroup key={key} row={r} taskStatuses={taskStatuses} isOpen={isOpen} onToggle={() => toggleRow(key)} colSpan={colSpan} />
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
          <div className="ss-note">
            Progress counts every finished status (done, closed, cancelled…). "Done in last 7 days" uses the task's last update.
          </div>
        </div>
      )}
    </div>
  );
}

function RowGroup({ row: r, taskStatuses, isOpen, onToggle, colSpan }) {
  const count = (s) => r.tasksByStatus?.[s] || 0;
  return (
    <>
      <tr>
        <td>
          {r.projectId ? (
            <button type="button" className="ss-expand" aria-expanded={isOpen} aria-label={`${isOpen ? "Hide" : "Show"} tasks of ${r.name}`} onClick={onToggle}>
              {isOpen ? <ChevronDown size={14} aria-hidden="true" /> : <ChevronRight size={14} aria-hidden="true" />}
            </button>
          ) : <span style={{ display: "inline-block", width: 20 }} />}
          {r.projectId ? <Link to={`/projects?highlight=${encodeURIComponent(r.projectId)}`}>{r.name}</Link> : r.name}
          {r.archived && <span className="ss-note"> (archived)</span>}
        </td>
        <td>{r.status ? <StatusPill status={r.status} /> : "—"}{r.overdue && <span className="ss-bad" style={{ marginLeft: 6 }}>overdue</span>}</td>
        {taskStatuses.map((s) => (
          <td key={s} className={`num${count(s) ? "" : " ss-zero"}`}>
            {count(s) && r.projectId ? <Link to={tasksLink({ projectId: r.projectId, status: s })}>{count(s)}</Link> : count(s)}
          </td>
        ))}
        <td className={`num${r.overdueTasks ? " ss-bad" : " ss-zero"}`}>{r.overdueTasks || 0}</td>
        <td className={`num${r.blockedTasks ? " ss-bad" : " ss-zero"}`}>{r.blockedTasks || 0}</td>
        <td>
          <span className="ss-progress" aria-hidden="true"><span style={{ width: `${r.progress || 0}%` }} /></span>
          {r.progress || 0}% <span className="ss-note">({r.doneTasks || 0}/{r.totalTasks || 0})</span>
        </td>
      </tr>
      {isOpen && r.projectId && <ProjectTasks projectId={r.projectId} colSpan={colSpan} />}
    </>
  );
}
