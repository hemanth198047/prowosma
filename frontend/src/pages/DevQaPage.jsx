import { roadmapRows } from "../utils/roadmap";
import { useState } from "react";
import PageHeader from "../components/PageHeader";
import { Bars, Form, Gate, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";

const NEXT = { BACKLOG: ["TODO"], TODO: ["IN_PROGRESS", "BACKLOG"], IN_PROGRESS: ["IN_REVIEW", "TODO"], IN_REVIEW: ["DONE", "IN_PROGRESS"], DONE: ["IN_PROGRESS"] };
const BUG_NEXT = { NEW: ["CONFIRMED", "WONTFIX", "DUPLICATE"], CONFIRMED: ["IN_PROGRESS", "WONTFIX", "DUPLICATE"], IN_PROGRESS: ["FIXED", "CONFIRMED"], FIXED: ["VERIFIED", "REOPENED"], VERIFIED: ["CLOSED", "REOPENED"], REOPENED: ["IN_PROGRESS", "WONTFIX"], CLOSED: ["REOPENED"], WONTFIX: ["REOPENED"], DUPLICATE: ["REOPENED"] };
const NOTE_STATES = ["FIXED", "WONTFIX", "DUPLICATE", "REOPENED"];

/** Software development and QA. Builds, deployments, commits and pull requests are recorded by hand or by an authenticated call; a project can be linked read-only to a GitHub repository (through an approved destination) to pull Actions runs in as builds, and a Playwright JSON report can be imported into a test run. There is no GitLab, Bitbucket or Jenkins connection, no write or deploy access, and no browser runner here. */
export default function DevQaPage() {
  const [tab, setTab] = useState("issues");
  const [pid, setPid] = useState("");
  const [state, reload] = usePage(async () => ({ me: await api.dqMe(), projects: await api.dqProjects(), envs: await api.dqEnvs() }));
  const [run, busy] = useRun(reload);
  return (
    <Gate state={state} name="Development and QA" flag="devqa" onRetry={reload}>{({ me, projects, envs }) => {
      const project = projects.find((p) => p.id === pid) || projects[0];
      return (
        <div className="acc-page">
          <PageHeader title="Development and quality" description="Issues, sprints, releases, tests, builds, deployments and incidents. Builds, deployments, commit and pull request links are entered by people or posted by an authenticated call; GitHub Actions runs can be read in (read-only), a Playwright report can be imported into a test run, and there is no GitLab, Bitbucket or Jenkins connection and no browser-test runner here." />
          {me.manager && <Form title="New project" fields={[{ k: "key", label: "Key (2-6 letters)", req: true }, { k: "name", label: "Name", req: true }, { k: "repoUrl", label: "Repository link (https)" }]} submit="Create" busy={busy} onSubmit={(b) => run(() => api.dqAddProject(b), "Project created.")} />}
          {project ? <>
            <label>Project <select value={project.id} onChange={(e) => setPid(e.target.value)}>{projects.map((p) => <option key={p.id} value={p.id}>{p.key} {p.name}</option>)}</select></label>
            <Tabs tabs={[["issues", "Issues"], ["sprints", "Sprints"], ["releases", "Releases"], ["roadmap", "Roadmap"], ["tests", "Test cases"], ["runs", "Test runs"], ["trace", "Traceability"], ["builds", "Builds and deployments"], ["incidents", "Incidents"], ["env", "Environments and data"], ["metrics", "Quality"]]} value={tab} onChange={setTab} />
            {tab === "issues" && <Issues project={project} envs={envs} manager={me.manager} />}
            {tab === "sprints" && <Sprints project={project} manager={me.manager} />}
            {tab === "roadmap" && <Roadmap project={project} />}
            {tab === "releases" && <Releases project={project} manager={me.manager} />}
            {tab === "tests" && <Cases project={project} manager={me.manager} />}
            {tab === "runs" && <Runs project={project} envs={envs} />}
            {tab === "trace" && <Trace project={project} />}
            {tab === "builds" && <Builds project={project} envs={envs} manager={me.manager} />}
            {tab === "incidents" && <Incidents manager={me.manager} />}
            {tab === "env" && <Envs envs={envs} manager={me.manager} reload={reload} />}
            {tab === "metrics" && <Metrics project={project} />}
          </> : <p>Create a project to begin.</p>}
        </div>
      );
    }}</Gate>
  );
}

function Issues({ project, envs, manager }) {
  const [f, setF] = useState({ type: "", status: "", q: "" });
  const [s, reload] = usePage(() => api.dqIssues({ projectId: project.id, ...f }), [project.id, f.type, f.status, f.q]);
  const [run, busy] = useRun(reload);
  const [open, setOpen] = useState(null);
  return (
    <div>
      <Form title="Raise an issue" fields={[{ k: "type", label: "Type", type: "select", req: true, options: [["BUG", "Bug"], ["STORY", "Story"], ["TASK", "Task"], ["EPIC", "Epic"], ["REQUIREMENT", "Requirement"]] }, { k: "title", label: "Title", req: true }, { k: "description", label: "Description", type: "textarea" }, { k: "priority", label: "Priority", type: "select", options: [["MEDIUM", "Medium"], ["LOW", "Low"], ["HIGH", "High"], ["CRITICAL", "Critical"]] }, { k: "severity", label: "Bug severity", type: "select", options: [["MAJOR", "Major"], ["MINOR", "Minor"], ["CRITICAL", "Critical"], ["BLOCKER", "Blocker"]] }, { k: "steps", label: "Bug: steps to reproduce", type: "textarea" }, { k: "expected", label: "Bug: expected" }, { k: "actual", label: "Bug: actual" }, { k: "environmentId", label: "Bug: environment", type: "select", options: envs.map((e) => [e.id, e.name]) }, { k: "points", label: "Points", type: "number" }, { k: "assignee", label: "Assignee email" }]} submit="Create" busy={busy} onSubmit={(b) => run(() => api.dqAddIssue({ ...b, projectId: project.id, steps: b.steps || (b.type === "BUG" ? "" : undefined) }), "Created.")} />
      <p><label>Type <select value={f.type} onChange={(e) => setF({ ...f, type: e.target.value })}><option value="">All</option>{["BUG", "STORY", "TASK", "EPIC", "REQUIREMENT"].map((t) => <option key={t}>{t}</option>)}</select></label> <label>Search <input value={f.q} onChange={(e) => setF({ ...f, q: e.target.value })} /></label></p>
      <Table rows={s.data || []} cols={[["key", "Key"], ["type", "Type"], ["title", "Title"], ["status", "Status"], ["priority", "Priority"], ["severity", "Severity"], ["assignee", "Assignee"], ["points", "Pts"]]} actions={(i) => <button className="btn btn-secondary" type="button" onClick={() => setOpen(i)}>Open</button>} />
      {open && <div className="crm-panel"><h3>{open.key}: {open.title} ({open.status})</h3>
        <p>{open.description}</p>{open.type === "BUG" && <p><strong>Steps:</strong> {open.steps} <strong>Expected:</strong> {open.expected} <strong>Actual:</strong> {open.actual}</p>}
        <p>{((open.type === "BUG" ? BUG_NEXT : NEXT)[open.status] || []).map((to) => <button key={to} className="btn btn-secondary" type="button" disabled={busy} onClick={async () => { const note = NOTE_STATES.includes(to) ? window.prompt(`Note for ${to}`) : undefined; if (NOTE_STATES.includes(to) && !note) return; const r = await run(() => api.dqMove(open.id, to, note), `Moved to ${to}.`); if (r) setOpen(r); }}>{to.replace(/_/g, " ")}</button>)}</p>
        <button className="btn btn-secondary" type="button" onClick={() => { const commitUrl = window.prompt("Commit link (https)"); if (commitUrl) run(() => api.dqEditIssue(open.id, { commitUrl }), "Linked."); }}>Link a commit</button> <button className="btn btn-secondary" type="button" onClick={() => { const prUrl = window.prompt("Pull request link (https)"); if (prUrl) run(() => api.dqEditIssue(open.id, { prUrl }), "Linked."); }}>Link a pull request</button>
        {(open.commitUrls || []).concat(open.prUrls || []).map((u) => <div key={u}><a href={u} target="_blank" rel="noreferrer">{u}</a></div>)}
        <Table title="History" rows={(open.history || []).map((h, n) => ({ ...h, id: n }))} cols={[["from", "From"], ["to", "To"], ["by", "By"], ["note", "Note"]]} />
        <button className="btn btn-secondary" type="button" onClick={() => setOpen(null)}>Close</button></div>}
    </div>
  );
}

function Roadmap({ project }) {
  const [s] = usePage(async () => ({ sp: await api.dqSprints(project.id), rl: await api.dqReleases(project.id) }), [project.id]);
  if (!s.data) return <p>Loading…</p>;
  const { rows, undated, from, to } = roadmapRows({ sprints: s.data.sp, releases: s.data.rl });
  return (
    <div>
      <p>Sprints and release target dates on one time line{from ? `, ${from} to ${to}` : ""}. Epics are not drawn: they have no start or due dates yet.</p>
      {rows.length === 0 ? <p>Nothing with dates yet. Add a sprint or give a release a target date.</p> : (
        <div role="list" aria-label="Roadmap">
          {rows.map((r, i) => (
            <div key={i} role="listitem" style={{ position: "relative", height: 28, margin: "4px 0", background: "#f1f5f9", borderRadius: 4 }}>
              <div title={`${r.kind}: ${r.label} (${r.start}${r.end !== r.start ? ` to ${r.end}` : ""}) ${r.status || ""}`} style={{ position: "absolute", left: `${r.left}%`, width: `${r.width}%`, top: 0, bottom: 0, background: r.kind === "Release" ? "#7c3aed" : "#2563eb", color: "#fff", borderRadius: 4, fontSize: 12, padding: "4px 6px", overflow: "hidden", whiteSpace: "nowrap" }}>{r.kind === "Release" ? "▲ " : ""}{r.label}</div>
            </div>
          ))}
        </div>
      )}
      {undated.length > 0 && <p>Not shown (no usable dates): {undated.map((u) => `${u.kind} ${u.label}`).join(", ")}</p>}
    </div>
  );
}

function Sprints({ project, manager }) {
  const [s, reload] = usePage(() => api.dqSprints(project.id), [project.id]);
  const [run, busy] = useRun(reload);
  return (
    <div>
      {manager && <Form title="New sprint" fields={[{ k: "name", label: "Name", req: true }, { k: "goal", label: "Goal" }, { k: "startsOn", label: "Starts", type: "date", req: true }, { k: "endsOn", label: "Ends", type: "date", req: true }]} submit="Create" busy={busy} onSubmit={(b) => run(() => api.dqAddSprint({ ...b, projectId: project.id }), "Created.")} />}
      <p>Put an issue in a sprint from its edit call (sprint id); closing a sprint sends unfinished work back to the backlog.</p>
      <Table rows={s.data || []} cols={[["name", "Sprint"], ["status", "Status"], ["startsOn", "Starts"], ["endsOn", "Ends"], ["issueCount", "Issues"], ["points", "Points"], ["pointsDone", "Done"], ["id", "Id"]]} actions={(x) => manager && <>{x.status === "PLANNED" && <button className="btn" type="button" onClick={() => run(() => api.dqSprintAct(x.id, "start"), "Started.")}>Start</button>}{x.status === "ACTIVE" && <button className="btn" type="button" onClick={() => window.confirm("Close it? Unfinished work goes back to the backlog.") && run(() => api.dqSprintAct(x.id, "close"), "Closed.")}>Close</button>}</>} />
    </div>
  );
}

function Releases({ project, manager }) {
  const [s, reload] = usePage(() => api.dqReleases(project.id), [project.id]);
  const [run, busy] = useRun(reload);
  const [rd, setRd] = useState(null);
  return (
    <div>
      {manager && <Form title="New release" fields={[{ k: "version", label: "Version", req: true }, { k: "targetOn", label: "Target date", type: "date" }, { k: "notes", label: "Notes", type: "textarea" }]} submit="Create" busy={busy} onSubmit={(b) => run(() => api.dqAddRelease({ ...b, projectId: project.id }), "Created.")} />}
      <Table rows={s.data || []} cols={[["version", "Version"], ["status", "Status"], ["targetOn", "Target"], ["id", "Id"]]} actions={(r) => <><button className="btn btn-secondary" type="button" onClick={async () => setRd(await api.dqReadiness(r.id))}>Readiness</button>{manager && r.status === "PLANNED" && <button className="btn" type="button" disabled={busy} onClick={async () => { try { await api.dqShip(r.id); reload(); } catch (e) { const why = e?.response?.data?.message || "Not ready."; if (window.confirm(`${why}\nShip anyway?`)) { const reason = window.prompt("Reason for shipping anyway (10+ characters)"); if (reason) run(() => api.dqShip(r.id, { override: true, reason }), "Shipped with an override on record."); } } }}>Ship</button>}</>} />
      {rd && <div className="crm-panel"><h3>Readiness: {rd.version}</h3><p role="status">{rd.ready ? "Ready." : `Not ready: ${rd.blockers.join(" ")}`}</p><Kv data={rd} labels={{ issues: "Issues", unfinished: "Unfinished", requirementsWithoutTests: "Finished requirements with no tests", failingTests: "Linked tests that failed last", testsNeverRun: "Linked tests never run" }} /><Bars title="Open bugs by severity" data={rd.openBugsBySeverity} /></div>}
    </div>
  );
}

function Cases({ project, manager }) {
  const [s, reload] = usePage(() => api.dqCases(project.id), [project.id]);
  const [run, busy] = useRun(reload);
  return (
    <div>
      {manager && <Form title="New test case" fields={[{ k: "title", label: "Title", req: true }, { k: "suite", label: "Suite" }, { k: "steps", label: "Steps, one per line: action | expected", type: "textarea", req: true }, { k: "requirementKeys", label: "Requirement keys (comma separated, e.g. PRO-12)" }, { k: "regression", label: "Part of the regression suite", type: "checkbox" }, { k: "automated", label: "Automated elsewhere", type: "checkbox" }, { k: "automationRef", label: "Where the automation lives (link or name)" }]} submit="Add" busy={busy} onSubmit={(b) => run(() => api.dqSaveCase(null, { projectId: project.id, title: b.title, suite: b.suite, regression: b.regression, automated: b.automated, automationRef: b.automationRef, steps: (b.steps || "").split("\n").filter(Boolean).map((l) => { const [action, expected] = l.split("|").map((x) => x.trim()); return { action, expected }; }), requirementKeys: (b.requirementKeys || "").split(",").map((x) => x.trim()).filter(Boolean) }), "Added.")} />}
      <Table rows={s.data || []} cols={[["key", "Key"], ["title", "Title"], ["suite", "Suite"], ["regression", "Regression", (c) => (c.regression ? "Yes" : "")], ["automated", "Automated", (c) => (c.automated ? "Yes" : "")], ["requirementKeys", "Covers", (c) => (c.requirementKeys || []).join(", ")], ["lastResult", "Last result"]]} />
    </div>
  );
}

function Runs({ project, envs }) {
  const [s, reload] = usePage(async () => ({ runs: await api.dqRuns(project.id), cases: await api.dqCases(project.id) }), [project.id]);
  const [run, busy] = useRun(reload);
  const [open, setOpen] = useState(null);
  const cur = s.data?.runs.find((r) => r.id === open);
  return (
    <div>
      <Form title="Start a run" fields={[{ k: "name", label: "Run name", req: true }, { k: "environmentId", label: "Environment", type: "select", options: envs.map((e) => [e.id, e.name]) }, { k: "buildRef", label: "Build or version tested" }, { k: "regression", label: "Run the whole regression suite", type: "checkbox" }, { k: "caseKeys", label: "Or case keys (comma separated)" }]} submit="Start" busy={busy}
        onSubmit={(b) => { const ids = (b.caseKeys || "").split(",").map((k) => k.trim().toUpperCase()).filter(Boolean).map((k) => s.data.cases.find((c) => c.key === k)?.id).filter(Boolean); return run(() => api.dqStartRun({ projectId: project.id, name: b.name, environmentId: b.environmentId, buildRef: b.buildRef, regression: b.regression, caseIds: ids }), "Run started."); }} />
      <Table rows={s.data?.runs || []} cols={[["name", "Run"], ["status", "Status"], ["buildRef", "Build"], ["counts", "Results", (r) => Object.entries(r.counts || {}).map(([k, v]) => `${k} ${v}`).join(", ")]]} actions={(r) => <button className="btn btn-secondary" type="button" onClick={() => setOpen(r.id)}>Open</button>} />
      {cur && <div className="crm-panel"><h3>{cur.name}</h3>
        <Table rows={cur.results.map((x) => ({ ...x, id: x.caseId }))} cols={[["key", "Case"], ["title", "Title"], ["result", "Result"], ["note", "Note"], ["bugKey", "Bug"]]} actions={(x) => cur.status === "RUNNING" && ["PASS", "FAIL", "BLOCKED", "SKIPPED"].map((result) => <button key={result} className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const note = result === "FAIL" ? window.prompt("What failed?") : undefined; if (result === "FAIL" && !note) return; const bugKey = result === "FAIL" ? window.prompt("Bug key (optional)") || undefined : undefined; run(() => api.dqResult(cur.id, x.caseId, { result, note, bugKey }), "Recorded."); }}>{result}</button>)} />
        {cur.status === "RUNNING" && <PlaywrightImport runId={cur.id} onDone={reload} />}
        {cur.status === "RUNNING" && <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.dqFinishRun(cur.id), "Run finished.")}>Finish run</button>}</div>}
    </div>
  );
}

/** Applies a Playwright JSON report (npx playwright test --reporter=json) to this run. Cases are matched by case key in the test title, by the case's automation reference, or by exact title. Nothing is run here. */
function PlaywrightImport({ runId, onDone }) {
  const [text, setText] = useState("");
  const [res, setRes] = useState(null);
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);
  const go = async () => {
    setErr(""); setRes(null); setBusy(true);
    try { setRes(await api.dqImportPlaywright(runId, text)); onDone && onDone(); }
    catch (e) { setErr(e?.response?.data?.message || "The report could not be imported."); }
    finally { setBusy(false); }
  };
  return (
    <div aria-label="Playwright import">
      <h4>Import a Playwright report</h4>
      <textarea aria-label="Playwright JSON report" rows={4} style={{ width: "100%" }} value={text} onChange={(e) => setText(e.target.value)} />
      <button className="btn btn-secondary" type="button" disabled={busy || !text.trim()} onClick={go}>Import results</button>
      {err && <p role="alert">{err}</p>}
      {res && <p role="status">{res.pass} passed, {res.fail} failed, {res.skipped} skipped. Not matched to a case: {(res.unmatched || []).length}. Matched but not in this run: {(res.notInThisRun || []).length}. {res.note}</p>}
    </div>
  );
}

function Trace({ project }) {
  const [s] = usePage(() => api.dqTrace(project.id), [project.id]);
  return <Table title="Requirement to test coverage" rows={(s.data || []).map((r) => ({ ...r, id: r.key }))} cols={[["key", "Requirement"], ["title", "Title"], ["status", "Status"], ["coverage", "Coverage"], ["cases", "Tests", (r) => r.cases.map((c) => `${c.key}: ${c.lastResult}`).join("; ")]]} />;
}

function Builds({ project, envs, manager }) {
  const [s, reload] = usePage(async () => ({ builds: await api.dqBuilds(project.id), deploys: await api.dqDeploys(project.id) }), [project.id]);
  const [run, busy] = useRun(reload);
  return (
    <div>
      <CiPanel project={project} manager={manager} onSynced={reload} />
      <Form title="Record a build" fields={[{ k: "name", label: "Build", req: true }, { k: "branch", label: "Branch" }, { k: "commit", label: "Commit id" }, { k: "status", label: "Result", type: "select", req: true, options: [["PASSED", "Passed"], ["FAILED", "Failed"], ["RUNNING", "Running"]] }, { k: "url", label: "Link to the build (https)" }, { k: "source", label: "Where it ran (Jenkins, GitHub Actions...)" }]} submit="Record" busy={busy} onSubmit={(b) => run(() => api.dqAddBuild({ ...b, projectId: project.id }), "Recorded.")} />
      <Table rows={s.data?.builds || []} cols={[["name", "Build"], ["branch", "Branch"], ["status", "Result"], ["source", "From"], ["url", "Link", (b) => (b.url ? <a href={b.url} target="_blank" rel="noreferrer">Open</a> : "")]]} />
      {manager && <Form title="Record a deployment" fields={[{ k: "version", label: "Version", req: true }, { k: "environmentId", label: "Environment", type: "select", req: true, options: envs.map((e) => [e.id, e.name]) }, { k: "status", label: "Outcome", type: "select", req: true, options: [["SUCCEEDED", "Succeeded"], ["FAILED", "Failed"], ["ROLLED_BACK", "Rolled back"]] }, { k: "notes", label: "Notes" }]} submit="Record" busy={busy} onSubmit={(b) => run(() => api.dqAddDeploy({ ...b, projectId: project.id }), "Recorded.")} />}
      <Table title="Deployments" rows={s.data?.deploys || []} cols={[["version", "Version"], ["environmentId", "Environment"], ["status", "Outcome"], ["by", "By"], ["notes", "Notes"]]} />
    </div>
  );
}

/** Read-only link to a GitHub repository. The address and token are the ones an administrator approved under Automation connections; nothing is written to GitHub. */
function CiPanel({ project, manager, onSynced }) {
  const [s, reload] = usePage(() => api.dqCi(project.id), [project.id]);
  const [run, busy] = useRun(() => { reload(); onSynced && onSynced(); });
  const [msg, setMsg] = useState("");
  const ci = s.data;
  return (
    <div className="crm-panel" aria-label="CI connection">
      <h3>GitHub Actions (read-only)</h3>
      {ci?.linked ? <>
        <p>Linked to <strong>{ci.repo}</strong>{ci.lastSyncAt ? `, last read ${ci.lastSyncAt}` : ", not read yet"}. Nothing is written to GitHub or deployed from here.</p>
        {manager && <>
          <button className="btn" type="button" disabled={busy} onClick={async () => { const r = await run(() => api.dqSyncCi(project.id), "Builds read."); if (r) setMsg(`${r.created} new, ${r.updated} updated, ${r.skipped} not recorded (cancelled or skipped).`); }}>Read latest builds</button>
          <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.dqUnlinkCi(project.id), "Unlinked.")}>Unlink</button>
        </>}
        {msg && <p role="status">{msg}</p>}
      </> : <p>{ci?.note || "Not linked."}</p>}
      {manager && !ci?.linked && <Form title="Link a repository" fields={[{ k: "repo", label: "Repository (owner/name)", req: true }, { k: "destinationId", label: "Approved destination id (from Automation connections)", req: true }]} submit="Link" busy={busy} onSubmit={(b) => run(() => api.dqSaveCi({ ...b, projectId: project.id, provider: "GITHUB" }), "Linked.")} />}
    </div>
  );
}

function Incidents({ manager }) {
  const [s, reload] = usePage(() => api.dqIncidents());
  const [run, busy] = useRun(reload);
  const ask = (q) => window.prompt(q);
  return (
    <div>
      <Form title="Open an incident" fields={[{ k: "title", label: "What is happening", req: true }, { k: "severity", label: "Severity", type: "select", options: [["SEV3", "SEV3"], ["SEV1", "SEV1 (worst)"], ["SEV2", "SEV2"], ["SEV4", "SEV4"]] }, { k: "summary", label: "Summary", type: "textarea" }, { k: "releaseVersion", label: "Related release" }]} submit="Open" busy={busy} onSubmit={(b) => run(() => api.dqAddIncident(b), "Opened.")} />
      <Table rows={s.data || []} cols={[["number", "Incident"], ["title", "Title"], ["severity", "Severity"], ["status", "Status"], ["rootCause", "Root cause"]]} actions={(i) => <>
        {i.status !== "CLOSED" && <button className="btn btn-secondary" type="button" onClick={() => { const text = ask("Timeline note"); if (text) run(() => api.dqIncidentAct(i.id, "note", { text }), "Added."); }}>Note</button>}
        {i.status === "OPEN" && <button className="btn btn-secondary" type="button" onClick={() => { const text = ask("What reduced the impact?"); if (text) run(() => api.dqIncidentAct(i.id, "mitigate", { text }), "Mitigated."); }}>Mitigated</button>}
        {["OPEN", "MITIGATED"].includes(i.status) && <button className="btn" type="button" onClick={() => run(() => api.dqIncidentAct(i.id, "resolve"), "Resolved.")}>Resolve</button>}
        {i.status !== "CLOSED" && <button className="btn btn-secondary" type="button" onClick={() => { const rootCause = ask("Root cause"), whys = rootCause && ask("The chain of 'why' (optional)"); if (rootCause) run(() => api.dqIncidentAct(i.id, "rca", { rootCause, whys: whys || undefined }), "Saved."); }}>Root cause</button>}
        {i.status === "RESOLVED" && <button className="btn btn-secondary" type="button" onClick={() => { const whatHappened = ask("What happened"), act = whatHappened && ask("First follow-up action, then a comma and its owner's email"); if (act) { const [action, owner] = act.split(",").map((x) => x.trim()); run(() => api.dqIncidentAct(i.id, "postmortem", { whatHappened, actions: [{ action, owner }] }), "Postmortem saved."); } }}>Postmortem</button>}
        {manager && i.status === "RESOLVED" && <button className="btn" type="button" onClick={() => run(() => api.dqIncidentAct(i.id, "close"), "Closed.")}>Close</button>}</>} />
    </div>
  );
}

function Envs({ envs, manager, reload }) {
  const [d, rel] = usePage(() => api.dqData());
  const [run, busy] = useRun(() => { reload(); rel(); });
  return (
    <div>
      {manager && <><Form title="New environment" fields={[{ k: "name", label: "Name", req: true }, { k: "kind", label: "Kind", type: "select", options: [["TEST", "Test"], ["DEV", "Dev"], ["STAGING", "Staging"], ["PRODUCTION_LIKE", "Production-like"]] }, { k: "baseUrl", label: "Address (https)" }, { k: "notes", label: "Notes (no passwords)" }]} submit="Add" busy={busy} onSubmit={(b) => run(() => api.dqAddEnv(b), "Added.")} />
        <Form title="Test data set" fields={[{ k: "name", label: "Name", req: true }, { k: "content", label: "Fake data only. Passwords, tokens and keys are refused.", type: "textarea", req: true }]} submit="Save" busy={busy} onSubmit={(b) => run(() => api.dqAddData(b), "Saved.")} /></>}
      <Table title="Environments" rows={envs} cols={[["name", "Name"], ["kind", "Kind"], ["baseUrl", "Address"], ["notes", "Notes"]]} />
      <Table title="Test data" rows={d.data || []} cols={[["name", "Name"], ["content", "Content"]]} />
    </div>
  );
}

function Metrics({ project }) {
  const [s] = usePage(() => api.dqMetrics(project.id), [project.id]);
  if (!s.data) return <p>Loading…</p>;
  return <div><Kv data={s.data} labels={{ bugs: "Bugs", reopenedBugs: "Bugs reopened", recentRunPassPercent: "Pass rate, last 10 completed runs %", averageVelocityLast5Sprints: "Average points per sprint (last 5)" }} /><Bars title="Bugs by severity" data={s.data.bugsBySeverity} /><Bars title="Open bugs by severity" data={s.data.openBugsBySeverity} /></div>;
}
