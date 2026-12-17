import { useCallback, useEffect, useState } from "react";
import { Link, useOutletContext, useSearchParams } from "react-router-dom";
import { createRecord, listRecords } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import { KINDS, cell, toBody } from "./crmConfig";
import { CustomFieldInputs, cleanCustom, useCustomFields } from "./CustomFields";

/** One list page for companies, contacts, leads and deals: search, filter, page, and add. */
export default function CrmList({ kind }) {
  const cfg = KINDS[kind];
  const { can } = useOutletContext();
  const { show } = useToast();
  const [params, setParams] = useSearchParams();
  const q = params.get("q") || "";
  const status = params.get("status") || "";
  const category = params.get("category") || "";
  const page = Number(params.get("page") || 0);
  const [data, setData] = useState(null);
  const [error, setError] = useState("");
  const [adding, setAdding] = useState(false);

  const load = useCallback(() => {
    setError("");
    return listRecords(kind, { q: q || undefined, status: status || undefined, category: category || undefined, page, size: 25 })
      .then(setData).catch((e) => { setData(null); setError(apiErrorMessage(e, `Couldn't load ${cfg.title.toLowerCase()}.`)); });
  }, [kind, q, status, category, page, cfg.title]);
  useEffect(() => { load(); }, [load]);

  const set = (patch) => { const next = new URLSearchParams(params); Object.entries(patch).forEach(([k, v]) => (v ? next.set(k, v) : next.delete(k))); setParams(next, { replace: true }); };
  const canCreate = can(cfg.type, "CREATE");

  return (
    <section aria-label={cfg.title}>
      <div className="crm-toolbar">
        <input type="search" aria-label={cfg.search} placeholder={cfg.search} value={q} onChange={(e) => set({ q: e.target.value, page: "" })} />
        {cfg.filters?.status && kind !== "deals" && (
          <select aria-label="Status" value={status} onChange={(e) => set({ status: e.target.value, page: "" })}>
            <option value="">All statuses</option>
            {cfg.filters.status.map((s) => <option key={s} value={s}>{s}</option>)}
          </select>
        )}
        {kind === "leads" && (
          <select aria-label="Score" value={category} onChange={(e) => set({ category: e.target.value, page: "" })}>
            <option value="">All scores</option><option value="HOT">Hot</option><option value="WARM">Warm</option><option value="COLD">Cold</option>
          </select>
        )}
        {canCreate && !cfg.noCreate && <button type="button" className="btn-primary" onClick={() => setAdding(true)}>Add {cfg.singular}</button>}
      </div>

      {error && <p role="alert" className="crm-error">{error} <button type="button" className="btn-secondary" onClick={load}>Try again</button></p>}
      {!error && !data && <p role="status">Loading…</p>}
      {data && data.items.length === 0 && (
        <div className="empty-state"><h2>{q || status || category ? `No ${cfg.title.toLowerCase()} match` : `No ${cfg.title.toLowerCase()} yet`}</h2>
          {canCreate && !q && !status && !category && <p>Add your first {cfg.singular} to get started.</p>}</div>
      )}
      {data && data.items.length > 0 && (
        <>
          <table className="crm-table">
            <thead><tr>{cfg.columns.map(([k, label]) => <th key={k} scope="col">{label}</th>)}</tr></thead>
            <tbody>
              {data.items.map((row) => (
                <tr key={row.id}>
                  {cfg.columns.map(([k], i) => <td key={k}>{i === 0 ? <Link to={`/crm/${kind}/${row.id}`}>{cell(row, k)}</Link> : cell(row, k)}</td>)}
                </tr>
              ))}
            </tbody>
          </table>
          <div className="crm-pager">
            <span>{data.total} total</span>
            <button type="button" className="btn-secondary" disabled={page <= 0} onClick={() => set({ page: String(page - 1) })}>Previous</button>
            <button type="button" className="btn-secondary" disabled={(page + 1) * data.size >= data.total} onClick={() => set({ page: String(page + 1) })}>Next</button>
          </div>
        </>
      )}
      {adding && <CreateDialog kind={kind} onClose={() => setAdding(false)} onCreated={() => { setAdding(false); show(`${cfg.singular[0].toUpperCase()}${cfg.singular.slice(1)} added`, "success"); load(); }} />}
    </section>
  );
}

export function CreateDialog({ kind, onClose, onCreated, extra }) {
  const cfg = KINDS[kind];
  const defs = useCustomFields(cfg.type);
  const [custom, setCustom] = useState({});
  const [values, setValues] = useState({});
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const [dups, setDups] = useState(null);

  const submit = async (allowDuplicate) => {
    setSaving(true); setError("");
    try { const rec = await createRecord(kind, { ...toBody(cfg.fields, values), ...(defs.length ? { customFields: cleanCustom(defs, custom) } : {}), ...(extra || {}) }, allowDuplicate); onCreated(rec); }
    catch (e) {
      const d = e?.response?.data;
      if (d?.code === "POSSIBLE_DUPLICATE") setDups(d.matches || []);
      setError(apiErrorMessage(e, `Couldn't add the ${cfg.singular}.`));
    } finally { setSaving(false); }
  };

  return (
    <div className="crm-dialog-backdrop" role="presentation">
      <form className="crm-dialog" role="dialog" aria-modal="true" aria-label={`Add ${cfg.singular}`} onSubmit={(e) => { e.preventDefault(); submit(false); }}>
        <h2>Add {cfg.singular}</h2>
        {cfg.fields.map((f) => (
          <label key={f.key} className="crm-field">
            <span>{f.label}{f.required ? " *" : ""}</span>
            {f.textarea ? (
              <textarea rows={4} value={values[f.key] || ""} onChange={(e) => setValues({ ...values, [f.key]: e.target.value })} />
            ) : f.options ? (
              <select value={values[f.key] || ""} onChange={(e) => setValues({ ...values, [f.key]: e.target.value })}>
                <option value="">—</option>{f.options.map((o) => <option key={o} value={o}>{o}</option>)}
              </select>
            ) : (
              <input type={f.number ? "number" : f.date ? "date" : "text"} min={f.number ? 0 : undefined} placeholder={f.placeholder} value={values[f.key] || ""}
                onChange={(e) => setValues({ ...values, [f.key]: e.target.value })} required={!!f.required} />
            )}
          </label>
        ))}
        <CustomFieldInputs defs={defs} values={custom} onChange={setCustom} />
        {error && <p role="alert" className="crm-error">{error}</p>}
        {dups && dups.length > 0 && (
          <ul className="crm-dups" aria-label="Possible duplicates">{dups.map((d) => <li key={d.id}><Link to={`/crm/${kind}/${d.id}`}>{d.name}</Link></li>)}</ul>
        )}
        <div className="crm-dialog-actions">
          <button type="button" className="btn-secondary" onClick={onClose}>Cancel</button>
          {dups && <button type="button" className="btn-secondary" disabled={saving} onClick={() => submit(true)}>Add anyway</button>}
          <button type="submit" className="btn-primary" disabled={saving}>{saving ? "Saving…" : "Add"}</button>
        </div>
      </form>
    </div>
  );
}
