import { useState } from "react";
import { Link } from "react-router-dom";
import PageHeader from "../components/PageHeader";
import { Bars, Form, Gate, Kv, Table, Tabs, usePage, useRun } from "../components/OpsKit";
import * as api from "../api/ops";

/** Run the online shop: stores, catalogue, pages and blog, coupons, orders, returns and reports. No online payment provider is connected. */
export default function CommercePage() {
  const [tab, setTab] = useState("orders");
  const [state, reload] = usePage(async () => {
    const me = await api.cmMe();
    if (!me.manager) return { me };
    const [stores, products, pages, coupons, orders, returns] = await Promise.all([api.cmStores(), api.cmProducts(), api.cmPages(), api.cmCoupons(), api.cmOrders(), api.cmReturns()]);
    return { me, stores, products, pages, coupons, orders, returns };
  });
  const [run, busy] = useRun(reload);
  return (
    <Gate state={state} name="Shop" flag="commerce" onRetry={reload}>{({ me, stores, products, pages, coupons, orders, returns }) => !me.manager ? (
      <div className="crm-page"><div className="empty-state"><h2>Managers only</h2><p>Ask an admin to make you a manager of the shop module.</p></div></div>
    ) : (
      <div className="acc-page">
        <PageHeader title="Shop and website" description="Online stores, products, pages, orders and returns. Customers pay by the methods you list (cash on delivery, bank transfer, pay at store) and you record the payment here; no card gateway is connected. Customer logins and wishlists are not built." />
        <p>Need the till? <Link to="/pos">Open the point of sale</Link>.</p>
        <Tabs tabs={[["orders", "Orders"], ["returns", "Returns"], ["catalogue", "Products"], ["stores", "Stores"], ["pages", "Pages and blog"], ["coupons", "Coupons and offers"], ["reports", "Reports"]]} value={tab} onChange={setTab} />
        {tab === "orders" && <p><button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const m = window.prompt("Cancel unpaid card orders older than how many minutes? (15 to 1440)", "60"); if (m) run(() => api.cmExpireUnpaid(Number(m)), "Old unpaid card orders cancelled and their held stock released."); }}>Cancel old unpaid card orders</button> <span className="crm-muted">Done by hand: there is no timer.</span></p>}
        {tab === "orders" && <Table rows={orders} cols={[["number", "Order"], ["channel", "Channel"], ["customer", "Customer", (o) => `${o.customer?.name || ""} ${o.customer?.email || ""}`], ["total", "Total"], ["paid", "Paid"], ["status", "Status"], ["paymentStatus", "Payment"]]}
          actions={(o) => <>
            {o.channel === "WEB" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const customerId = window.prompt("Accounting customer id for the draft invoice"); const incomeAccountId = customerId && window.prompt("Income account id"); const taxCodeId = incomeAccountId && window.prompt("Tax code id (blank if the order has no tax)"); if (incomeAccountId) run(() => api.cmDraftInvoice(o.id, { customerId, incomeAccountId, ...(taxCodeId ? { taxCodeId } : {}) }), "Draft sales invoice created in accounting. Review and post it there."); }}>Draft invoice</button>}
            {o.channel === "WEB" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.cmToCrm(o.id), "Customer added to the CRM.")}>To CRM</button>}
            {o.channel === "WEB" && o.paymentStatus !== "PAID" && o.status !== "CANCELLED" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const amount = window.prompt(`Amount received (owed ${Number(o.total) - Number(o.paid)})`); if (amount) run(() => api.cmOrderAction(o.id, "payment", { amount, reference: window.prompt("Reference (optional)") || undefined }), "Payment recorded."); }}>Record payment</button>}
            {o.status === "PLACED" && o.channel === "WEB" && <button className="btn" type="button" disabled={busy} onClick={() => run(() => api.cmOrderAction(o.id, "fulfil", { carrier: window.prompt("Carrier (optional)") || undefined, trackingNumber: window.prompt("Tracking number (optional)") || undefined }), "Fulfilled. Stock was taken out.")}>Fulfil</button>}
            {o.status === "PLACED" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.cmOrderAction(o.id, "cancel"), "Cancelled. Held stock released.")}>Cancel</button>}
            {o.status === "FULFILLED" && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => run(() => api.cmOrderAction(o.id, "delivered"), "Marked delivered.")}>Delivered</button>}
            {["FULFILLED", "DELIVERED"].includes(o.status) && <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => { const sku = window.prompt("Variant id to return (see the order lines)"); const q = sku && window.prompt("How many?"); const reason = q && window.prompt("Why?"); if (reason) run(() => api.cmOrderAction(o.id, "returns", { reason, lines: [{ variantId: sku, quantity: q }] }), "Return opened."); }}>Start return</button>}
          </>} />}
        {tab === "returns" && <Table rows={returns} cols={[["number", "Return"], ["orderNumber", "Order"], ["value", "Value"], ["reason", "Reason"], ["status", "Status"]]}
          actions={(r) => <>{r.status === "REQUESTED" && <><button className="btn" type="button" onClick={() => run(() => api.cmReturnStep(r.id, "approve"), "Approved.")}>Approve</button><button className="btn btn-secondary" type="button" onClick={() => { const note = window.prompt("Reason?"); if (note) run(() => api.cmReturnStep(r.id, "reject", { note }), "Rejected."); }}>Reject</button></>}
            {r.status === "APPROVED" && <button className="btn" type="button" onClick={() => run(() => api.cmReturnStep(r.id, "receive"), "Received and put back in stock.")}>Goods received</button>}
            {r.status === "RECEIVED" && <button className="btn" type="button" onClick={() => run(() => api.cmReturnStep(r.id, "refund", { reference: window.prompt("Refund reference") || undefined }), "Refund recorded.")}>Record refund</button>}</>} />}
        {tab === "stores" && <>
          <Form title="New store" fields={[{ k: "name", label: "Name", req: true }, { k: "slug", label: "Web address name", req: true, ph: "my-shop" }, { k: "currency", label: "Currency", req: true, ph: "INR" }, { k: "warehouseId", label: "Warehouse id (stock is taken from here)" }, { k: "taxPercent", label: "Tax % (you enter the rate)", type: "number" }, { k: "taxInclusive", label: "Prices include tax", type: "checkbox" }, { k: "theme", label: "Look", type: "select", options: [["LIGHT", "Light"], ["DARK", "Dark"], ["WARM", "Warm"]] }, { k: "primaryColor", label: "Main colour", ph: "#4f46e5" }]} submit="Create store" busy={busy} onSubmit={(b) => run(() => api.cmSaveStore(null, b), "Store created as a draft.")} />
          <Table rows={stores} cols={[["name", "Store"], ["slug", "Address", (s) => `/shop/${s.slug}`], ["status", "Status"], ["currency", "Currency"], ["taxPercent", "Tax %"], ["warehouseId", "Warehouse"]]}
            actions={(s) => <>
              <button className="btn btn-secondary" type="button" onClick={() => { const text = window.prompt("Shipping methods, one per line: CODE,Name,price,free over (optional)", "STD,Standard,50,500"); if (text) run(() => api.cmSaveStore(s.id, { name: s.name, shipping: text.split("\n").filter(Boolean).map((l) => { const [code, name, price, freeOver] = l.split(",").map((x) => x.trim()); return { code, name, price, freeOver: freeOver || undefined }; }) }), "Shipping saved."); }}>Shipping</button>
              <button className="btn btn-secondary" type="button" onClick={() => { const pm = window.prompt("Payment methods: CASH_ON_DELIVERY, BANK_TRANSFER, PAY_AT_STORE (comma separated)", (s.paymentMethods || []).join(",")); if (pm !== null) run(() => api.cmSaveStore(s.id, { name: s.name, paymentMethods: pm.split(",").map((x) => x.trim()) }), "Payment methods saved."); }}>Payment methods</button>
              <button className="btn btn-secondary" type="button" onClick={() => { const e = window.prompt("Loyalty points earned per currency unit (0 = off)", s.loyaltyEarnPerUnit ?? "0"); const v = e !== null && window.prompt("Value of one point when spent (0 = can't spend)", s.loyaltyValuePerPoint ?? "0"); if (v !== false && v !== null) run(() => api.cmSaveStore(s.id, { name: s.name, loyaltyEarnPerUnit: e, loyaltyValuePerPoint: v }), "Loyalty saved."); }}>Loyalty</button>
              <button className="btn btn-secondary" type="button" onClick={() => { const g = window.prompt("Card gateway for this shop: NONE or TEST (TEST moves no money; live isn't available)", s.cardGateway || "NONE"); if (g) run(() => api.cmCardGateway(s.id, g.trim().toUpperCase()), "Card gateway saved. Add CARD to the payment methods to offer it."); }}>Card gateway</button>
              <button className="btn" type="button" onClick={() => run(() => api.cmSaveStore(s.id, { name: s.name, status: s.status === "ACTIVE" ? "PAUSED" : "ACTIVE" }), s.status === "ACTIVE" ? "Paused." : "Store is live.")}>{s.status === "ACTIVE" ? "Pause" : "Go live"}</button>
              {s.status === "ACTIVE" && <Link className="btn btn-secondary" to={`/shop/${s.slug}`}>View</Link>}
            </>} />
          <Table title="Registers" rows={[]} cols={[]} empty="Registers are managed from the point of sale screen." />
        </>}
        {tab === "catalogue" && <>
          <Form title="New product" fields={[{ k: "storeId", label: "Store", type: "select", req: true, options: stores.map((s) => [s.id, s.name]) }, { k: "title", label: "Title", req: true }, { k: "slug", label: "Web name", req: true }, { k: "category", label: "Category" }, { k: "sku", label: "SKU", req: true }, { k: "price", label: "Price", type: "number", req: true }, { k: "barcode", label: "Barcode" }, { k: "itemId", label: "Inventory item id (links stock)" }, { k: "description", label: "Description", type: "textarea" }]} submit="Add product" busy={busy}
            onSubmit={(b) => run(() => api.cmSaveProduct(null, { storeId: b.storeId, title: b.title, slug: b.slug, category: b.category, description: b.description, variants: [{ sku: b.sku, price: b.price, barcode: b.barcode, itemId: b.itemId }] }), "Product added as a draft.")} />
          <Table rows={products} cols={[["title", "Product"], ["category", "Category"], ["status", "Status"], ["variants", "Price", (p) => (p.variants || []).map((v) => `${v.sku} ${v.price}`).join(", ")]]}
            actions={(p) => <button className="btn btn-secondary" type="button" onClick={() => run(() => api.cmSaveProduct(p.id, { title: p.title, status: p.status === "ACTIVE" ? "ARCHIVED" : "ACTIVE" }), p.status === "ACTIVE" ? "Archived." : "Now on sale.")}>{p.status === "ACTIVE" ? "Archive" : "Put on sale"}</button>} />
        </>}
        {tab === "pages" && <>
          <Form title="New page" fields={[{ k: "storeId", label: "Store", type: "select", req: true, options: stores.map((s) => [s.id, s.name]) }, { k: "title", label: "Title", req: true }, { k: "slug", label: "Web name", req: true }, { k: "kind", label: "Kind", type: "select", options: [["PAGE", "Page"], ["BLOG", "Blog post"]] }, { k: "template", label: "Start from", type: "select", options: [["LANDING", "Landing page"], ["ABOUT", "About"], ["CONTACT", "Contact"]] }, { k: "body", label: "Text (becomes one text block)", type: "textarea" }]} submit="Add page" busy={busy}
            onSubmit={(b) => run(() => api.cmSavePage(null, { storeId: b.storeId, title: b.title, slug: b.slug, kind: b.kind, ...(b.body ? { blocks: [{ type: "HEADING", text: b.title }, { type: "TEXT", text: b.body }] } : { template: b.template }) }), "Page added as a draft.")} />
          <Table rows={pages} cols={[["title", "Page"], ["kind", "Kind"], ["status", "Status"]]} actions={(p) => <button className="btn btn-secondary" type="button" onClick={() => run(() => api.cmSavePage(p.id, { title: p.title, status: p.status === "PUBLISHED" ? "DRAFT" : "PUBLISHED" }), p.status === "PUBLISHED" ? "Unpublished." : "Published.")}>{p.status === "PUBLISHED" ? "Unpublish" : "Publish"}</button>} />
        </>}
        {tab === "coupons" && <>
          <Form title="New coupon or offer" fields={[{ k: "auto", label: "Automatic offer (no code needed)", type: "checkbox" }, { k: "code", label: "Code (for coupons)" }, { k: "label", label: "Name shown to customers" }, { k: "type", label: "Type", type: "select", req: true, options: [["PERCENT", "Percent off"], ["FIXED", "Amount off"], ["FREE_SHIPPING", "Free shipping"]] }, { k: "value", label: "Value" }, { k: "minSubtotal", label: "Minimum spend", type: "number" }, { k: "usageLimit", label: "Most uses", type: "number" }, { k: "startsOn", label: "Starts", type: "date" }, { k: "endsOn", label: "Ends", type: "date" }, { k: "category", label: "Only this category" }]} submit="Add" busy={busy} onSubmit={(b) => run(() => api.cmSaveCoupon(null, b), "Added.")} />
          <Table rows={coupons} cols={[["code", "Code"], ["label", "Name"], ["type", "Type"], ["value", "Value"], ["used", "Used"], ["usageLimit", "Limit"], ["active", "On"]]} actions={(c) => <button className="btn btn-secondary" type="button" onClick={() => run(() => api.cmSaveCoupon(c.id, { type: c.type, value: c.value, active: !c.active }), "Updated.")}>{c.active ? "Turn off" : "Turn on"}</button>} />
        </>}
        {tab === "reports" && <Reports />}
      </div>
    )}</Gate>
  );
}

function Reports() {
  const [s] = usePage(async () => ({ a: await api.cmAnalytics(), carts: await api.cmAbandoned() }));
  if (!s.data) return <p>Loading…</p>;
  const { a, carts } = s.data;
  return <div><Kv data={a} labels={{ orders: "Orders (not cancelled)", revenue: "Sales", refunds: "Refunded", averageOrder: "Average order", abandonedBaskets: "Baskets left behind (people who agreed to be contacted)" }} /><Bars title="Sales by day" data={a.byDay} /><Bars title="By channel" data={a.byChannel} /><Bars title="Top products" data={a.topProducts} />
    <Table title="Left-behind baskets (follow up yourself; nothing is sent automatically)" rows={carts} cols={[["email", "Email"], ["total", "Basket total"], ["itemCount", "Items"], ["updatedAt", "Last seen"]]} /></div>;
}
