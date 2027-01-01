import { useState } from "react";
import { shopPay } from "../api/ops";

const msg = (e) => e?.response?.data?.message || "That didn't work. Please try again.";

/** Pays a placed card order with a token from the payment provider. Never type a card number: the server refuses one. Only the TEST gateway exists. */
export default function ShopCardPay({ slug = "", order = {}, email = "", btn = {}, onPaid = () => {} }) {
  const [ref, setRef] = useState("");
  const [error, setError] = useState("");
  const [paid, setPaid] = useState(false);
  if (paid) return <p role="status">Payment received. Thank you.</p>;
  return (
    <form onSubmit={async (e) => { e.preventDefault(); setError(""); try { const r = await shopPay(slug, { number: order.number, trackingCode: order.trackingCode, email, paymentMethodRef: ref }); setPaid(true); onPaid(r); } catch (x) { setError(msg(x)); } }}>
      <p>This shop takes card payments through a test gateway, so no money moves. Enter the payment token you were given (never a card number).</p>
      <label>Payment token <input required value={ref} onChange={(e) => setRef(e.target.value)} autoComplete="off" /></label>
      <button style={btn} type="submit">Pay now</button>
      {error && <p role="alert">{error}</p>}
    </form>
  );
}
