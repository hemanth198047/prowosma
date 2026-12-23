import { useCallback, useEffect, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { lnAssign, lnCalendar, lnCatalog, lnCertificate, lnCompliance, lnCourse, lnDashboard, lnEnroll, lnFinish, lnLessonDone, lnMine, lnQuiz, lnRestart, lnSaveCourse, lnStatus } from "../../api/hr";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

const TABS = [["mine", "My learning"], ["catalog", "Course catalog"], ["author", "Create a course"], ["admin", "Compliance and calendar"]];

export default function LearningView() {
  const [tab, setTab] = useState("mine"); const [open, setOpen] = useState(null);
  return (
    <div className="crm-page" style={{ display: "grid", gap: 16 }}>
      <p className="crm-muted">Lessons are text or a link to an external video. Quizzes are graded here. Certificates record completion in this workspace and are not accredited qualifications.</p>
      <div role="tablist">{TABS.map(([k, l]) => <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? "btn" : "btn-secondary"} onClick={() => { setTab(k); setOpen(null); }} style={{ marginRight: 6 }}>{l}</button>)}</div>
      {open ? <Course id={open} onBack={() => setOpen(null)} /> : <>{tab === "mine" && <Mine onOpen={setOpen} />}{tab === "catalog" && <Catalog onOpen={setOpen} />}{tab === "author" && <Author onDone={(id) => { setTab("catalog"); setOpen(id); }} />}{tab === "admin" && <Admin />}</>}
    </div>
  );
}

function Mine({ onOpen }) {
  const { show } = useToast(); const [rows, setRows] = useState(null);
  useEffect(() => { lnMine().then(setRows).catch((e) => { setRows([]); show(apiErrorMessage(e, "Couldn't load."), "error"); }); }, [show]);
  if (!rows) return <p role="status">Loading…</p>;
  return (
    <section className="crm-panel"><h2>My learning</h2>
      {rows.length === 0 ? <p className="crm-muted">You aren't enrolled in anything. Browse the catalog.</p> : (
        <table className="acc-table" style={{ width: "100%" }}><thead><tr><th>Course</th><th>Status</th><th>Due</th><th>Score</th><th>Valid until</th><th /></tr></thead>
          <tbody>{rows.map((r) => <tr key={r.courseId}><td>{r.courseTitle}{r.mandatory ? " (required)" : ""}</td><td>{r.status.replace("_", " ")}{r.overdue ? " · overdue" : ""}</td><td>{r.dueDate || "—"}</td><td>{r.bestScore ?? "—"}</td><td>{r.expiresOn || "—"}{r.expiringSoon ? " (soon)" : ""}</td><td><button type="button" className="btn-secondary" onClick={() => onOpen(r.courseId)}>Open</button></td></tr>)}</tbody></table>)}
    </section>
  );
}

function Catalog({ onOpen }) {
  const { show } = useToast(); const [rows, setRows] = useState(null);
  useEffect(() => { lnCatalog().then(setRows).catch((e) => { setRows([]); show(apiErrorMessage(e, "Couldn't load."), "error"); }); }, [show]);
  if (!rows) return <p role="status">Loading…</p>;
  return (
    <section className="crm-panel"><h2>Course catalog</h2>
      {rows.length === 0 ? <p className="crm-muted">No courses yet.</p> : <ul>{rows.map((c) => <li key={c.id}><strong>{c.title}</strong> · {c.category || "general"} · {c.lessonCount} lessons{c.questionCount ? `, ${c.questionCount}-question quiz` : ""}{c.estimatedMinutes ? ` · about ${c.estimatedMinutes} min` : ""} · {c.status.toLowerCase()}{c.mandatory ? " · required" : ""} <button type="button" className="btn-secondary" onClick={() => onOpen(c.id)}>Open</button></li>)}</ul>}
    </section>
  );
}

function Course({ id, onBack }) {
  const { admin, myEmployeeId } = useOutletContext(); const { show } = useToast();
  const [c, setC] = useState(null); const [answers, setAnswers] = useState({}); const [result, setResult] = useState(null); const [dash, setDash] = useState(null); const [cert, setCert] = useState(null); const [due, setDue] = useState("");
  const load = useCallback(() => lnCourse(id).then(setC).catch((e) => show(apiErrorMessage(e, "Couldn't open."), "error")), [id, show]);
  useEffect(() => { load(); }, [load]);
  if (!c) return <p role="status">Loading…</p>;
  const act = async (fn, ok) => { try { const r = await fn(); if (ok) show(ok, "success"); load(); return r; } catch (e) { show(apiErrorMessage(e, "That didn't work."), "error"); return null; } };
  const en = c.enrollment; const done = en?.doneLessons || [];
  return (
    <section className="crm-panel" style={{ display: "grid", gap: 10 }}>
      <p><button type="button" className="btn-secondary" onClick={onBack}>← Back</button></p>
      <h2>{c.title}</h2><p>{c.description}</p>
      <p className="crm-muted">{c.status.toLowerCase()} · pass mark {c.passMark}%{c.validityMonths ? ` · valid ${c.validityMonths} months` : ""}{c.mandatory ? " · required" : ""}</p>
      {c.canManage && <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
        {c.status !== "PUBLISHED" && <button type="button" className="btn" onClick={() => act(() => lnStatus(id, "PUBLISHED"), "Published")}>Publish</button>}
        {c.status === "PUBLISHED" && <button type="button" className="btn-secondary" onClick={() => act(() => lnStatus(id, "ARCHIVED"), "Archived")}>Archive</button>}
        <button type="button" className="btn-secondary" onClick={async () => setDash(await act(() => lnDashboard(id)))}>Instructor dashboard</button>
        {admin && c.status === "PUBLISHED" && <><input aria-label="Due date" type="date" value={due} onChange={(e) => setDue(e.target.value)} /><button type="button" className="btn-secondary" onClick={() => { if (window.confirm("Assign this course to every active employee?")) act(async () => { const r = await lnAssign(id, { everyone: true, dueDate: due || undefined }); show(`Assigned to ${r.assigned} people (${r.alreadyAssigned} already had it)`, "success"); }); }}>Assign to everyone</button></>}
      </div>}
      {dash && <div role="status"><p>{dash.enrolled} enrolled · {Object.entries(dash.byStatus).map(([k, v]) => `${k} ${v}`).join(" · ")} · average best score {dash.avgBestScore === "" ? "—" : dash.avgBestScore}</p>
        <ul>{dash.learners.map((l, i) => <li key={i}>{l.employee}: {l.status.toLowerCase()}, best {l.bestScore === "" ? "—" : l.bestScore}, {l.attempts} attempts</li>)}</ul></div>}
      {!en && c.status === "PUBLISHED" && myEmployeeId && <button type="button" className="btn" onClick={() => act(() => lnEnroll(id), "Enrolled")}>Enrol</button>}
      {en && <p>Your status: <strong>{en.status.replace("_", " ")}</strong>{en.bestScore != null ? ` · best score ${en.bestScore}` : ""}{en.expiresOn ? ` · valid until ${en.expiresOn}` : ""}</p>}
      {en?.status === "EXPIRED" && <button type="button" className="btn" onClick={() => act(() => lnRestart(id), "Restarted")}>Start again</button>}
      {c.lessons.map((l, i) => (
        <div key={l.id} className="crm-panel"><h3>{i + 1}. {l.title}</h3>
          {l.kind === "VIDEO_LINK" ? <p><a href={l.url} target="_blank" rel="noopener noreferrer">Open the video ↗</a></p> : <pre style={{ whiteSpace: "pre-wrap", fontFamily: "inherit" }}>{l.content}</pre>}
          {en && en.status !== "PASSED" && en.status !== "EXPIRED" && (done.includes(l.id) ? <p>✓ Done</p> : <button type="button" className="btn-secondary" onClick={() => act(() => lnLessonDone(id, l.id))}>Mark as done</button>)}</div>))}
      {en && ["ENROLLED", "IN_PROGRESS"].includes(en.status) && c.questions.length > 0 && c.lessons.every((l) => done.includes(l.id)) ? (
        <form onSubmit={async (e) => { e.preventDefault(); const r = await act(() => lnQuiz(id, answers)); if (r) setResult(r); }} style={{ display: "grid", gap: 10 }}>
          <h3>Quiz</h3>
          {c.questions.map((q, i) => <fieldset key={q.id}><legend>{i + 1}. {q.prompt}</legend>{q.options.map((o, j) => <label key={j} style={{ display: "block" }}><input type="radio" name={q.id} checked={answers[q.id] === j} onChange={() => setAnswers({ ...answers, [q.id]: j })} /> {o}</label>)}</fieldset>)}
          <button className="btn" disabled={c.questions.some((q) => answers[q.id] === undefined)}>Submit answers</button></form>) : null}
      {en && c.questions.length === 0 && c.lessons.length > 0 && c.lessons.every((l) => done.includes(l.id)) && en.status === "IN_PROGRESS" && <button type="button" className="btn" onClick={() => act(() => lnFinish(id), "Completed")}>Finish the course</button>}
      {result && <div role="status"><strong>{result.passed ? `Passed with ${result.score}%` : `Scored ${result.score}%. You need ${result.passMark}%. ${result.attemptsLeft} attempts left.`}</strong>
        <ul>{result.review.map((r, i) => <li key={r.questionId}>Question {i + 1}: {r.correct ? "right" : "wrong"}{r.explanation ? ` · ${r.explanation}` : ""}</li>)}</ul></div>}
      {en?.status === "PASSED" && <div><button type="button" className="btn-secondary" onClick={async () => setCert(await act(() => lnCertificate(id, myEmployeeId)))}>View my certificate</button></div>}
      {cert && <div role="status" style={{ border: "2px solid #888", padding: 20, textAlign: "center" }}><h3>Certificate of completion</h3><p>{cert.employee} completed <strong>{cert.course}</strong> on {cert.passedOn}{cert.score !== "" ? ` with ${cert.score}%` : ""}.</p><p>{cert.validUntil ? `Valid until ${cert.validUntil}.` : "Does not expire."} No. {cert.certificateNo}</p><p className="crm-muted">{cert.note}</p><button type="button" className="btn-secondary" onClick={() => window.print()}>Print</button></div>}
    </section>
  );
}

function Author({ onDone }) {
  const { show } = useToast();
  const [f, setF] = useState({ title: "", category: "", description: "", passMark: 70, validityMonths: 0, estimatedMinutes: 15, lessonsText: "", questionsText: "" });
  const parse = () => {
    const lessons = f.lessonsText.split(/\n---\n/).map((b) => b.trim()).filter(Boolean).map((b) => { const [t, ...rest] = b.split("\n"); const body = rest.join("\n").trim(); return body.startsWith("https://") && !body.includes("\n") ? { title: t.trim(), kind: "VIDEO_LINK", url: body } : { title: t.trim(), kind: "TEXT", content: body }; });
    const questions = f.questionsText.split(/\n---\n/).map((b) => b.trim()).filter(Boolean).map((b) => { const ls = b.split("\n").map((l) => l.trim()).filter(Boolean); const opts = ls.slice(1).map((l) => l.replace(/^\*\s*/, "")); return { prompt: ls[0], options: opts, correctIndex: ls.slice(1).findIndex((l) => l.startsWith("*")) }; });
    return { title: f.title, category: f.category, description: f.description, passMark: f.passMark, validityMonths: f.validityMonths, estimatedMinutes: f.estimatedMinutes, lessons, questions };
  };
  return (
    <section className="crm-panel"><h2>Create a course</h2>
      <form onSubmit={async (e) => { e.preventDefault(); try { const c = await lnSaveCourse(null, parse()); show("Saved as a draft. Open it to publish.", "success"); onDone(c.id); } catch (x) { show(apiErrorMessage(x, "Couldn't save."), "error"); } }} style={{ display: "grid", gap: 8, maxWidth: 640 }}>
        <input aria-label="Title" placeholder="Title" value={f.title} onChange={(e) => setF({ ...f, title: e.target.value })} />
        <input aria-label="Category" placeholder="Category" value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })} />
        <textarea aria-label="Description" rows={2} placeholder="What it covers" value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} />
        <label>Lessons. Separate lessons with a line containing only <code>---</code>. First line is the title; then the text, or one https:// link for a video.<textarea rows={8} value={f.lessonsText} onChange={(e) => setF({ ...f, lessonsText: e.target.value })} /></label>
        <label>Quiz questions, separated the same way. First line is the question, then one option per line, with <code>*</code> in front of the right one.<textarea rows={8} value={f.questionsText} onChange={(e) => setF({ ...f, questionsText: e.target.value })} /></label>
        <label>Pass mark %<input type="number" min="1" max="100" value={f.passMark} onChange={(e) => setF({ ...f, passMark: e.target.value })} /></label>
        <label>Pass stays valid for (months, 0 = never expires)<input type="number" min="0" value={f.validityMonths} onChange={(e) => setF({ ...f, validityMonths: e.target.value })} /></label>
        <label>About how many minutes<input type="number" min="0" value={f.estimatedMinutes} onChange={(e) => setF({ ...f, estimatedMinutes: e.target.value })} /></label>
        <button className="btn" disabled={!f.title.trim() || !f.lessonsText.trim()}>Save draft</button>
      </form></section>
  );
}

function Admin() {
  const { admin } = useOutletContext(); const { show } = useToast(); const [comp, setComp] = useState(null); const [cal, setCal] = useState(null);
  useEffect(() => { if (admin) lnCompliance().then(setComp).catch((e) => show(apiErrorMessage(e, "Couldn't load."), "error")); lnCalendar(!!admin).then(setCal).catch(() => setCal([])); }, [admin, show]);
  return (
    <section className="crm-panel"><h2>Required training</h2>
      {!admin ? <p className="crm-muted">HR can see company-wide completion. Your own due dates are below.</p> : !comp ? <p role="status">Loading…</p> : comp.length === 0 ? <p className="crm-muted">No required courses are published.</p> : (
        <table className="acc-table" style={{ width: "100%" }}><thead><tr><th>Course</th><th>Assigned</th><th>Passed</th><th>Lapsed</th><th>Overdue</th></tr></thead>
          <tbody>{comp.map((x) => <tr key={x.courseId}><td>{x.title}{x.compliance ? " (compliance)" : ""}</td><td>{x.assigned}</td><td>{x.passed}</td><td>{x.expired}</td><td>{x.overdue.length ? x.overdue.join(", ") : "—"}</td></tr>)}</tbody></table>)}
      <h2>Training calendar</h2>
      {!cal ? <p role="status">Loading…</p> : cal.length === 0 ? <p className="crm-muted">Nothing due or expiring.</p> : <ul>{cal.map((x, i) => <li key={i}>{x.date} · {x.kind === "DUE" ? "due" : "pass expires"} · {x.course}{x.who ? ` · ${x.who}` : ""}</li>)}</ul>}
    </section>
  );
}
