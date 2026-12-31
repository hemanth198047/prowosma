import { useCallback, useEffect, useState } from "react";
import { getMailbox, saveMailbox, testMailbox, pollMailbox } from "../../api/crmMailbox";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

const LABEL = { NONE: "Off", WEBHOOK: "An outside relay posts mail to the intake address", IMAP: "Read the mailbox directly (IMAP)" };

/** Which mailbox is read, and how. The password is typed here by the admin, stored encrypted and never shown again. */
export default function MailboxPanel() {
  const { show } = useToast();
  const [v, setV] = useState(null);
  const [f, setF] = useState({ provider: "NONE", host: "", port: 993, security: "SSL", username: "", folder: "INBOX", intervalMinutes: 5, password: "" });
  const [result, setResult] = useState("");
  const fail = (e, fallback) => show(apiErrorMessage(e, fallback), "error");

  const load = useCallback(async () => {
    try {
      const r = await getMailbox();
      if (!r || typeof r !== "object" || Array.isArray(r)) return;
      setV(r);
      setF((p) => ({ ...p, provider: r.provider || "NONE", host: r.host || "", port: r.port || 993, security: r.security || "SSL", username: r.username || "", folder: r.folder || "INBOX", intervalMinutes: r.intervalMinutes || 5, password: "" }));
    } catch (e) { fail(e, "Could not load the mailbox connection."); }
  }, []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);

  const set = (k) => (e) => setF((p) => ({ ...p, [k]: e.target.value }));
  const save = async (extra = {}, ok = "Mailbox connection saved.") => {
    const body = { provider: f.provider, host: f.host, port: Number(f.port), security: f.security, username: f.username, folder: f.folder, intervalMinutes: Number(f.intervalMinutes), ...extra };
    if (f.password) body.password = f.password;
    try { const r = await saveMailbox(body); setV(r); setF((p) => ({ ...p, password: "" })); show(ok, "success"); } catch (e) { fail(e, "Could not save the mailbox connection."); }
  };
  const test = async () => { try { const r = await testMailbox(); setResult(r && r.ok ? `Connected. ${r.waiting} unread message(s) waiting.` : `Not connected: ${(r && r.error) || "unknown problem"}`); } catch (e) { fail(e, "Could not test the connection."); } };
  const poll = async () => { try { const r = await pollMailbox(); setResult(r && r.ok ? `Read ${r.read}: ${r.tickets} new ticket(s), ${r.replies} repl(ies).` : `Check failed: ${(r && r.error) || "unknown problem"}`); load(); } catch (e) { fail(e, "Could not read the mailbox."); } };

  const view = v || {};
  return <section aria-label="Mailbox connection">
    <h3>Mailbox connection</h3>
    <p>{view.note || "Choose how support mail reaches Prowosma."}</p>
    <label>How mail is read
      <select value={f.provider} onChange={set("provider")}>{["NONE", "WEBHOOK", "IMAP"].map((p) => <option key={p} value={p}>{LABEL[p]}</option>)}</select>
    </label>
    {f.provider === "IMAP" && <>
      <label>Mail server<input value={f.host} onChange={set("host")} placeholder="imap.your-provider.com" /></label>
      <label>Port<input type="number" value={f.port} onChange={set("port")} /></label>
      <label>Security<select value={f.security} onChange={set("security")}><option value="SSL">SSL (usually port 993)</option><option value="STARTTLS">STARTTLS (usually port 143)</option></select></label>
      <label>User name<input value={f.username} onChange={set("username")} autoComplete="off" /></label>
      <label>Password or app password<input type="password" value={f.password} onChange={set("password")} autoComplete="new-password" placeholder={view.passwordSet ? "Saved. Type only to replace it." : ""} /></label>
      <label>Folder<input value={f.folder} onChange={set("folder")} /></label>
      <label>Check every (minutes)<input type="number" min="2" max="60" value={f.intervalMinutes} onChange={set("intervalMinutes")} /></label>
      {view.encryptionActive === false && <p role="alert">This server has no encryption key, so a password can't be stored yet.</p>}
    </>}
    <button type="button" className="btn-secondary" onClick={() => save()}>Save connection</button>
    {f.provider === "IMAP" && <>
      <button type="button" className="btn-secondary" onClick={test}>Test connection</button>
      <label><input type="checkbox" checked={!!view.enabled} onChange={(e) => save({ enabled: e.target.checked }, e.target.checked ? "Reading the mailbox is on." : "Reading the mailbox is off.")} /> Read the mailbox automatically</label>
      {view.enabled && <button type="button" className="btn-secondary" onClick={poll}>Read now</button>}
    </>}
    {result && <p role="status">{result}</p>}
    {view.lastResult && <p>Last check: {view.lastResult}{view.lastError ? ` (${view.lastError})` : ""}</p>}
  </section>;
}
