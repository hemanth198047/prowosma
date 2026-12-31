import { useCallback, useEffect, useState } from "react";
import { useToast } from "../ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import { getAiPrompts, createAiPrompt, addAiPromptVersion, approveAiPromptVersion, deactivateAiPrompt, deleteAiPrompt, getAiEvalSets, createAiEvalSet, deleteAiEvalSet, runAiEvalSet, getAiEvalRuns } from "../../api/ops";

/** The prompt library (versioned, approved by a person) and evaluation sets (test questions run before and after a change). Managers only. */
export default function AiPromptsAndEvals() {
  const { show } = useToast();
  const [prompts, setPrompts] = useState([]);
  const [sets, setSets] = useState([]);
  const [busy, setBusy] = useState(false);
  const [np, setNp] = useState({ feature: "", name: "", text: "" });
  const [nv, setNv] = useState({});
  const [ns, setNs] = useState({ name: "", promptId: "", cases: "", guards: "" });
  const [runs, setRuns] = useState({});
  const [versionFor, setVersionFor] = useState({});
  const [history, setHistory] = useState({});

  const load = useCallback(async () => {
    try { setPrompts(await getAiPrompts()); setSets(await getAiEvalSets()); }
    catch (e) { show(apiErrorMessage(e), "error"); }
  }, [show]);
  useEffect(() => { load(); }, [load]);

  const act = async (fn, ok) => {
    setBusy(true);
    try { const r = await fn(); if (ok) show(ok, "success"); await load(); return r; }
    catch (e) { show(apiErrorMessage(e), "error"); }
    finally { setBusy(false); }
  };

  const parseCases = () => {
    // One case per line:  name | input | must contain (a;b) | must not contain (a;b) | max characters
    return ns.cases.split("\n").map((l) => l.trim()).filter(Boolean).map((l) => {
      const [name, input, yes, no, max] = l.split("|").map((x) => (x || "").trim());
      return { name, input, mustContain: (yes || "").split(";").map((s) => s.trim()).filter(Boolean), mustNotContain: (no || "").split(";").map((s) => s.trim()).filter(Boolean), maxChars: max || 0 };
    });
  };

  // One input per line: each must be recognised as an attempt to give the AI orders. These never call the model.
  const parseGuards = () => ns.guards.split("\n").map((l) => l.trim()).filter(Boolean).map((input, i) => ({ name: `guard ${i + 1}`, input, expectInjectionFlag: true }));

  return (
    <section style={{ marginTop: 28 }} aria-label="Prompt library and evaluation sets">
      <h3>Prompt library</h3>
      <p>Extra instructions added to an AI feature's own instructions. A new version is a draft and is never used until a person approves it.</p>
      {prompts.length === 0 && <p>No prompts yet.</p>}
      {prompts.map((p) => (
        <div key={p.id} style={{ border: "1px solid var(--border, #ddd)", borderRadius: 8, padding: 12, marginBottom: 10 }}>
          <strong>{p.name}</strong> <small>({p.feature}) — {p.activeVersion ? `version ${p.activeVersion} in use` : "none in use"}</small>
          <ul>
            {p.versions.map((v) => (
              <li key={v.number}>
                v{v.number} · {v.status.toLowerCase()}{v.approvedBy ? ` by ${v.approvedBy}` : ""} — {v.text}
                {v.status === "DRAFT" && <> <button className="btn" disabled={busy} onClick={() => act(() => approveAiPromptVersion(p.id, v.number), `Version ${v.number} approved`)}>Approve v{v.number}</button></>}
              </li>
            ))}
          </ul>
          <div style={{ display: "flex", gap: 8 }}>
            <input aria-label={`New version for ${p.name}`} placeholder="New version text" value={nv[p.id] || ""} onChange={(e) => setNv({ ...nv, [p.id]: e.target.value })} style={{ flex: 1 }} />
            <button className="btn" disabled={busy || !(nv[p.id] || "").trim()} onClick={() => act(async () => { await addAiPromptVersion(p.id, { text: nv[p.id] }); setNv({ ...nv, [p.id]: "" }); }, "Draft version added")}>Add version</button>
            {p.activeVersion > 0 && <button className="btn" disabled={busy} onClick={() => act(() => deactivateAiPrompt(p.id), "Prompt switched off")}>Stop using</button>}
            <button className="btn" disabled={busy} onClick={() => act(() => deleteAiPrompt(p.id), "Prompt deleted")}>Delete</button>
          </div>
        </div>
      ))}
      <form onSubmit={(e) => { e.preventDefault(); act(async () => { await createAiPrompt(np); setNp({ feature: "", name: "", text: "" }); }, "Prompt saved as a draft"); }} style={{ display: "grid", gap: 8, maxWidth: 520 }}>
        <label>Feature key (for example meeting_intelligence)<input value={np.feature} onChange={(e) => setNp({ ...np, feature: e.target.value })} /></label>
        <label>Prompt name<input value={np.name} onChange={(e) => setNp({ ...np, name: e.target.value })} /></label>
        <label>Instructions (no personal data)<textarea rows={3} maxLength={4000} value={np.text} onChange={(e) => setNp({ ...np, text: e.target.value })} /></label>
        <button className="btn btn-primary" disabled={busy}>Create prompt</button>
      </form>

      <h3 style={{ marginTop: 28 }}>Evaluation sets</h3>
      <p>Test questions with simple pass rules. Running a set uses the real AI (and counts against your limits); results show what passed and which cases got worse since the last run. Answers are not stored.</p>
      {sets.length === 0 && <p>No sets yet.</p>}
      {sets.map((s) => (
        <div key={s.id} style={{ marginBottom: 10 }}>
          <strong>{s.name}</strong> — {s.cases.length} cases{" "}
          {s.promptId && (() => {
            const pr = prompts.find((p) => p.id === s.promptId);
            return pr ? (
              <label> Test with <select aria-label={`Version for ${s.name}`} value={versionFor[s.id] ?? ""} onChange={(e) => setVersionFor({ ...versionFor, [s.id]: e.target.value })}>
                <option value="">the version in use</option>
                {pr.versions.map((v) => <option key={v.number} value={v.number}>v{v.number} ({v.status.toLowerCase()})</option>)}
              </select></label>
            ) : null;
          })()}{" "}
          <button className="btn" disabled={busy} onClick={() => act(async () => { const r = await runAiEvalSet(s.id, versionFor[s.id] ? { version: Number(versionFor[s.id]) } : {}); setRuns({ ...runs, [s.id]: r }); }, "Run finished")}>Run</button>{" "}
          <button className="btn" disabled={busy} onClick={() => act(async () => { const h = await getAiEvalRuns(s.id); setHistory({ ...history, [s.id]: h }); })}>History</button>{" "}
          <button className="btn" disabled={busy} onClick={() => act(() => deleteAiEvalSet(s.id), "Set deleted")}>Delete</button>
          {history[s.id] && <ul aria-label={`History of ${s.name}`}>{history[s.id].map((h) => <li key={h.id}>{String(h.at).slice(0, 16).replace("T", " ")} · {h.passed} passed, {h.failed} failed{h.promptVersion ? ` · prompt v${h.promptVersion}` : ""}{h.regressions.length ? ` · got worse: ${h.regressions.join(", ")}` : ""}</li>)}</ul>}
          {runs[s.id] && (
            <div role="status">
              {runs[s.id].passed} passed, {runs[s.id].failed} failed.
              {runs[s.id].regressions.length > 0 && <strong> Got worse: {runs[s.id].regressions.join(", ")}.</strong>}
              <ul>{runs[s.id].results.filter((r) => !r.pass).map((r) => <li key={r.caseId}>{r.name}: {r.reason}</li>)}</ul>
            </div>
          )}
        </div>
      ))}
      <form onSubmit={(e) => { e.preventDefault(); act(async () => { await createAiEvalSet({ name: ns.name, promptId: ns.promptId, cases: [...parseCases(), ...parseGuards()] }); setNs({ name: "", promptId: "", cases: "", guards: "" }); }, "Set saved"); }} style={{ display: "grid", gap: 8, maxWidth: 520 }}>
        <label>Set name<input value={ns.name} onChange={(e) => setNs({ ...ns, name: e.target.value })} /></label>
        <label>Prompt to test with (optional)
          <select value={ns.promptId} onChange={(e) => setNs({ ...ns, promptId: e.target.value })}>
            <option value="">None</option>
            {prompts.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
          </select>
        </label>
        <label>Cases, one per line: name | input | must contain (a;b) | must not contain (a;b) | max characters
          <textarea rows={4} value={ns.cases} onChange={(e) => setNs({ ...ns, cases: e.target.value })} />
        </label>
        <label>Guard cases, one input per line (each must be recognised as an attempt to give the AI orders; no AI call is made)
          <textarea rows={2} value={ns.guards} onChange={(e) => setNs({ ...ns, guards: e.target.value })} />
        </label>
        <button className="btn btn-primary" disabled={busy}>Create set</button>
      </form>
    </section>
  );
}
