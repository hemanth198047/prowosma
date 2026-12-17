import { useCallback, useEffect, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { getBoard, getPipelines, moveDeal } from "../../api/crm";
import { useToast } from "../../components/ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import CrmList, { CreateDialog } from "./CrmList";
import { money } from "./crmConfig";

/** Open deals by stage. Moving a deal uses the stage rules on the server; a refused move says why. */
export default function DealsBoard() {
  const { can } = useOutletContext();
  const { show } = useToast();
  const [view, setView] = useState("board");
  const [cols, setCols] = useState(null);
  const [error, setError] = useState("");
  const [adding, setAdding] = useState(false);
  const [ends, setEnds] = useState({});
  const [lostFor, setLostFor] = useState(null);
  const [reason, setReason] = useState("");

  useEffect(() => {
    getPipelines().then((ps) => {
      const p = ps.find((x) => x.defaultPipeline) || ps[0];
      setEnds({ won: p?.stages.find((s) => s.type === "WON"), lost: p?.stages.find((s) => s.type === "LOST") });
    }).catch(() => {});
  }, []);

  const load = useCallback(() => getBoard().then((c) => { setCols(c); setError(""); }).catch((e) => setError(apiErrorMessage(e, "Couldn't load the pipeline."))), []);
  useEffect(() => { if (view === "board") load(); }, [view, load]);

  const move = async (deal, stageId, extra = {}) => {
    try { await moveDeal(deal.id, { stageId, ...extra }); show("Deal moved", "success"); setLostFor(null); setReason(""); load(); }
    catch (e) { show(apiErrorMessage(e, "Couldn't move the deal."), "error"); }
  };

  return (
    <section aria-label="Deals">
      <div className="crm-toolbar">
        <div role="group" aria-label="View">
          <button type="button" className={"btn-secondary" + (view === "board" ? " active" : "")} aria-pressed={view === "board"} onClick={() => setView("board")}>Board</button>
          <button type="button" className={"btn-secondary" + (view === "table" ? " active" : "")} aria-pressed={view === "table"} onClick={() => setView("table")}>Table</button>
        </div>
        {can("DEAL", "CREATE") && view === "board" && <button type="button" className="btn-primary" onClick={() => setAdding(true)}>Add deal</button>}
      </div>
      {view === "table" ? <CrmList kind="deals" /> : (
        <>
          {error && <p role="alert" className="crm-error">{error}</p>}
          {!error && !cols && <p role="status">Loading…</p>}
          {cols && (
            <div className="crm-board">
              {cols.map((c) => (
                <div key={c.stage.id} className="crm-column" aria-label={c.stage.name}>
                  <h3>{c.stage.name} <span className="crm-count">{c.count}</span></h3>
                  <p className="crm-muted">{money(c.total, c.currency)} · {money(c.weighted, c.currency)} weighted</p>
                  {c.deals.length === 0 && <p className="crm-muted">No deals</p>}
                  {c.deals.map((d) => (
                    <article key={d.id} className="crm-deal">
                      <Link to={`/crm/deals/${d.id}`}>{d.name}</Link>
                      <span>{money(d.amount, d.currency)}</span>
                      {can("DEAL", "UPDATE") && (
                        <select aria-label={`Move ${d.name}`} value={d.stageId} onChange={(e) => move(d, e.target.value)}>
                          {cols.map((o) => <option key={o.stage.id} value={o.stage.id}>{o.stage.name}</option>)}
                        </select>
                      )}
                      {can("DEAL", "UPDATE") && ends.won && <button type="button" className="btn-secondary" onClick={() => move(d, ends.won.id)}>Won</button>}
                      {can("DEAL", "UPDATE") && ends.lost && lostFor !== d.id && <button type="button" className="btn-secondary" onClick={() => setLostFor(d.id)}>Lost</button>}
                      {lostFor === d.id && (
                        <div className="crm-lost">
                          <input aria-label={`Why was ${d.name} lost?`} placeholder="Why was it lost?" value={reason} onChange={(e) => setReason(e.target.value)} />
                          <button type="button" className="btn-primary" disabled={!reason.trim()} onClick={() => move(d, ends.lost.id, { lostReason: reason.trim() })}>Mark lost</button>
                          <button type="button" className="btn-secondary" onClick={() => setLostFor(null)}>Cancel</button>
                        </div>
                      )}
                    </article>
                  ))}
                </div>
              ))}
            </div>
          )}
        </>
      )}
      {adding && <CreateDialog kind="deals" onClose={() => setAdding(false)} onCreated={() => { setAdding(false); show("Deal added", "success"); load(); }} />}
    </section>
  );
}
