import client from "./client";

const unwrap = (r) => r.data;

export const accStatus = () => client.get("/accounting/status").then(unwrap);
export const accMe = () => client.get("/accounting/me").then(unwrap);

export const getAccounts = (includeInactive = false) => client.get("/accounting/accounts", { params: { includeInactive } }).then(unwrap);
export const createAccount = (body) => client.post("/accounting/accounts", body).then(unwrap);
export const updateAccount = (id, body) => client.put(`/accounting/accounts/${id}`, body).then(unwrap);
export const seedDefaultChart = () => client.post("/accounting/accounts/seed-default").then(unwrap);

export const getFiscalYears = () => client.get("/accounting/fiscal-years").then(unwrap);
export const createFiscalYear = (body) => client.post("/accounting/fiscal-years", body).then(unwrap);
export const setFiscalYearStatus = (id, status) => client.put(`/accounting/fiscal-years/${id}/status`, { status }).then(unwrap);
export const getAccSettings = () => client.get("/accounting/settings").then(unwrap);
export const setLockDate = (lockDate) => client.put("/accounting/settings/lock-date", { lockDate: lockDate || null }).then(unwrap);
export const setBaseCurrency = (currency) => client.put("/accounting/settings/currency", { currency }).then(unwrap);
export const getAccMembers = () => client.get("/accounting/members").then(unwrap);
export const setAccMember = (email, role) => client.put("/accounting/members", { email, role }).then(unwrap);

export const listJournals = (params) => client.get("/accounting/journals", { params }).then(unwrap);
export const getJournal = (id) => client.get(`/accounting/journals/${id}`).then(unwrap);
// The idempotency key makes a double click or a retry after a lost response post once, not twice.
export const postJournal = (body, idempotencyKey) =>
  client.post("/accounting/journals", body, { headers: idempotencyKey ? { "Idempotency-Key": idempotencyKey } : undefined }).then(unwrap);
export const reverseJournal = (id, body) => client.post(`/accounting/journals/${id}/reverse`, body).then(unwrap);

export const getLedger = (params) => client.get("/accounting/reports/general-ledger", { params }).then(unwrap);
export const getPeriodBalances = () => client.get("/accounting/reports/period-balances").then(unwrap);
export const rebuildPeriodBalances = () => client.post("/accounting/reports/period-balances/rebuild").then(unwrap);
export const verifyPeriodBalances = () => client.post("/accounting/reports/period-balances/verify").then(unwrap);
export const getTrialBalance = (params) => client.get("/accounting/reports/trial-balance", { params }).then(unwrap);
/** Fetches a statement as an .xlsx or .pdf file (with the sign-in and workspace headers) and hands it to the browser as a download. */
export async function downloadReportFile(report, format, params) {
  const res = await client.get("/accounting/reports/export", { params: { report, format, ...params }, responseType: "blob" });
  const url = URL.createObjectURL(res.data);
  const a = document.createElement("a"); a.href = url; a.download = `${report}.${format}`; document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
export const getBudgetVsActual = (params) => client.get("/accounting/reports/budget-vs-actual", { params }).then(unwrap);
export const getProfitAndLoss = (params) => client.get("/accounting/reports/profit-and-loss", { params }).then(unwrap);
export const getBalanceSheet = (params) => client.get("/accounting/reports/balance-sheet", { params }).then(unwrap);
export const closeFiscalYear = (id, closingAccountId) => client.post(`/accounting/fiscal-years/${id}/close`, { closingAccountId }).then(unwrap);
export const reopenFiscalYear = (id, memo) => client.post(`/accounting/fiscal-years/${id}/reopen`, { memo }).then(unwrap);

export const listDrafts = (status) => client.get("/accounting/drafts", { params: { status } }).then(unwrap);
export const saveDraft = (id, body) => (id ? client.put(`/accounting/drafts/${id}`, body) : client.post("/accounting/drafts", body)).then(unwrap);
export const discardDraft = (id) => client.delete(`/accounting/drafts/${id}`).then(unwrap);
export const submitDraft = (id) => client.post(`/accounting/drafts/${id}/submit`).then(unwrap);
export const approveDraft = (id) => client.post(`/accounting/drafts/${id}/approve`).then(unwrap);
export const rejectDraft = (id, reason) => client.post(`/accounting/drafts/${id}/reject`, { reason }).then(unwrap);
export const setSelfApproval = (allowed) => client.put("/accounting/settings/self-approval", { allowed }).then(unwrap);

export const getCustomers = (includeInactive = false) => client.get("/accounting/customers", { params: { includeInactive } }).then(unwrap);
export const saveCustomer = (id, body) => (id ? client.put(`/accounting/customers/${id}`, body) : client.post("/accounting/customers", body)).then(unwrap);
export const listInvoices = (params) => client.get("/accounting/invoices", { params }).then(unwrap);
export const getInvoice = (id) => client.get(`/accounting/invoices/${id}`).then(unwrap);
export const saveInvoice = (id, body) => (id ? client.put(`/accounting/invoices/${id}`, body) : client.post("/accounting/invoices", body)).then(unwrap);
export const discardInvoice = (id) => client.delete(`/accounting/invoices/${id}`).then(unwrap);
export const issueInvoice = (id) => client.post(`/accounting/invoices/${id}/issue`).then(unwrap);
export const voidInvoice = (id, date) => client.post(`/accounting/invoices/${id}/void`, { date }).then(unwrap);
// The key makes a double click or a retry after a lost response record one receipt, not two.
export const recordReceipt = (id, body, key) => client.post(`/accounting/invoices/${id}/receipts`, body, { headers: key ? { "Idempotency-Key": key } : undefined }).then(unwrap);
export const getAgeing = (params) => client.get("/accounting/reports/receivables-ageing", { params }).then(unwrap);
export const setReceivablesAccount = (accountId) => client.put("/accounting/settings/receivables-account", { accountId }).then(unwrap);
export const getVendors = (includeInactive = false) => client.get("/accounting/vendors", { params: { includeInactive } }).then(unwrap);
export const saveVendor = (id, body) => (id ? client.put(`/accounting/vendors/${id}`, body) : client.post("/accounting/vendors", body)).then(unwrap);
export const listBills = (params) => client.get("/accounting/bills", { params }).then(unwrap);
export const getBill = (id) => client.get(`/accounting/bills/${id}`).then(unwrap);
export const saveBill = (id, body) => (id ? client.put(`/accounting/bills/${id}`, body) : client.post("/accounting/bills", body)).then(unwrap);
export const discardBill = (id) => client.delete(`/accounting/bills/${id}`).then(unwrap);
export const postBill = (id) => client.post(`/accounting/bills/${id}/post`).then(unwrap);
export const voidBill = (id, date) => client.post(`/accounting/bills/${id}/void`, { date }).then(unwrap);
// The key makes a double click or a retry after a lost response record one payment, not two.
export const recordPayment = (id, body, key) => client.post(`/accounting/bills/${id}/payments`, body, { headers: key ? { "Idempotency-Key": key } : undefined }).then(unwrap);
export const getReceivablesByCurrency = (params) => client.get("/accounting/reports/receivables-by-currency", { params }).then(unwrap);
export const getPayablesByCurrency = (params) => client.get("/accounting/reports/payables-by-currency", { params }).then(unwrap);
export const getPayablesAgeing = (params) => client.get("/accounting/reports/payables-ageing", { params }).then(unwrap);
export const setPayablesAccount = (accountId) => client.put("/accounting/settings/payables-account", { accountId }).then(unwrap);
export const listCreditNotes = (invoiceId) => client.get(`/accounting/invoices/${invoiceId}/credit-notes`).then(unwrap);
export const createCreditNote = (invoiceId, body, key) => client.post(`/accounting/invoices/${invoiceId}/credit-notes`, body, { headers: key ? { "Idempotency-Key": key } : undefined }).then(unwrap);
export const listDebitNotes = (billId) => client.get(`/accounting/bills/${billId}/debit-notes`).then(unwrap);
export const createDebitNote = (billId, body, key) => client.post(`/accounting/bills/${billId}/debit-notes`, body, { headers: key ? { "Idempotency-Key": key } : undefined }).then(unwrap);
export const getTaxCodes = (includeInactive = false) => client.get("/accounting/tax-codes", { params: { includeInactive } }).then(unwrap);
export const createTaxCode = (body) => client.post("/accounting/tax-codes", body).then(unwrap);
export const setTaxCodeActive = (id, active) => client.put(`/accounting/tax-codes/${id}`, { active }).then(unwrap);
export const getTaxSummary = (params) => client.get("/accounting/reports/tax-summary", { params }).then(unwrap);
export const getReconCandidates = (accountId, statementDate) => client.get(`/accounting/reconciliation/${accountId}/candidates`, { params: { statementDate } }).then(unwrap);
export const getReconHistory = (accountId) => client.get(`/accounting/reconciliation/${accountId}`).then(unwrap);
export const completeReconciliation = (accountId, body) => client.post(`/accounting/reconciliation/${accountId}`, body).then(unwrap);
export const undoReconciliation = (id) => client.post(`/accounting/reconciliation/undo/${id}`).then(unwrap);
export const scheduleReversal = (entryId, date) => client.post(`/accounting/journals/${entryId}/schedule-reversal`, { date }).then(unwrap);
export const listScheduledReversals = (status) => client.get("/accounting/scheduled-reversals", { params: status ? { status } : undefined }).then(unwrap);
export const cancelScheduledReversal = (id) => client.delete(`/accounting/scheduled-reversals/${id}`).then(unwrap);
export const runScheduledReversals = () => client.post("/accounting/scheduled-reversals/run").then(unwrap);
export const getCashFlow = (params) => client.get("/accounting/reports/cash-flow", { params }).then(unwrap);
export const setCashFlowClasses = (classes) => client.put("/accounting/settings/cash-flow-classes", { classes }).then(unwrap);
export const setCashAccounts = (accountIds) => client.put("/accounting/settings/cash-accounts", { accountIds }).then(unwrap);
export const importStatement = (accountId, csv) => client.post(`/accounting/statements/${accountId}`, { csv }).then((r) => r.data);
export const getStatementLines = (accountId, upTo) => client.get(`/accounting/statements/${accountId}`, { params: { upTo } }).then((r) => r.data);
export const removeStatementLine = (id) => client.delete(`/accounting/statements/line/${encodeURIComponent(id)}`).then((r) => r.data);

// Foreign currency (ACC-011, journal level)
export const listExchangeRates = (currency) => client.get("/accounting/exchange-rates", { params: currency ? { currency } : undefined }).then(unwrap);
export const importExchangeRates = (body) => client.post("/accounting/exchange-rates/import", body).then(unwrap);
export const setExchangeRate = (body) => client.post("/accounting/exchange-rates", body).then(unwrap);
export const postForeignJournal = (body) => client.post("/accounting/journals/foreign", body).then(unwrap);
export const revalueForeign = (body) => client.post("/accounting/fx/revalue", body).then(unwrap);
