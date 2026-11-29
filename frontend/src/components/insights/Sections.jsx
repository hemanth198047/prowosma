import { Link } from "react-router-dom";
import { LineChart, Line, BarChart, Bar, ReferenceLine } from "recharts";
import ChartCard from "./ChartCard";
import { Unavailable } from "./DataNotes";
import { DELIVERY_UNAVAILABLE, WORKLOAD_UNAVAILABLE, GOALS_UNAVAILABLE } from "../../utils/insightsUnavailable";
import { Kpi, HealthBadge, SeverityBadge, Axes } from "./parts";
import { ResponsiveContainer, Legend } from "recharts";
import { withLabels, sum } from "../../utils/insightsChart";
import { SERIES, PRIORITY_COLOUR, pctOrNone, daysOrNone, changeText, rangeDays, formatDate } from "../../utils/insights";
import { statusText } from "../../utils/statusText";

const H = 260;
const Grid = ({ children }) => <div className="ins-grid">{children}</div>;
const Kpis = ({ children }) => <div className="ins-kpis">{children}</div>;
const days = (d) => rangeDays(d.window.from, d.window.to);

function Trend({ rows, kind, series }) {
  const data = withLabels(rows, kind);
  return (
    <ResponsiveContainer width="100%" height={H}>
      <LineChart data={data} margin={{ top: 8, right: 12, left: 0, bottom: 0 }}>
        <Axes unit="Tasks" />
        <Legend />
        {series.map((s) => <Line key={s.key} type="monotone" dataKey={s.key} name={s.name} stroke={s.colour} strokeWidth={2} strokeDasharray={s.dash} dot={{ r: 3 }} />)}
      </LineChart>
    </ResponsiveContainer>
  );
}

function Bars({ rows, nameKey, valueKey = "count", name = "Tasks", colour = SERIES.blue, height = H, vertical = true }) {
  const data = (rows || []).map((r) => ({ ...r, label: r[nameKey] }));
  return (
    <ResponsiveContainer width="100%" height={height}>
      <BarChart data={data} layout={vertical ? "vertical" : "horizontal"} margin={{ top: 4, right: 16, left: 0, bottom: 0 }}>
        <Axes layout={vertical ? "vertical" : "horizontal"} unit={name} />
        <Bar dataKey={valueKey} name={name} fill={colour} radius={[0, 3, 3, 0]} />
      </BarChart>
    </ResponsiveContainer>
  );
}

const T_THROUGHPUT = { columns: [{ key: "label", label: "Period starting" }, { key: "created", label: "Created", num: true }, { key: "completed", label: "Completed", num: true }] };

export function Overview({ data, onDrill }) {
  const k = data.kpis, kind = data.window.bucket, n = days(data);
  const health = data.projectHealth;
  const through = withLabels(data.throughput, kind);
  const upcoming = data.upcoming || [];
  const risks = data.risks || { open: 0, top: [], bySeverity: [] };
  return (
    <>
      <Kpis>
        <Kpi label="Open tasks" value={k.openTasks} drill={{ metric: "open", title: "Open tasks" }} onDrill={onDrill} hint="Right now" />
        <Kpi label="Overdue tasks" value={k.overdueTasks} drill={{ metric: "overdue", title: "Overdue tasks" }} onDrill={onDrill} hint="Open and past due" />
        <Kpi label="Completed" value={k.completed.current} drill={{ metric: "completed", title: "Completed in range" }} onDrill={onDrill} hint={changeText(k.completed, n)} />
        <Kpi label="Created" value={k.created.current} drill={{ metric: "created", title: "Created in range" }} onDrill={onDrill} hint={changeText(k.created, n)} />
        <Kpi label="On-time rate" value={pctOrNone(k.onTime.rate)} drill={{ metric: "ontime", title: "Finished on time" }} onDrill={onDrill}
          hint={k.onTime.completedWithDueDate ? `${k.onTime.onTime} of ${k.onTime.completedWithDueDate} with a due date` : "No finished tasks with a due date"} />
      </Kpis>
      <Grid>
        <ChartCard title="Project health" unit="Projects, worst first" wide empty={!health.projects.length} emptyText="No projects match these filters."
          how={data.definitions.health}
          table={{ columns: [{ key: "name", label: "Project" }, { key: "healthLabel", label: "Health" }, { key: "reason", label: "Why" }, { key: "progress", label: "Done %", num: true }, { key: "openTasks", label: "Open", num: true }, { key: "overdueTasks", label: "Overdue", num: true }],
            rows: health.projects.map((p) => ({ ...p, healthLabel: p.health })) }}
          headerExtra={<span className="ins-counts">{health.counts.filter((c) => c.count > 0).map((c) => <HealthBadge key={c.health} health={c.health} />)}</span>}>
          <div className="ins-table-wrap" tabIndex={0} role="region" /* eslint-disable-line jsx-a11y/no-noninteractive-tabindex -- scrollable region must be keyboard-reachable */ aria-label="Project health list">
            <table className="ins-table">
              <thead><tr><th scope="col">Project</th><th scope="col">Health</th><th scope="col">Why</th><th scope="col" className="num">Done</th><th scope="col" className="num">Open</th><th scope="col" className="num">Overdue</th></tr></thead>
              <tbody>
                {health.projects.slice(0, 15).map((p) => (
                  <tr key={p.id}>
                    <td><Link to={`/tasks?projectId=${encodeURIComponent(p.id)}`}>{p.name}</Link></td>
                    <td><HealthBadge health={p.health} /></td><td>{p.reason}</td>
                    <td className="num">{p.progress}%</td><td className="num">{p.openTasks}</td><td className="num">{p.overdueTasks}</td>
                  </tr>
                ))}
              </tbody>
            </table>
            {health.projects.length > 15 && <div className="ins-note">Showing 15 of {health.projects.length}. Use "Show as table" for all.</div>}
          </div>
        </ChartCard>
        <ChartCard title="Tasks created and completed" unit={`Tasks per ${kind}`} how={data.definitions.completed} empty={!through.length}
          table={{ ...T_THROUGHPUT, rows: through }}>
          <Trend rows={data.throughput} kind={kind} series={[{ key: "created", name: "Created", colour: SERIES.blue }, { key: "completed", name: "Completed", colour: SERIES.green, dash: "5 3" }]} />
        </ChartCard>
        <ChartCard title="Open work by project" unit="Open tasks, top 10 projects" empty={!data.openByProject.length}
          table={{ columns: [{ key: "project", label: "Project" }, { key: "count", label: "Open tasks", num: true }], rows: data.openByProject }}>
          <Bars rows={data.openByProject} nameKey="project" name="Open tasks" height={Math.max(160, data.openByProject.length * 32)} />
        </ChartCard>
        <ChartCard title="Open work by team" unit="Open tasks; a task counts once for each team it touches" empty={!data.openByTeam.length} emptyText="No teams with open work, or no teams set up."
          table={{ columns: [{ key: "team", label: "Team" }, { key: "count", label: "Open tasks", num: true }], rows: data.openByTeam }}>
          <Bars rows={data.openByTeam} nameKey="team" name="Open tasks" colour={SERIES.purple} height={Math.max(160, data.openByTeam.length * 32)} />
        </ChartCard>
        <ChartCard title="Upcoming deadlines" unit="Next 30 days" empty={!upcoming.length} emptyText="Nothing due in the next 30 days."
          table={{ columns: [{ key: "date", label: "Date" }, { key: "kind", label: "Kind" }, { key: "title", label: "Title" }], rows: upcoming.map((u) => ({ ...u, date: formatDate(u.date) })) }}>
          <ul className="ins-list">
            {upcoming.map((u, i) => <li key={i}><span className="ins-list-date">{formatDate(u.date)}</span><span className="ins-tag">{u.kind}</span> {u.title}</li>)}
          </ul>
        </ChartCard>
        <ChartCard title="Open risks and issues" unit={`${risks.open} open, by severity (impact × probability)`} how={data.definitions.risks} empty={!risks.open} emptyText="No open risks or issues."
          table={{ columns: [{ key: "title", label: "Title" }, { key: "type", label: "Type" }, { key: "severity", label: "Severity" }, { key: "project", label: "Project" }, { key: "ageDays", label: "Age (days)", num: true }], rows: risks.top }}>
          <ul className="ins-list">
            {risks.top.map((r) => <li key={r.id}><SeverityBadge severity={r.severity} /> {r.title} <span className="ins-muted">{statusText(r.type)}{r.project ? ` · ${r.project}` : ""} · {r.ageDays} days old</span></li>)}
          </ul>
        </ChartCard>
        <ChartCard title="Goals at a glance" unit="Goals by status" empty={!data.goals.total} emptyText="No goals yet."
          table={{ columns: [{ key: "status", label: "Status" }, { key: "count", label: "Goals", num: true }], rows: data.goals.byStatus }}>
          <Bars rows={data.goals.byStatus.map((r) => ({ ...r, status: statusText(r.status) }))} nameKey="status" name="Goals" colour={SERIES.green} height={Math.max(140, data.goals.byStatus.length * 34)} />
          <div className="ins-note">{data.goals.activeAverageProgress == null ? "No active goals." : `Active goals average ${data.goals.activeAverageProgress}% progress; ${data.goals.lowConfidence} with low confidence.`}</div>
        </ChartCard>
      </Grid>
    </>
  );
}

export function Delivery({ data, onDrill }) {
  const kind = data.window.bucket, n = days(data);
  const ot = data.onTime, ct = data.cycleTime;
  const prio = withLabels(data.priorityOverTime, kind);
  const hours = withLabels(data.loggedHours, kind);
  const flow = data.flow.map((r) => ({ ...r, label: statusText(r.status) }));
  const stat = (s) => (s && s.n ? `${s.medianDays} days` : "No data");
  return (
    <>
      <Kpis>
        <Kpi label="On-time rate" value={pctOrNone(ot.rate)} drill={{ metric: "ontime", title: "Finished on or before the due day" }} onDrill={onDrill}
          hint={ot.completedWithDueDate ? `${ot.late} late of ${ot.completedWithDueDate}${data.onTimePrevious.rate != null ? ` · before: ${data.onTimePrevious.rate}%` : ""}` : "No finished tasks with a due date"} />
        <Kpi label="Median cycle time" value={stat(ct.cycle)} hint={ct.cycle.n ? `85% within ${ct.cycle.p85Days} days · ${ct.cycle.n} tasks` : "Needs tasks moved to In progress"} />
        <Kpi label="Median lead time" value={stat(ct.lead)} hint={ct.lead.n ? `85% within ${ct.lead.p85Days} days · ${ct.lead.n} tasks` : undefined} />
        <Kpi label="Reopened" value={data.reopened.count} drill={{ metric: "reopened", title: "Reopened tasks" }} onDrill={onDrill} hint={`${data.reopened.previous} in the previous ${n} days`} />
        <Kpi label="Blocked now" value={data.blocked.count} drill={{ metric: "blocked", title: "Blocked tasks" }} onDrill={onDrill} hint="Waiting on unfinished work" />
      </Kpis>
      <Grid>
        <ChartCard title="Tasks created and completed" unit={`Tasks per ${kind}`} how={data.definitions.completed} empty={!data.throughput.length}
          table={{ ...T_THROUGHPUT, rows: withLabels(data.throughput, kind) }}>
          <Trend rows={data.throughput} kind={kind} series={[{ key: "created", name: "Created", colour: SERIES.blue }, { key: "completed", name: "Completed", colour: SERIES.green, dash: "5 3" }]} />
        </ChartCard>
        <ChartCard title="Overdue work by age" unit="Open overdue tasks, days past due" how={data.definitions.aging} empty={sum(data.overdueAging, "count") === 0} emptyText="No overdue tasks."
          table={{ columns: [{ key: "bucket", label: "Days past due" }, { key: "count", label: "Tasks", num: true }], rows: data.overdueAging }}
          headerExtra={<button type="button" className="ins-link-btn" onClick={() => onDrill({ metric: "overdue", title: "Overdue tasks" })}>View tasks</button>}>
          <Bars rows={data.overdueAging} nameKey="bucket" name="Tasks" colour={SERIES.red} />
        </ChartCard>
        <ChartCard title="Where work sits today" unit="Tasks per status, a snapshot" how={data.definitions.flow} empty={sum(data.flow, "count") === 0}
          note="This is a snapshot. A flow-over-time chart needs a full status history, which isn't recorded."
          table={{ columns: [{ key: "label", label: "Status" }, { key: "count", label: "Tasks", num: true }], rows: flow }}>
          <Bars rows={flow} nameKey="label" name="Tasks" colour={SERIES.purple} />
        </ChartCard>
        <ChartCard title="New tasks by priority" unit={`Tasks created per ${kind}`} empty={prio.every((r) => !r.HIGH && !r.MEDIUM && !r.LOW)}
          table={{ columns: [{ key: "label", label: "Period starting" }, { key: "HIGH", label: "High", num: true }, { key: "MEDIUM", label: "Medium", num: true }, { key: "LOW", label: "Low", num: true }], rows: prio }}>
          <ResponsiveContainer width="100%" height={H}>
            <BarChart data={prio} margin={{ top: 8, right: 12, left: 0, bottom: 0 }}>
              <Axes unit="Tasks" /><Legend />
              {["HIGH", "MEDIUM", "LOW"].map((p) => <Bar key={p} dataKey={p} name={statusText(p)} stackId="p" fill={PRIORITY_COLOUR[p]} />)}
            </BarChart>
          </ResponsiveContainer>
        </ChartCard>
        <ChartCard title="Hours logged" unit={`Hours per ${kind}, from time logs`} how={data.definitions.hours} empty={sum(hours, "hours") === 0} emptyText="No time was logged in this range."
          table={{ columns: [{ key: "label", label: "Period starting" }, { key: "hours", label: "Hours", num: true }], rows: hours }}>
          <ResponsiveContainer width="100%" height={H}>
            <BarChart data={hours} margin={{ top: 8, right: 12, left: 0, bottom: 0 }}><Axes unit="Hours" /><Bar dataKey="hours" name="Hours" fill={SERIES.orange} /></BarChart>
          </ResponsiveContainer>
        </ChartCard>
      </Grid>
      <Unavailable items={DELIVERY_UNAVAILABLE} />
    </>
  );
}

export function Workload({ data, onDrill }) {
  const u = data.unassigned;
  const people = data.people || [];
  return (
    <>
      <Kpis>
        <Kpi label="People with open work" value={people.filter((p) => p.open > 0).length} hint="Counts assigned tasks, not performance" />
        <Kpi label="Unassigned open tasks" value={u.total} drill={{ metric: "unassigned", title: "Unassigned open tasks" }} onDrill={onDrill} />
        <Kpi label="Waiting on other work" value={data.waitingOnOthers.count} drill={{ metric: "blocked", title: "Blocked tasks" }} onDrill={onDrill} hint="Dependencies not yet finished" />
        <Kpi label="Distinct assigned tasks" value={data.distinctTasks} hint="A shared task is counted once here" />
      </Kpis>
      <Grid>
        <ChartCard title="Assigned work per person" unit="Tasks. A shared task counts for each assignee" how={data.definitions.workload} wide empty={!people.length} emptyText="No assigned work for these filters."
          table={{ columns: [{ key: "name", label: "Person" }, { key: "open", label: "Open", num: true }, { key: "overdue", label: "Overdue", num: true }, { key: "completed", label: "Completed in range", num: true }, { key: "openShare", label: "Share of open work %", num: true }], rows: people }}>
          <ResponsiveContainer width="100%" height={Math.max(180, people.length * 40)}>
            <BarChart data={people.map((p) => ({ ...p, label: p.name }))} layout="vertical" margin={{ top: 4, right: 16, left: 0, bottom: 0 }}>
              <Axes layout="vertical" /><Legend />
              <Bar dataKey="open" name="Open" fill={SERIES.blue} />
              <Bar dataKey="overdue" name="Overdue" fill={SERIES.red} />
              <Bar dataKey="completed" name="Completed in range" fill={SERIES.green} />
            </BarChart>
          </ResponsiveContainer>
        </ChartCard>
        <ChartCard title="Unassigned work by project" unit="Open tasks nobody owns" how={data.definitions.unassigned} empty={!u.total} emptyText="Every open task has an owner."
          table={{ columns: [{ key: "project", label: "Project" }, { key: "count", label: "Tasks", num: true }], rows: u.byProject }}>
          <Bars rows={u.byProject} nameKey="project" name="Tasks" colour={SERIES.orange} height={Math.max(160, u.byProject.length * 32)} />
        </ChartCard>
        <ChartCard title="Unassigned work by priority" unit="Open tasks" empty={!u.total}
          table={{ columns: [{ key: "label", label: "Priority" }, { key: "count", label: "Tasks", num: true }], rows: u.byPriority.map((r) => ({ ...r, label: statusText(r.priority) })) }}>
          <Bars rows={u.byPriority.map((r) => ({ ...r, label: statusText(r.priority) }))} nameKey="label" name="Tasks" colour={SERIES.red} height={160} />
        </ChartCard>
        <ChartCard title="Unassigned work by age" unit="Open tasks, since creation" empty={!u.total}
          table={{ columns: [{ key: "age", label: "Age" }, { key: "count", label: "Tasks", num: true }], rows: u.byAge }}>
          <Bars rows={u.byAge} nameKey="age" name="Tasks" colour={SERIES.purple} height={160} />
        </ChartCard>
      </Grid>
      <Unavailable items={WORKLOAD_UNAVAILABLE} />
    </>
  );
}

const dayLabel = (iso) => { const [, m, d] = String(iso).slice(0, 10).split("-").map(Number); return `${d} ${["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"][m - 1]}`; };

/** Burndown and velocity for Prowosma's sprints. */
export function Sprints({ data, onSprint }) {
  const list = data.sprints || [];
  const b = data.burndown, v = data.velocity;
  if (!list.length) {
    return <div className="ins-empty">No sprints with a start and end date yet. Create a sprint and add tasks to see its burndown and velocity.</div>;
  }
  const unit = b?.unit || v.unit;
  const bdays = (b?.days || []).map((x) => ({ ...x, label: dayLabel(x.date) }));
  const vrows = (v.sprints || []).map((x) => ({ ...x, label: x.name }));
  const sel = list.find((x) => x.id === data.selected);
  const pace = b?.pace === "BEHIND" ? "▲ Behind the ideal line" : b?.pace === "ON_OR_AHEAD" ? "✓ On or ahead of the ideal line" : null;
  return (
    <>
      <Kpis>
        <Kpi label="Sprint" value={sel ? sel.name : "None"} hint={sel ? `${formatDate(sel.startDate)} – ${formatDate(sel.endDate)} · ${statusText(sel.status)}` : undefined} />
        <Kpi label={`Remaining (${unit})`} value={b?.remaining ?? "Not started"} hint={pace || undefined} />
        <Kpi label={`Scope at start (${unit})`} value={b ? b.startScope : "–"} hint={b && b.addedScope > 0 ? `+${b.addedScope} added since` : "Nothing added since"} />
        <Kpi label={`Average velocity (${v.unit})`} value={v.average ?? "No data"} hint={v.averagedOver ? `Last ${v.averagedOver} finished sprint${v.averagedOver === 1 ? "" : "s"}` : "Needs a finished sprint with estimates"} />
      </Kpis>
      <Grid>
        <ChartCard title={sel ? `Burndown: ${sel.name}` : "Burndown"} unit={`Remaining work in ${unit}, per day`} how={data.definitions.burndown} wide empty={!b || !bdays.length}
          headerExtra={(
            <label className="ins-select ins-inline">Sprint
              <select value={data.selected || ""} onChange={(e) => onSprint(e.target.value)}>
                {list.map((x) => <option key={x.id} value={x.id}>{x.name} ({statusText(x.status)})</option>)}
              </select>
            </label>
          )}
          note={[b && b.unestimatedTasks > 0 ? `${b.unestimatedTasks} task${b.unestimatedTasks === 1 ? " has" : "s have"} no story points and count as 0.` : null,
            b && unit === "tasks" ? "No tasks in this sprint have story points, so it is measured in tasks." : null,
            b?.daysCapped ? "Only the first 120 days are shown." : null].filter(Boolean).join(" ") || undefined}
          table={{ columns: [{ key: "label", label: "Day" }, { key: "remaining", label: `Remaining (${unit})`, num: true }, { key: "ideal", label: "Ideal", num: true }, { key: "scope", label: "Total scope", num: true }, { key: "completed", label: "Completed so far", num: true }], rows: bdays }}>
          <ResponsiveContainer width="100%" height={300}>
            <LineChart data={bdays} margin={{ top: 8, right: 16, left: 0, bottom: 0 }}>
              <Axes unit={unit === "points" ? "Story points" : "Tasks"} /><Legend />
              <Line type="stepAfter" dataKey="scope" name="Total scope" stroke={SERIES.orange} strokeWidth={1.5} dot={false} />
              <Line type="linear" dataKey="ideal" name="Ideal" stroke={SERIES.grey} strokeWidth={2} strokeDasharray="6 4" dot={false} />
              <Line type="monotone" dataKey="remaining" name="Remaining" stroke={SERIES.blue} strokeWidth={3} dot={{ r: 3 }} connectNulls={false} />
            </LineChart>
          </ResponsiveContainer>
        </ChartCard>
        <ChartCard title="Velocity" unit={`${v.unit === "points" ? "Story points" : "Tasks"} per sprint, last ${vrows.length}`} how={data.definitions.velocity} wide empty={!vrows.length} emptyText="No sprints have started yet."
          note={vrows.some((r) => !r.estimated) ? "Sprints with no story points are not charted when others have them." : undefined}
          table={{ columns: [{ key: "name", label: "Sprint" }, { key: "status", label: "Status" }, { key: "committed", label: "Committed", num: true }, { key: "added", label: "Added later", num: true }, { key: "completed", label: "Completed", num: true }, { key: "completionRate", label: "Completed %", num: true }], rows: vrows.map((r) => ({ ...r, status: statusText(r.status) })) }}>
          <ResponsiveContainer width="100%" height={300}>
            <BarChart data={vrows} margin={{ top: 8, right: 16, left: 0, bottom: 0 }}>
              <Axes unit={v.unit === "points" ? "Story points" : "Tasks"} /><Legend />
              <Bar dataKey="committed" name="Committed" fill={SERIES.grey} />
              <Bar dataKey="completed" name="Completed (velocity)" fill={SERIES.green} />
              {v.average != null && <ReferenceLine y={v.average} stroke={SERIES.purple} strokeDasharray="4 3" label={{ value: `Average ${v.average}`, position: "insideTopRight", fontSize: 11 }} />}
            </BarChart>
          </ResponsiveContainer>
        </ChartCard>
      </Grid>
    </>
  );
}

export function Goals({ data }) {
  const s = data.summary, goals = data.goals || [];
  return (
    <>
      <Kpis>
        <Kpi label="Goals" value={s.total} />
        <Kpi label="Average progress (active)" value={s.activeAverageProgress == null ? "No data" : `${s.activeAverageProgress}%`} hint="As entered by goal owners" />
        <Kpi label="Low confidence" value={s.lowConfidence} hint="Active goals under 40%" />
      </Kpis>
      <Grid>
        <ChartCard title="Goal progress" unit="Percent complete, active goals first" how={data.definitions.goals} wide empty={!goals.length} emptyText="No goals yet."
          table={{ columns: [{ key: "title", label: "Goal" }, { key: "status", label: "Status" }, { key: "owner", label: "Owner" }, { key: "progress", label: "Progress %", num: true }, { key: "confidence", label: "Confidence %", num: true }, { key: "linkedTasks", label: "Linked tasks", num: true }, { key: "linkedTasksDone", label: "Done", num: true }, { key: "daysSinceCheckIn", label: "Days since check-in", num: true }], rows: goals }}>
          <div className="ins-table-wrap" tabIndex={0} role="region" /* eslint-disable-line jsx-a11y/no-noninteractive-tabindex -- scrollable region must be keyboard-reachable */ aria-label="Goal progress list">
            <table className="ins-table">
              <thead><tr><th scope="col">Goal</th><th scope="col">Progress</th><th scope="col" className="num">Confidence</th><th scope="col" className="num">Linked tasks</th><th scope="col">Last check-in</th></tr></thead>
              <tbody>
                {goals.map((g) => (
                  <tr key={g.id}>
                    <td>{g.title}<div className="ins-muted">{statusText(g.status)}{g.owner ? ` · ${g.owner}` : ""}{g.targetDate ? ` · target ${formatDate(g.targetDate)}` : ""}</div></td>
                    <td><div className="ins-meter" role="img" aria-label={`${g.progress}% complete`}><span style={{ width: `${Math.min(100, g.progress)}%` }} /></div><span className="ins-meter-text">{g.progress}%</span></td>
                    <td className="num">{g.confidence}%</td>
                    <td className="num">{g.linkedTasks ? `${g.linkedTasksDone} of ${g.linkedTasks} done` : "None"}</td>
                    <td>{g.daysSinceCheckIn == null ? "Never" : g.daysSinceCheckIn === 0 ? "Today" : `${g.daysSinceCheckIn} days ago`}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </ChartCard>
      </Grid>
      <Unavailable items={GOALS_UNAVAILABLE} />
    </>
  );
}

export function People({ data }) {
  const m = data.members, lv = data.leave;
  const added = withLabels(m.added, data.window.bucket);
  const byPeriod = withLabels(lv.byPeriod, data.window.bucket).map((r) => ({ ...r, people: r.suppressed ? "Hidden" : r.people, days: r.suppressed ? null : r.days }));
  return (
    <>
      <div className="ins-banner" role="note"><strong>Privacy</strong><ul><li>Only totals are shown, never individuals. Groups under {data.minGroupSize} people are hidden. Available to admins and HR only.</li></ul></div>
      <Grid>
        <ChartCard title="Team size" unit="Members" empty={m.suppressed} emptyText={m.reason}
          table={{ columns: [{ key: "label", label: "Period starting" }, { key: "count", label: "Members added", num: true }], rows: added }}>
          <div className="ins-big">{m.total}<span> members now</span></div>
          <ResponsiveContainer width="100%" height={200}>
            <BarChart data={added} margin={{ top: 8, right: 12, left: 0, bottom: 0 }}><Axes unit="Added" /><Bar dataKey="count" name="Members added" fill={SERIES.blue} /></BarChart>
          </ResponsiveContainer>
        </ChartCard>
        <ChartCard title="Approved leave" unit={`Days per ${data.window.bucket}; small groups hidden`} empty={!lv.available} emptyText={lv.reason}
          note={lv.suppressedGroups ? `${lv.suppressedGroups} group${lv.suppressedGroups === 1 ? "" : "s"} hidden because fewer than ${data.minGroupSize} people.` : undefined}
          table={{ columns: [{ key: "label", label: "Period starting" }, { key: "people", label: "People", num: true }, { key: "days", label: "Days", num: true }], rows: byPeriod }}>
          <ResponsiveContainer width="100%" height={H}>
            <BarChart data={byPeriod} margin={{ top: 8, right: 12, left: 0, bottom: 0 }}><Axes unit="Days" /><Bar dataKey="days" name="Leave days" fill={SERIES.green} /></BarChart>
          </ResponsiveContainer>
        </ChartCard>
      </Grid>
      <Unavailable items={(data.unavailable || []).map((u) => ({ name: u.report, why: `Needs: ${u.needs}.` }))} />
    </>
  );
}
