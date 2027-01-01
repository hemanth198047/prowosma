import { useState } from "react";
import { contractProviderSync, contractRemindEmail, contractSendProvider, downloadContractPdf } from "../../api/crm";
import { saveBlob } from "./download";

/**
 * PDF download, e-mailed signing reminders and the signature-provider path for one contract. Only a TEST stand-in provider exists:
 * nothing is sent anywhere through it and its result is not legally certified.
 */
export default function ContractSigningExtras({ doc = {}, act = async (fn) => fn(), onChanged = () => {} }) {
  const [signers, setSigners] = useState("");
  const [note, setNote] = useState("");
  const out = doc.status === "OUT_FOR_SIGNATURE";
  const sendable = (doc.status === "DRAFT" && (!Array.isArray(doc.approvals) || doc.approvals.length === 0)) || doc.status === "APPROVED";
  const list = () => signers.split("\n").map((l) => l.trim()).filter(Boolean).map((l) => { const [name, email] = l.split(","); return { name: (name || "").trim(), email: (email || "").trim() }; });
  return (
    <section aria-label="Signing tools" style={{ display: "grid", gap: 8 }}>
      <h3>PDF, reminders and providers</h3>
      <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
        <button type="button" className="btn-secondary" onClick={async () => { const b = await act(() => downloadContractPdf(doc.id)); if (b instanceof Blob) saveBlob(b, `Contract-${doc.number || doc.id}.pdf`); }}>Download PDF</button>
        {out && !doc.providerId && <button type="button" className="btn-secondary" onClick={async () => { const r = await act(() => contractRemindEmail(doc.id)); if (r) { setNote(`${Array.isArray(r.emailed) ? r.emailed.length : 0} e-mailed. ${r.note || ""}`); onChanged(); } }}>E-mail reminders now</button>}
        {out && doc.providerId && <button type="button" className="btn-secondary" onClick={async () => { const r = await act(() => contractProviderSync(doc.id)); if (r) { setNote(`Provider says: ${r.providerStatus}.`); onChanged(); } }}>Check with {doc.providerId}</button>}
      </div>
      {doc.providerId && <p className="crm-muted">Signing through {doc.providerId} (reference {doc.providerRef}). {doc.providerId === "TEST" ? "This is a stand-in, not a certified provider." : ""}</p>}
      {sendable && (
        <form style={{ display: "grid", gap: 8 }} onSubmit={async (e) => { e.preventDefault(); const r = await act(() => contractSendProvider(doc.id, { provider: "TEST", signers: list() })); if (r) { setNote(r.note || "Sent."); onChanged(); } }}>
          <textarea aria-label="Provider signers" rows={2} placeholder={"One per line: Full name, email"} value={signers} onChange={(e) => setSigners(e.target.value)} />
          <button className="btn-secondary" disabled={!signers.trim()}>Send through the TEST provider</button>
        </form>
      )}
      {note && <p role="status">{note}</p>}
    </section>
  );
}
