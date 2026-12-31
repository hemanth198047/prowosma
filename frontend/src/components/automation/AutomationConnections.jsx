import { useCallback, useEffect, useState } from "react";
import { vaultStatus, vaultSecrets, vaultCreateSecret, vaultUpdateSecret, vaultDeleteSecret, vaultDestinations, vaultCreateDestination,
  vaultUpdateDestination, vaultVerifyDestination, vaultDeleteDestination } from "../../api/automationVault";
import { useToast } from "../ToastContext";
import { apiErrorMessage } from "../../utils/apiError";

/** Automation connections: the stored credentials and the exact HTTPS destinations rules may call. Only workspace admins can open it. */
export default function AutomationConnections() {
  const { show } = useToast();
  const [status, setStatus] = useState(null);
  const [secrets, setSecrets] = useState([]);
  const [dests, setDests] = useState([]);
  const [denied, setDenied] = useState("");
  const [ns, setNs] = useState({ name: "", value: "", rotateEveryDays: "" });
  const [nd, setNd] = useState({ name: "", url: "", methods: "POST" });
  const [rot, setRot] = useState({});
  const fail = (e, fb) => show(apiErrorMessage(e, fb), "error");

  const load = useCallback(async () => {
    try { setStatus(await vaultStatus()); setSecrets(await vaultSecrets()); setDests(await vaultDestinations()); }
    catch (e) { setDenied(apiErrorMessage(e, "Only workspace admins can manage connections.")); }
  }, []);
  useEffect(() => { load(); }, [load]);

  if (denied) return <div role="alert" className="empty-state"><p>{denied}</p></div>;
  if (!status) return <p role="status">Loading…</p>;

  return <div>
    <p>Rules can only call web addresses listed here. Anything else is refused. Calls use https only, never follow redirects, and are blocked if the host points at a private or internal address.</p>
    {!status.encryptionActive && <p role="alert">{status.note}</p>}

    <h3>Approved destinations</h3>
    {dests.length === 0 ? <p>No destinations yet, so no rule can call out.</p> : <table><thead><tr><th>Name</th><th>Host and path</th><th>Methods</th><th>Secret</th><th /></tr></thead><tbody>
      {dests.map((d) => <tr key={d.id}><td>{d.name}{!d.enabled && " (off)"}</td><td>{d.host}{d.port !== 443 ? `:${d.port}` : ""}{d.pathPrefix}</td><td>{d.methods.join(", ")}</td>
        <td><select aria-label={`Secret for ${d.name}`} value={d.secretId || ""} onChange={async (e) => {
          try { await vaultUpdateDestination(d.id, e.target.value ? { secretId: e.target.value, authType: "BEARER" } : { secretId: "" }); await load(); } catch (x) { fail(x, "Couldn't link the secret. Add this destination to the secret's allowed destinations first."); }
        }}><option value="">None</option>{secrets.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</select></td>
        <td><button type="button" className="btn-secondary" onClick={async () => { try { await vaultUpdateDestination(d.id, { enabled: !d.enabled }); await load(); } catch (x) { fail(x, "Couldn't change it."); } }}>{d.enabled ? "Switch off" : "Switch on"}</button>
          <button type="button" className="btn-secondary" onClick={async () => { try { await vaultVerifyDestination(d.id); show("Checked: the host points only at public addresses.", "success"); await load(); } catch (x) { fail(x, "Couldn't verify."); } }}>Check again</button>
          <button type="button" className="btn-secondary" onClick={async () => { try { await vaultDeleteDestination(d.id); await load(); } catch (x) { fail(x, "Couldn't remove it."); } }}>Remove</button></td></tr>)}
    </tbody></table>}
    <label>Name<input value={nd.name} onChange={(e) => setNd({ ...nd, name: e.target.value })} /></label>
    <label>Address (https only, the exact host and path your rules need)<input value={nd.url} onChange={(e) => setNd({ ...nd, url: e.target.value })} placeholder="https://api.example.com/hooks" /></label>
    <label>Methods (comma separated)<input value={nd.methods} onChange={(e) => setNd({ ...nd, methods: e.target.value })} /></label>
    <button type="button" className="btn-primary" disabled={!nd.name.trim() || !nd.url.trim()} onClick={async () => {
      try { await vaultCreateDestination({ name: nd.name, url: nd.url, methods: nd.methods.split(",").map((x) => x.trim()).filter(Boolean) }); setNd({ name: "", url: "", methods: "POST" }); show("Destination approved.", "success"); await load(); } catch (e) { fail(e, "Couldn't approve that destination."); }
    }}>Approve destination</button>

    <h3>Secrets</h3>
    <p>Values are stored encrypted and are never shown again. Replace one to rotate it.</p>
    {secrets.length > 0 && <table><thead><tr><th>Name</th><th>Value</th><th>Version</th><th>Last used</th><th>Allowed destinations</th><th /></tr></thead><tbody>
      {secrets.map((s) => <tr key={s.id}><td>{s.name}{s.rotationDue && <strong> — rotation due</strong>}</td><td>{s.value}</td><td>{s.version}</td><td>{s.lastUsedAt || "never"}</td>
        <td>{dests.map((d) => <label key={d.id}><input type="checkbox" checked={s.allowedDestinationIds.includes(d.id)} onChange={async (e) => {
          const next = e.target.checked ? [...s.allowedDestinationIds, d.id] : s.allowedDestinationIds.filter((x) => x !== d.id);
          try { await vaultUpdateSecret(s.id, { allowedDestinationIds: next }); await load(); } catch (x) { fail(x, "Couldn't change the scope."); }
        }} /> {d.name} </label>)}</td>
        <td><input aria-label={`New value for ${s.name}`} type="password" autoComplete="off" value={rot[s.id] || ""} onChange={(e) => setRot({ ...rot, [s.id]: e.target.value })} />
          <button type="button" className="btn-secondary" disabled={!rot[s.id]} onClick={async () => { try { await vaultUpdateSecret(s.id, { value: rot[s.id] }); setRot({ ...rot, [s.id]: "" }); show("Secret rotated.", "success"); await load(); } catch (x) { fail(x, "Couldn't rotate it."); } }}>Rotate</button>
          <button type="button" className="btn-secondary" onClick={async () => { try { await vaultDeleteSecret(s.id); await load(); } catch (x) { fail(x, "Couldn't delete it."); } }}>Delete</button></td></tr>)}
    </tbody></table>}
    <label>Name<input value={ns.name} onChange={(e) => setNs({ ...ns, name: e.target.value })} /></label>
    <label>Value<input type="password" autoComplete="off" value={ns.value} onChange={(e) => setNs({ ...ns, value: e.target.value })} /></label>
    <label>Remind me to rotate after (days, optional)<input value={ns.rotateEveryDays} onChange={(e) => setNs({ ...ns, rotateEveryDays: e.target.value })} /></label>
    <button type="button" className="btn-primary" disabled={!status.encryptionActive || !ns.name.trim() || ns.value.length < 8} onClick={async () => {
      try { await vaultCreateSecret({ name: ns.name, value: ns.value, rotateEveryDays: ns.rotateEveryDays || null }); setNs({ name: "", value: "", rotateEveryDays: "" }); show("Secret stored.", "success"); await load(); } catch (e) { fail(e, "Couldn't store it."); }
    }}>Store secret</button>
  </div>;
}
