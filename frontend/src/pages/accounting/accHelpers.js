// Money on this page is handled as exact decimal text / integer minor units, never as floating point.
export const DIGITS = { JPY: 0, KRW: 0, BHD: 3, KWD: 3, OMR: 3 };
export const digits = (currency) => DIGITS[currency] ?? 2;

/** "1,000.50" → 100050n (minor units). null when it isn't a valid non-negative amount with at most `d` decimals. */
export function toMinor(text, d = 2) {
  let t = String(text ?? "").trim();
  if (t.includes(",")) {
    // Commas are only thousands separators (1,000.50 or 1,00,000.50). "100,30" is refused rather than read as 10030.
    if (!/^\d{1,3}(,\d{2,3})*,\d{3}(\.\d*)?$/.test(t)) return null;
    t = t.replace(/,/g, "");
  }
  if (t === "") return 0n;
  const m = /^(\d+)(?:\.(\d*))?$/.exec(t);
  if (!m) return null;
  const frac = m[2] || "";
  if (frac.length > d) return null;
  return BigInt(m[1] + frac.padEnd(d, "0"));
}

export function fromMinor(minor, d = 2) {
  const neg = minor < 0n;
  const s = (neg ? -minor : minor).toString().padStart(d + 1, "0");
  const body = d ? `${s.slice(0, -d)}.${s.slice(-d)}` : s;
  return neg ? `-${body}` : body;
}

/** Plain display of an amount the server sent (a number or a string): grouped thousands, fixed decimals. */
export function fmt(value, d = 2) {
  if (value === null || value === undefined || value === "") return "";
  const n = Number(value);
  if (!Number.isFinite(n)) return String(value);
  return n.toLocaleString("en-IN", { minimumFractionDigits: d, maximumFractionDigits: d });
}

/** Totals for the entry form: { debit, credit, diff, balanced, valid } in minor units. */
export function totals(lines, d = 2) {
  let debit = 0n, credit = 0n, valid = true;
  for (const l of lines) {
    const dr = toMinor(l.debit, d), cr = toMinor(l.credit, d);
    if (dr === null || cr === null) { valid = false; continue; }
    debit += dr; credit += cr;
  }
  return { debit, credit, diff: debit - credit, balanced: valid && debit === credit && debit > 0n, valid };
}

// The person's own calendar date (not the UTC date, which is "yesterday" for part of the morning in India).
export const today = () => {
  const n = new Date();
  return `${n.getFullYear()}-${String(n.getMonth() + 1).padStart(2, "0")}-${String(n.getDate()).padStart(2, "0")}`;
};
export const ROOT_LABEL = { ASSET: "Asset", LIABILITY: "Liability", EQUITY: "Equity", INCOME: "Income", EXPENSE: "Expense" };

/** quantity (up to 4 decimals) × unit price, rounded half up to the currency's decimals, in minor units. null when either isn't a valid number. */
export function lineMinor(qty, price, d = 2) {
  const q = String(qty ?? "").trim() || "0";
  const qm = /^(\d+)(?:\.(\d{0,4}))?$/.exec(q);
  const pm = toMinor(price, d);
  if (!qm || pm === null) return null;
  const frac = (qm[2] || "").padEnd(4, "0");
  const qScaled = BigInt(qm[1] + frac);          // quantity × 10^4
  const prod = qScaled * pm;                      // × 10^4 of the minor amount
  const half = 5000n;
  return (prod + half) / 10000n;
}

/** A percentage such as "18" or "12.5" as an integer of ten-thousandths (180000, 125000), or null when it isn't a valid rate. */
export function rateScaled(rate) {
  const m = /^(\d{1,3})(?:\.(\d{1,4}))?$/.exec(String(rate ?? "").trim());
  if (!m) return null;
  return BigInt(m[1]) * 10000n + BigInt((m[2] || "").padEnd(4, "0"));
}

/** Tax on a net amount in minor units: net x rate / 100, rounded half up, exactly as the server does it. */
export function taxMinor(netMinor, rate) {
  const r = rateScaled(rate);
  if (r === null || netMinor === null) return 0n;
  return (netMinor * r + 500000n) / 1000000n;
}

/** The tax contained in a gross amount (what a credit or debit note with a tax code holds), rounded like the server. */
export function taxInsideMinor(grossMinor, rate) {
  const r = rateScaled(rate);
  if (r === null || grossMinor === null) return 0n;
  // net = gross / (1 + rate/100), rounded half up; tax = gross - net
  const net = (grossMinor * 1000000n * 2n + (1000000n + r) ) / ((1000000n + r) * 2n);
  return grossMinor - net;
}

/** Like toMinor, but accepts a leading minus sign (a bank overdraft, or a withdrawal the server sent as a negative amount). */
export function signedMinor(text, d = 2) {
  const t = String(text ?? "").trim();
  if (t.startsWith("-")) { const m = toMinor(t.slice(1).trim(), d); return m === null ? null : -m; }
  return toMinor(t, d);
}
