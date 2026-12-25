/**
 * Country-aware checks for phone numbers and postal codes, and the order in which an address is written.
 * These are FORMAT checks (length, digits, shape). They cannot tell whether a number or place exists. Only the countries listed are known;
 * for any other country the checks fall back to the general international rule (up to 15 digits) and say so.
 * Dial-code lengths and postal-code shapes below were written from general knowledge and have not been checked against an official numbering-plan source.
 */
export const COUNTRIES = {
  IN: { name: "India", dial: "91", national: [10], postal: /^[1-9]\d{5}$/, postalLabel: "PIN code", order: ["line1", "line2", "city", "state", "postal"], regionLabel: "State" },
  US: { name: "United States", dial: "1", national: [10], postal: /^\d{5}(-\d{4})?$/, postalLabel: "ZIP code", order: ["line1", "line2", "city+state+postal"], regionLabel: "State" },
  CA: { name: "Canada", dial: "1", national: [10], postal: /^[A-Za-z]\d[A-Za-z] ?\d[A-Za-z]\d$/, postalLabel: "Postal code", order: ["line1", "line2", "city+state+postal"], regionLabel: "Province" },
  GB: { name: "United Kingdom", dial: "44", national: [10], postal: /^[A-Za-z]{1,2}\d[A-Za-z\d]? ?\d[A-Za-z]{2}$/, postalLabel: "Postcode", order: ["line1", "line2", "city", "postal"], regionLabel: "County" },
  DE: { name: "Germany", dial: "49", national: null, postal: /^\d{5}$/, postalLabel: "Postleitzahl", order: ["line1", "line2", "postal+city"], regionLabel: "State" },
  AU: { name: "Australia", dial: "61", national: [9], postal: /^\d{4}$/, postalLabel: "Postcode", order: ["line1", "line2", "city+state+postal"], regionLabel: "State" },
  SG: { name: "Singapore", dial: "65", national: [8], postal: /^\d{6}$/, postalLabel: "Postal code", order: ["line1", "line2", "postal"], regionLabel: null },
  AE: { name: "United Arab Emirates", dial: "971", national: [8, 9], postal: null, postalLabel: null, order: ["line1", "line2", "city", "state"], regionLabel: "Emirate" },
};

const byDial = Object.entries(COUNTRIES).map(([code, c]) => [c.dial, code]).sort((a, b) => b[0].length - a[0].length);

/** Checks a phone number. Numbers must be international (+country code) unless defaultCountry says how to read a local one. */
export function checkPhone(raw, defaultCountry) {
  const text = String(raw ?? "").trim();
  if (!text) return { ok: true, empty: true };
  if (/[^\d+\s().-]/.test(text)) return { ok: false, message: "Use digits, spaces and + only." };
  let digits = text.replace(/\D/g, ""); let country = null;
  if (text.startsWith("+")) { const hit = byDial.find(([d]) => digits.startsWith(d)); if (hit) { country = hit[1]; digits = digits.slice(hit[0].length); } else return digits.length >= 8 && digits.length <= 15 ? { ok: true, country: null, e164: `+${digits}`, note: "Country not recognised here: only the general length rule was checked." } : { ok: false, message: "An international number has 8 to 15 digits after the +." }; }
  else if (defaultCountry && COUNTRIES[defaultCountry]) { country = defaultCountry; digits = digits.replace(/^0+/, ""); }
  else return { ok: false, message: "Start with + and the country code, for example +91 98765 43210." };
  const c = COUNTRIES[country];
  if (c.national && !c.national.includes(digits.length)) return { ok: false, country, message: `A ${c.name} number has ${c.national.join(" or ")} digits after +${c.dial}.` };
  if (!c.national && (digits.length < 6 || digits.length > 13)) return { ok: false, country, message: `That does not look like a ${c.name} number.` };
  if (country === "IN" && !/^[6-9]/.test(digits) && digits.length === 10) return { ok: false, country, message: "An Indian mobile number starts with 6, 7, 8 or 9." };
  return { ok: true, country, e164: `+${c.dial}${digits}` };
}

export function checkPostal(country, value) {
  const c = COUNTRIES[country]; const v = String(value ?? "").trim();
  if (!c) return { ok: true, known: false };
  if (!c.postal) return { ok: !v, known: true, message: v ? `${c.name} does not use postal codes.` : undefined };
  if (!v) return { ok: true, empty: true, known: true };
  return c.postal.test(v) ? { ok: true, known: true } : { ok: false, known: true, message: `Not a valid ${c.postalLabel} for ${c.name}.` };
}

/** Writes an address as people in that country expect to read it. Unknown countries get one part per line in the common order. */
export function formatAddress(country, a = {}) {
  const c = COUNTRIES[country]; const order = c ? c.order : ["line1", "line2", "city", "state", "postal"];
  const part = (k) => String(a[k] ?? "").trim();
  const lines = order.map((slot) => {
    if (!slot.includes("+")) return part(slot);
    const ks = slot.split("+"); const vals = ks.map(part).filter(Boolean);
    return slot === "city+state+postal" ? [part("city"), [part("state"), part("postal")].filter(Boolean).join(" ")].filter(Boolean).join(", ") : vals.join(" ");
  }).filter(Boolean);
  if (c && a.country !== false) lines.push(c.name);
  return lines.join("\n");
}
