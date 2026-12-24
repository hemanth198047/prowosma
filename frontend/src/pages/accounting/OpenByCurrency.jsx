import { useEffect, useState } from "react";
import { digits, fmt } from "./accHelpers";

/** What each party still owes (or is owed) in the document's own currency, with its value in the base currency as booked. Shown only when some open document is in another currency. */
export default function OpenByCurrency({ load, asOf, party }) {
  const [data, setData] = useState(null);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    let live = true;
    setFailed(false);
    load({ asOf }).then((r) => { if (live) setData(r); }).catch(() => { if (live) { setData(null); setFailed(true); } });
    return () => { live = false; };
  }, [load, asOf]);
  if (failed) return <p role="alert" className="crm-error">Couldn't load balances by currency.</p>;
  if (!data || !data.rows.some((r) => r.currency !== data.baseCurrency)) return null;
  const base = digits(data.baseCurrency);
  return (
    <section aria-label="Open balances by currency">
      <table className="crm-table">
        <caption className="crm-muted">Open balances in each document's own currency, with the base value as booked ({data.baseCurrency})</caption>
        <thead><tr><th>{party}</th><th>Currency</th><th className="acc-num">Open</th><th className="acc-num">Base value</th><th className="acc-num">Documents</th></tr></thead>
        <tbody>
          {data.rows.map((r) => <tr key={r.partyId + r.currency}><td>{r.partyName}</td><td>{r.currency}</td><td className="acc-num">{fmt(r.outstanding, digits(r.currency))}</td><td className="acc-num">{fmt(r.baseValue, base)}</td><td className="acc-num">{r.documents}</td></tr>)}
        </tbody>
        <tfoot>{data.totals.map((r) => <tr key={r.currency}><th>Total</th><th>{r.currency}</th><th className="acc-num">{fmt(r.outstanding, digits(r.currency))}</th><th className="acc-num">{fmt(r.baseValue, base)}</th><th className="acc-num">{r.documents}</th></tr>)}</tfoot>
      </table>
    </section>
  );
}
