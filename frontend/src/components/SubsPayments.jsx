import { Form, usePage, useRun } from "./OpsKit";
import * as api from "../api/ops";

/** Payment gateway choice, dunning e-mail switch and the retry run. Only a TEST gateway exists: it moves no money, and card numbers are never accepted (tokens only). */
export default function SubsPayments({ manager = false, subs = [] }) {
  const [s, reload] = usePage(() => api.sbPaySettings());
  const [run, busy] = useRun(reload);
  const st = s.data;
  if (!st) return <p role="status">Loading…</p>;
  const gateways = Array.isArray(st.gateways) ? st.gateways : [];
  const active = (Array.isArray(subs) ? subs : []).filter((x) => x.status === "ACTIVE");
  return (
    <div>
      <p>Charges run through a payment gateway adapter. The only one available is TEST: it moves no money and is for trying the flow. A live gateway can't be switched on yet. Card numbers are never accepted here, only the token a provider gives.</p>
      {manager && (
        <Form title="Gateway" submit="Save" busy={busy} initial={{ gateway: st.gateway, dunningEmails: st.dunningEmails ? "yes" : "no" }}
          fields={[{ k: "gateway", label: "Gateway", type: "select", options: [["NONE", "None (payments recorded by hand)"], ...gateways.map((g) => [g.id, `${g.id}${g.live ? "" : " (test, no money)"}`])] },
            { k: "dunningEmails", label: "E-mail customers about failed payments", type: "select", options: [["no", "No"], ["yes", "Yes, once per retry step"]] }]}
          onSubmit={(b) => run(() => api.sbSavePaySettings({ gateway: b.gateway, dunningEmails: b.dunningEmails === "yes" }), "Saved.")} />
      )}
      {manager && active.length > 0 && (
        <Form title="Payment method token" submit="Attach" busy={busy}
          fields={[{ k: "id", label: "Subscription", type: "select", req: true, options: active.map((x) => [x.id, `${x.number} ${x.customerName}`]) }, { k: "ref", label: "Token from the provider (never a card number)", req: true }]}
          onSubmit={(b) => run(() => api.sbPaymentMethod(b.id, b.ref), "Payment method saved.")} />
      )}
      {manager && <p><button className="btn" type="button" disabled={busy} onClick={async () => { const r = await run(() => api.sbRunDunning(), "Retry run done."); if (r) window.alert(`Charged ${r.charged}, declined ${r.declined}, e-mailed ${r.emailed}, cancelled ${r.cancelled}.`); }}>Run retries now</button></p>}
      <p className="crm-muted">Retries happen only when someone runs them: there is no timer.</p>
    </div>
  );
}
