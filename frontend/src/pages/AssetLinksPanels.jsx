import { useState } from "react";
import { Table, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";

const REL_TYPES = [["DEPENDS_ON", "depends on"], ["INSTALLED_ON", "is installed on"], ["PART_OF", "is part of"], ["CONNECTED_TO", "is connected to"]];
const INVERSE = { DEPENDS_ON: "is needed by", INSTALLED_ON: "hosts", PART_OF: "contains", CONNECTED_TO: "is connected to" };
const REL_TEXT = Object.fromEntries(REL_TYPES);

/** The asset's QR label: the same tag as the barcode, readable by a phone camera. */
export function AssetQr({ id }) {
  const [state] = usePage(() => api.astLabel(id), [id]);
  const svg = state.data?.qrSvg;
  if (!svg) return null;
  return <img alt="QR code with the asset tag" width={120} height={120} src={`data:image/svg+xml;utf8,${encodeURIComponent(svg)}`} />;
}

/** What this asset depends on, what depends on it, and what a failure would reach. Managers add and remove links. */
export function AssetRelations({ id, manager }) {
  const [state, reload] = usePage(async () => ({ rel: await api.astRelations(id), impact: await api.astImpact(id) }), [id]);
  const [run] = useRun(reload);
  const [other, setOther] = useState(""), [type, setType] = useState("DEPENDS_ON");
  if (!state.data) return null;
  const { rel, impact } = state.data;
  const rows = [...rel.outgoing.map((r) => ({ ...r, how: REL_TEXT[r.type] || r.type })), ...rel.incoming.map((r) => ({ ...r, how: INVERSE[r.type] || r.type }))];
  async function add(e) {
    e.preventDefault();
    const tag = other.trim().toUpperCase();
    const found = (await api.astList({ q: tag })).find((a) => a.tag === tag);
    if (!found) { await run(async () => { throw Object.assign(new Error("No asset with that tag."), { response: { data: { message: "No asset with that tag." } } }); }); return; }
    if (await run(() => api.astAddRelation(id, { to: found.id, type }), "Link added.")) setOther("");
  }
  return (
    <section aria-label="Relationships">
      <Table title="Relationships" rows={rows} empty="No links to other assets yet." cols={[["how", "This asset"], ["tag", "Asset"], ["name", "Name"], ["status", "Status"]]}
        actions={(r) => manager && <button className="btn btn-secondary" type="button" aria-label={`Remove link to ${r.tag}`} onClick={() => run(() => api.astRemoveRelation(r.id), "Link removed.")}>Remove</button>} />
      {manager && (
        <form aria-label="Add relationship" onSubmit={add}>
          <label>This asset<select value={type} onChange={(e) => setType(e.target.value)}>{REL_TYPES.map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></label>
          <label>Tag of the other asset<input required value={other} onChange={(e) => setOther(e.target.value)} maxLength={30} /></label>
          <button className="btn" type="submit">Add link</button>
        </form>
      )}
      <Table title="If this asset failed, these would be affected" rows={impact.affected} empty="Nothing depends on this asset." cols={[["steps", "Steps away"], ["tag", "Asset"], ["name", "Name"]]} />
    </section>
  );
}

const ALIASES = { "serial number": "serial", serialnumber: "serial", serial_number: "serial", sn: "serial", "service tag": "serial", "computer name": "hostname", "device name": "hostname", host: "hostname", "host name": "hostname", "ip address": "ip", ipaddress: "ip", ip_address: "ip", "mac address": "mac", macaddress: "mac", mac_address: "mac", manufacturer: "vendor", make: "vendor", "operating system": "os", os_name: "os", "device model": "model" };

/** One CSV line, with quoted fields (a comma or a doubled quote inside quotes is kept). */
function csvLine(line) {
  const out = []; let cur = "", q = false;
  for (let i = 0; i < line.length; i++) {
    const ch = line[i];
    if (q) { if (ch === '"' && line[i + 1] === '"') { cur += '"'; i++; } else if (ch === '"') q = false; else cur += ch; }
    else if (ch === '"') q = true;
    else if (ch === ",") { out.push(cur.trim()); cur = ""; }
    else cur += ch;
  }
  out.push(cur.trim());
  return out;
}

/** The device list from a discovery tool's export: CSV with a header row (common column names such as "Serial Number" or "IP Address" are understood) or JSON. */
export function parseDevices(text) {
  const t = text.trim();
  if (!t) return [];
  if (t.startsWith("[") || t.startsWith("{")) { const j = JSON.parse(t); return Array.isArray(j) ? j : j.devices || []; }
  const lines = t.split(/\r?\n/).filter((l) => l.trim());
  const head = csvLine(lines[0]).map((h) => { const k = h.toLowerCase(); return ALIASES[k] || k; });
  return lines.slice(1).map((l) => { const cells = csvLine(l); return Object.fromEntries(head.map((h, i) => [h, cells[i] || ""])); });
}

export function DiscoveryTab() {
  const [state, reload] = usePage(() => api.astInbox(), []);
  const [run, busy] = useRun(reload);
  const [text, setText] = useState(""), [source, setSource] = useState(""), [result, setResult] = useState(null), [err, setErr] = useState("");
  const [days, setDays] = useState(30), [quiet, setQuiet] = useState(null);
  async function submit(e) {
    e.preventDefault(); setErr(""); setResult(null);
    let devices;
    try { devices = parseDevices(text); } catch { setErr("That isn't valid JSON or CSV."); return; }
    if (!devices.length) { setErr("Paste at least one device."); return; }
    const r = await run(() => api.astImportDiscovered({ source: source || undefined, devices }));
    if (r && r !== true) { setResult(r); setText(""); }
  }
  return (
    <div>
      <form aria-label="Import discovered devices" onSubmit={submit}>
        <h3>Import a discovery export</h3>
        <p className="muted">Prowosma doesn't scan your network. Export the device list from the tool you already use and paste it here as CSV (first line: serial, name, hostname, ip, mac, model, vendor, os) or JSON. Devices already in the register are refreshed; new ones wait below until you register them.</p>
        <label>Where it came from<input value={source} maxLength={60} onChange={(e) => setSource(e.target.value)} /></label>
        <label>Devices<textarea required rows={6} value={text} onChange={(e) => setText(e.target.value)} /></label>
        <button className="btn" type="submit" disabled={busy}>Import</button>
      </form>
      {err && <p role="alert" className="crm-error">{err}</p>}
      {result && <p role="status">{result.received} received: {result.matchedRegister} matched the register, {result.newInInbox} new, {result.refreshedInInbox} seen again, {result.rejected} refused.{result.problems?.length ? ` ${result.problems.join(" ")}` : ""}</p>}
      <Table title="Waiting to be registered" rows={state.data || []} empty="No new devices." cols={[["name", "Name"], ["serial", "Serial"], ["mac", "MAC"], ["ip", "Address"], ["source", "From"], ["lastSeenAt", "Last seen"]]}
        actions={(d) => <><button className="btn" type="button" disabled={busy} onClick={() => run(() => api.astRegisterDiscovered(d.id), "Registered as an asset.")}>Register</button>{" "}<button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.astDismissDiscovered(d.id), "Dismissed.")}>Dismiss</button></>} />
      <form aria-label="Not seen lately" onSubmit={async (e) => { e.preventDefault(); setQuiet(await api.astNotSeen(days)); }}>
        <h3>Not seen lately</h3>
        <label>Days<input type="number" min={1} max={3650} value={days} onChange={(e) => setDays(Number(e.target.value))} /></label>
        <button className="btn btn-secondary" type="submit">Show assets not seen</button>
      </form>
      {quiet && <Table rows={quiet} empty="Every discovered asset has been seen recently." cols={[["tag", "Tag"], ["name", "Name"], ["status", "Status"]]} />}
    </div>
  );
}

/** Look up a purchase order from Procurement and register the goods that arrived as assets. */
export function PurchaseOrdersTab() {
  const [life, setLife] = useState({}), [cost, setCost] = useState({}), [number, setNumber] = useState(""), [po, setPo] = useState(null), [err, setErr] = useState(""), [msg, setMsg] = useState(""), [count, setCount] = useState({});
  async function look(n) {
    setErr(""); setMsg(""); setLife({}); setCost({}); setCount({});
    try { setPo(await api.astPurchaseOrder(n)); } catch (x) { setPo(null); setErr(x?.response?.data?.message || "That order wasn't found."); }
  }
  const needsCost = (l) => !!po && !l.fromStock && !!po.currency && po.baseCurrency && po.currency.toLowerCase() !== po.baseCurrency.toLowerCase();
  async function register(line) {
    setErr(""); setMsg("");
    try { const r = await api.astRegisterFromPo({ number: po.number, line: line.line, count: Number(count[line.line] || 1), ...(life[line.line] ? { usefulLifeMonths: Number(life[line.line]) } : {}), ...(needsCost(line) && cost[line.line] ? { costPerUnit: cost[line.line] } : {}) }); const keep = po.number; await look(keep); setMsg(`${r.created} asset(s) registered: ${r.tags.join(", ")}.`); }
    catch (x) { setErr(x?.response?.data?.message || "Nothing was registered."); }
  }
  return (
    <div>
      <form aria-label="Find purchase order" onSubmit={(e) => { e.preventDefault(); look(number.trim()); }}>
        <label>Purchase order number<input required value={number} onChange={(e) => setNumber(e.target.value)} maxLength={40} /></label>
        <button className="btn" type="submit">Find</button>
      </form>
      {err && <p role="alert" className="crm-error">{err}</p>}
      {msg && <p role="status">{msg}</p>}
      {po && <p className="muted">Registering takes the units out of stock, because Procurement receiving counted them as stock; the asset takes the stock cost.</p>}
      {po && (
        <>
          <p><strong>{po.number}</strong> from {po.supplier || "an unknown supplier"}: {po.status.toLowerCase().replace("_", " ")}, total {po.total} {po.currency}</p>
          <Table title="Lines" rows={po.lines} cols={[["line", "Line"], ["item", "Item"], ["quantity", "Ordered"], ["received", "Received"], ["registered", "Registered as assets"], ["unitPrice", "Unit price"]]}
            actions={(l) => <><input type="number" min={1} max={600} placeholder="Life (months)" aria-label={`Useful life in months for line ${l.line}`} style={{ width: 110 }} value={life[l.line] || ""} onChange={(e) => setLife({ ...life, [l.line]: e.target.value })} />{" "}{needsCost(l) && <><input type="number" min={0} step="0.01" placeholder={`Cost in ${po.baseCurrency}`} aria-label={`Cost per unit in ${po.baseCurrency} for line ${l.line}`} style={{ width: 120 }} value={cost[l.line] || ""} onChange={(e) => setCost({ ...cost, [l.line]: e.target.value })} />{" "}</>}<input type="number" min={1} max={100} aria-label={`How many from line ${l.line}`} style={{ width: 60 }} value={count[l.line] || 1} onChange={(e) => setCount({ ...count, [l.line]: e.target.value })} />{" "}<button className="btn" type="button" onClick={() => register(l)}>Register as assets</button></>} />
          <Table title="Assets bought on this order" rows={po.assets} cols={[["tag", "Tag"], ["name", "Name"], ["status", "Status"], ["purchaseCost", "Cost"]]} />
        </>
      )}
    </div>
  );
}
