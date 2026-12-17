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

Object.assign(KINDS, {
  products: {
    title: "Products", singular: "product", type: "PRODUCT", noTimeline: true,
    columns: [["name", "Product"], ["sku", "Code"], ["unitPrice", "Price"], ["taxPct", "Tax %"], ["active", "Active"]],
    fields: [
      { key: "name", label: "Product name", required: true },
      { key: "sku", label: "Code (SKU)" },
      { key: "unitPrice", label: "Price", number: true, required: true },
      { key: "currency", label: "Currency", placeholder: "INR" },
      { key: "taxPct", label: "Tax %", number: true },
      { key: "category", label: "Category" },
    ],
    search: "Search products",
  },
  partners: {
    title: "Partners", singular: "partner", type: "PARTNER", noTimeline: true,
    columns: [["name", "Partner"], ["type", "Type"], ["tier", "Tier"], ["commissionPct", "Commission %"], ["status", "Status"]],
    fields: [
      { key: "name", label: "Partner name", required: true },
      { key: "type", label: "Type", options: ["RESELLER", "REFERRAL", "AGENCY", "TECHNOLOGY", "OTHER"] },
      { key: "status", label: "Status", options: ["ACTIVE", "INACTIVE"] },
      { key: "tier", label: "Tier" },
      { key: "contactName", label: "Contact name" },
      { key: "contactEmail", label: "Contact e-mail" },
      { key: "commissionPct", label: "Commission %", number: true },
    ],
    search: "Search partners", filters: { status: ["ACTIVE", "INACTIVE"] },
  },
  quotes: {
    title: "Quotes", singular: "quote", type: "QUOTE", noTimeline: true, noCreate: true,
    columns: [["number", "Quote"], ["title", "Title"], ["status", "Status"], ["total", "Total"], ["validUntil", "Valid until"]],
    fields: [], search: "", filters: { status: ["DRAFT", "PENDING_APPROVAL", "APPROVED", "SENT", "ACCEPTED", "DECLINED", "REJECTED", "EXPIRED"] },
  },
  contracts: {
    title: "Contracts", singular: "contract", type: "CONTRACT", noTimeline: true, noCreate: true,
    columns: [["number", "Contract"], ["title", "Title"], ["state", "State"], ["value", "Value"], ["endDate", "Ends"]],
    fields: [], search: "",
  },
  campaigns: {
    title: "Campaigns", singular: "campaign", type: "CAMPAIGN", noTimeline: true,
    columns: [["name", "Campaign"], ["type", "Type"], ["status", "Status"], ["budget", "Budget"], ["startDate", "Starts"]],
    fields: [
      { key: "name", label: "Campaign name", required: true },
      { key: "type", label: "Type", options: ["EMAIL", "EVENT", "WEBINAR", "ADS", "SOCIAL", "CONTENT", "OTHER"] },
      { key: "status", label: "Status", options: ["PLANNED", "ACTIVE", "COMPLETED", "CANCELLED"] },
      { key: "budget", label: "Budget", number: true },
      { key: "currency", label: "Currency", placeholder: "INR" },
      { key: "startDate", label: "Start", date: true },
      { key: "endDate", label: "End", date: true },
      { key: "goal", label: "Goal" },
    ],
    search: "Search campaigns", filters: { status: ["PLANNED", "ACTIVE", "COMPLETED", "CANCELLED"] },
  },
  tickets: {
    title: "Tickets", singular: "ticket", type: "TICKET", noTimeline: true,
    columns: [["number", "Ticket"], ["subject", "Subject"], ["priority", "Priority"], ["status", "Status"], ["resolutionState", "SLA"], ["ownerEmail", "Assigned"]],
    fields: [
      { key: "subject", label: "Subject", required: true },
      { key: "description", label: "What's wrong?", textarea: true },
      { key: "priority", label: "Priority", options: ["LOW", "MEDIUM", "HIGH", "URGENT"] },
      { key: "category", label: "Category" },
    ],
    search: "Search tickets", filters: { status: ["OPEN", "IN_PROGRESS", "WAITING_CUSTOMER", "RESOLVED", "CLOSED"] },
  },
  articles: {
    title: "Knowledge base", singular: "article", type: "KNOWLEDGE", noTimeline: true,
    columns: [["title", "Article"], ["category", "Category"], ["status", "Status"]],
    fields: [
      { key: "title", label: "Title", required: true },
      { key: "category", label: "Category" },
      { key: "body", label: "Article", textarea: true },
    ],
    search: "Search articles",
  },
});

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
  if (key === "amount" || key === "total" || key === "value" || key === "unitPrice" || key === "budget") return money(v, row.currency);
  if (typeof v === "boolean") return v ? "Yes" : "No";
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
