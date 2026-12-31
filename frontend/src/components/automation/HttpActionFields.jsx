import { useEffect, useState } from "react";
import { vaultDestinations } from "../../api/automationVault";

/** The settings of an HTTP request action: an approved destination, a method, a fixed path and a body. No headers or credentials can be typed here. */
export default function HttpActionFields({ config, onChange }) {
  const [dests, setDests] = useState(null);
  useEffect(() => { vaultDestinations().then(setDests).catch(() => setDests([])); }, []);
  const d = (dests || []).find((x) => x.id === config?.destinationId);
  return <>
    {dests && dests.length === 0 && <p role="note">No destinations are approved yet. A workspace admin adds them under the Connections tab.</p>}
    <div className="form-group"><label>Destination
      <select value={config?.destinationId || ""} onChange={(e) => onChange("destinationId", e.target.value)}><option value="">Choose…</option>{(dests || []).filter((x) => x.enabled).map((x) => <option key={x.id} value={x.id}>{x.name} ({x.host})</option>)}</select></label></div>
    <div className="form-group"><label>Method
      <select value={config?.method || "POST"} onChange={(e) => onChange("method", e.target.value)}>{(d ? d.methods : ["POST"]).map((m) => <option key={m}>{m}</option>)}</select></label></div>
    <div className="form-group"><label>Path{d ? ` (under ${d.pathPrefix})` : ""}
      <input value={config?.path || ""} placeholder="/hooks/task-done" onChange={(e) => onChange("path", e.target.value)} /></label></div>
    <div className="form-group"><label>Body <span className="auto-hint">Use {"{{title}}"} to insert a value. Put no passwords here: credentials come from the vault.</span>
      <textarea rows={3} value={config?.body || ""} onChange={(e) => onChange("body", e.target.value)} /></label></div>
  </>;
}
