import { useState } from "react";
import PageHeader from "../components/PageHeader";
import DataGrid from "../components/DataGrid";
import { Form, Gate, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";

/** Integration hub. Credentials are never entered or stored here: they are server environment variables. Nothing has been verified against a live account. */
export default function IntegrationHubPage() {
  const [tab, setTab] = useState("providers");
  const [state, reload] = usePage(async () => ({ me: await api.hbMe(), providers: await api.hbProviders() }));
  return (
    <Gate state={state} name="Integration hub" flag="hub" onRetry={reload}>{({ me, providers }) => (
      <div className="acc-page">
        <PageHeader title="Integration hub" description="Every provider on the list, with its real status. A provider only goes live when its adapter exists and its server variables are set, and live verification is still pending for all of them. Secrets are never typed here." />
        <Tabs tabs={[["providers", "Providers"], ["logs", "Log"]]} value={tab} onChange={setTab} />
        {tab === "providers" && <Providers providers={providers} manager={me.manager} reload={reload} />}
        {tab === "logs" && <Logs manager={me.manager} />}
      </div>
    )}</Gate>
  );
}

function Providers({ providers, manager, reload }) {
  const [run, busy] = useRun(reload);
  const [open, setOpen] = useState(null);
  const [guide, setGuide] = useState(null);
  const [result, setResult] = useState(null);
  const cur = providers.find((p) => p.key === open);
  const show = async (key) => { setOpen(key); setResult(null); setGuide(await api.hbGuide(key)); };
  return (
    <div>
      <DataGrid id="hub_providers" rows={providers.map((p) => ({ ...p, id: p.key, state: p.live ? "LIVE (unverified)" : p.adapter === "NOT_BUILT" ? "No adapter" : p.credentialsPresent ? "Ready to test" : "Needs server variables", connected: p.connection?.status || "—" }))} cols={[{ key: "name", label: "Provider" }, { key: "category", label: "Category" }, { key: "adapter", label: "Adapter" }, { key: "state", label: "State" }, { key: "connected", label: "Connection" }]} rowActions={(p) => <button type="button" className="btn btn-secondary" onClick={() => show(p.key)}>Open</button>} />
      {cur && guide && <div className="crm-panel"><h3>{cur.name}</h3><p>{guide.purpose}. {guide.adapterNote}</p>
        <Kv data={{ "Server variables": guide.environmentVariables.join(", ") || "Depends on the provider you choose", "Setup page": guide.setupUrl || "—", "Live verification": cur.liveVerification }} /><p><em>{guide.urlNote}</em></p>
        <ol>{guide.steps.map((s) => <li key={s}>{s}</li>)}</ol>
        {manager && <><Form title="Configure" initial={{ direction: cur.connection?.direction || "IMPORT" }} fields={[{ k: "direction", label: "Direction", type: "select", options: [["IMPORT", "Into Prowosma"], ["EXPORT", "Out of Prowosma"], ["BOTH", "Both ways"]] }, { k: "conflictRule", label: "If both sides changed", type: "select", options: [["ASK", "Ask a person"], ["PROWOSMA_WINS", "Prowosma wins"], ["PROVIDER_WINS", "Provider wins"], ["NEWEST_WINS", "Newest wins"]] }, { k: "mappingText", label: "Field mapping, one per line: source=target", type: "textarea" }, { k: "accountLabel", label: "Account label (not a secret)" }]} submit="Save configuration" busy={busy}
          onSubmit={(b) => run(() => api.hbConfigure(cur.key, { direction: b.direction, conflictRule: b.conflictRule, settings: b.accountLabel ? { accountLabel: b.accountLabel } : {}, mappings: (b.mappingText || "").split("\n").map((l) => l.split("=")).filter((x) => x.length === 2 && x[0].trim() && x[1].trim()).map(([source, target]) => ({ source: source.trim(), target: target.trim() })) }), "Saved.")} />
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={async () => setResult(await api.hbTest(cur.key))}>Test configuration</button> {cur.connection?.status === "CONFIGURED" && <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => run(() => api.hbDisconnect(cur.key), "Disconnected.")}>Disconnect</button>}</>}
        {result && <p>{result.verdict}: {result.note} {result.credentialsMissing.length > 0 && <>Missing: {result.credentialsMissing.join(", ")}</>}</p>}
        <button type="button" className="btn btn-secondary" onClick={() => { setOpen(null); setGuide(null); }}>Close</button></div>}
    </div>
  );
}

function Logs({ manager }) {
  const [s] = usePage(() => (manager ? api.hbLogs() : []));
  return manager ? <Table rows={s.data || []} cols={[["at", "When"], ["provider", "Provider"], ["event", "Event"], ["note", "Note"], ["by", "By"]]} /> : <p>Only managers can see the log.</p>;
}
