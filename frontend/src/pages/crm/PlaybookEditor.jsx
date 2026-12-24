import { useState } from "react";
import { deleteCustomPlaybook, saveCustomPlaybook } from "../../api/crm";
import { apiErrorMessage } from "../../utils/apiError";

/** CRM admins define their own playbooks: one step per line, "text | days after the plan starts". Plans already started keep the steps they were given. */
export default function PlaybookEditor({ playbooks, onChanged }) {
  const [name, setName] = useState("");
  const [lines, setLines] = useState("");
  const [error, setError] = useState("");
  function parse() {
    return lines.split("\n").map((l) => l.trim()).filter(Boolean).map((l) => { const [text, days] = l.split("|").map((x) => x.trim()); return { text, days: days === undefined || days === "" ? 0 : days }; });
  }
  async function submit(e) {
    e.preventDefault(); setError("");
    try { await saveCustomPlaybook(null, { name, steps: parse() }); setName(""); setLines(""); onChanged(); }
    catch (err) { setError(apiErrorMessage(err, "The playbook wasn't saved.")); }
  }
  async function remove(p) {
    setError("");
    try { await deleteCustomPlaybook(p.id); onChanged(); } catch (err) { setError(apiErrorMessage(err, "The playbook wasn't removed.")); }
  }
  return (
    <details>
      <summary>Our playbooks (CRM admins)</summary>
      <ul>{playbooks.map((p) => <li key={p.id}>{p.name}: {p.steps.length} step(s) <button type="button" className="btn" aria-label={`Remove playbook ${p.name}`} onClick={() => remove(p)}>Remove</button></li>)}</ul>
      <form aria-label="New playbook" onSubmit={submit}>
        <label>Playbook name<input required maxLength={60} value={name} onChange={(e) => setName(e.target.value)} /></label>
        <label>Steps, one per line as: text | days<textarea required rows={5} value={lines} onChange={(e) => setLines(e.target.value)} /></label>
        {error && <p role="alert" className="crm-error">{error}</p>}
        <button className="btn" type="submit">Save playbook</button>
      </form>
    </details>
  );
}
