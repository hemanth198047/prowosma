// What each CRM list shows and asks for. Kept in one place so the list, the create form and the tests agree.
export const KINDS = {
  companies: {
    title: "Companies", singular: "company", type: "COMPANY",
    columns: [["name", "Name"], ["type", "Type"], ["industry", "Industry"], ["website", "Website"], ["ownerEmail", "Owner"]],
    fields: [
      { key: "name", label: "Company name", required: true },
      { key: "website", label: "Website", placeholder: "acme.com" },
      { key: "industry", label: "Industry" },
      { key: "type", label: "Type", options: ["PROSPECT", "CUSTOMER", "PARTNER", "SUPPLIER", "OTHER"] },
      { key: "phone", label: "Phone" },
    ],
    search: "Search companies, domains, industry",
  },
  contacts: {
    title: "Contacts", singular: "contact", type: "CONTACT",
    columns: [["displayName", "Name"], ["emails", "Email"], ["phones", "Phone"], ["jobTitle", "Job title"], ["ownerEmail", "Owner"]],
    fields: [
      { key: "firstName", label: "First name" },
      { key: "lastName", label: "Last name" },
      { key: "emails", label: "Email", list: true },
      { key: "phones", label: "Phone", list: true },
      { key: "jobTitle", label: "Job title" },
    ],
    search: "Search name, email, phone",
  },
  leads: {
    title: "Leads", singular: "lead", type: "LEAD",
    columns: [["displayName", "Name"], ["companyName", "Company"], ["status", "Status"], ["scoreCategory", "Score"], ["source", "Source"], ["ownerEmail", "Owner"]],
    fields: [
      { key: "firstName", label: "First name" },
      { key: "lastName", label: "Last name" },
      { key: "email", label: "Email" },
      { key: "phone", label: "Phone" },
      { key: "companyName", label: "Company" },
      { key: "jobTitle", label: "Job title" },
      { key: "source", label: "Source", options: ["MANUAL", "WEBSITE_FORM", "REFERRAL", "EVENT", "WEBINAR", "ADVERTISEMENT", "SOCIAL", "PARTNER", "PHONE_ENQUIRY", "OTHER"] },
    ],
    search: "Search name, email, company",
    filters: { status: ["NEW", "ASSIGNED", "CONTACTED", "WORKING", "QUALIFIED", "NURTURING", "DISQUALIFIED", "CONVERTED"] },
  },
  deals: {
    title: "Deals", singular: "deal", type: "DEAL",
    columns: [["name", "Deal"], ["amount", "Amount"], ["status", "Status"], ["expectedCloseDate", "Expected close"], ["ownerEmail", "Owner"]],
    fields: [
      { key: "name", label: "Deal name", required: true },
      { key: "amount", label: "Amount", number: true },
      { key: "currency", label: "Currency", placeholder: "INR" },
      { key: "expectedCloseDate", label: "Expected close", date: true },
      { key: "nextStep", label: "Next step" },
    ],
    search: "Search deals",
  },
};

export function money(amount, currency) {
  if (amount == null || amount === "") return "—";
  const n = Number(amount);
  if (Number.isNaN(n)) return "—";
  try { return new Intl.NumberFormat("en-IN", { style: "currency", currency: currency || "INR", maximumFractionDigits: 0 }).format(n); }
  catch { return `${currency || ""} ${n}`.trim(); }
}

export function cell(row, key) {
  const v = row[key];
  if (Array.isArray(v)) return v.length ? v[0] + (v.length > 1 ? ` +${v.length - 1}` : "") : "—";
  if (key === "amount") return money(v, row.currency);
  if (key === "scoreCategory") return v ? `${v} (${row.score})` : "—";
  return v == null || v === "" ? "—" : String(v);
}

/** Turns the create-form values into the request body: list fields become arrays, numbers become numbers, blanks are dropped. */
export function toBody(fields, values) {
  const body = {};
  for (const f of fields) {
    const raw = values[f.key];
    if (raw == null || String(raw).trim() === "") continue;
    if (f.list) body[f.key] = [String(raw).trim()];
    else if (f.number) body[f.key] = Number(raw);
    else body[f.key] = String(raw).trim();
  }
  return body;
}
