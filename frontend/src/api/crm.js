import client from "./client";

const unwrap = (r) => r.data;

export const crmStatus = () => client.get("/crm/status").then(unwrap);
export const crmMe = () => client.get("/crm/me").then(unwrap);
export const crmSummary = () => client.get("/crm/summary").then(unwrap);

export const getPipelines = () => client.get("/crm/pipelines").then(unwrap);

// Generic record API for companies | contacts | leads | deals
export const listRecords = (kind, params) => client.get(`/crm/${kind}`, { params }).then(unwrap);
export const getRecord = (kind, id) => client.get(`/crm/${kind}/${id}`).then(unwrap);
export const createRecord = (kind, body, allowDuplicate = false) =>
  client.post(`/crm/${kind}`, body, { params: allowDuplicate ? { allowDuplicate: true } : undefined }).then(unwrap);
export const updateRecord = (kind, id, body) => client.patch(`/crm/${kind}/${id}`, body).then(unwrap);
export const archiveRecord = (kind, id) => client.post(`/crm/${kind}/${id}/archive`).then(unwrap);
export const restoreRecord = (kind, id) => client.post(`/crm/${kind}/${id}/restore`).then(unwrap);

// Leads
export const setLeadStatus = (id, status, reason) => client.post(`/crm/leads/${id}/status`, { status, reason }).then(unwrap);
export const assignLead = (id, ownerEmail) => client.post(`/crm/leads/${id}/assign`, { ownerEmail }).then(unwrap);
export const convertLead = (id, body = {}) => client.post(`/crm/leads/${id}/convert`, body).then(unwrap);

// Deals
export const getBoard = (pipelineId) => client.get("/crm/deals/board", { params: { pipelineId } }).then(unwrap);
export const moveDeal = (id, body) => client.post(`/crm/deals/${id}/stage`, body).then(unwrap);
export const getDealHistory = (id) => client.get(`/crm/deals/${id}/history`).then(unwrap);

// Timeline
export const getTimeline = (type, id, params) => client.get(`/crm/timeline/${type}/${id}`, { params }).then(unwrap);
export const createActivity = (body) => client.post("/crm/activities", body).then(unwrap);
export const completeActivity = (id, outcome) => client.post(`/crm/activities/${id}/complete`, { outcome }).then(unwrap);
export const cancelActivity = (id) => client.post(`/crm/activities/${id}/cancel`).then(unwrap);
export const getAudit = (type, id) => client.get(`/crm/audit/${type}/${id}`).then(unwrap);

// Admin
export const getCrmMembers = () => client.get("/crm/admin/members").then(unwrap);
export const setCrmRole = (email, role) => client.put(`/crm/admin/members/${encodeURIComponent(email)}/role`, { role }).then(unwrap);

// Quotes, contracts, campaigns, tickets, knowledge base
export const quoteAction = (id, action, body) => client.post(`/crm/quotes/${id}/${action}`, body || {}).then(unwrap);
export const contractFromQuote = (quoteId, body) => client.post(`/crm/quotes/${quoteId}/contract`, body).then(unwrap);
export const terminateContract = (id, reason) => client.post(`/crm/contracts/${id}/terminate`, { reason }).then(unwrap);
export const startRenewal = (id) => client.post(`/crm/contracts/${id}/renewal`).then(unwrap);
export const campaignPerformance = (id) => client.get(`/crm/campaigns/${id}/performance`).then(unwrap);
export const setTicketStatus = (id, status, resolution) => client.post(`/crm/tickets/${id}/status`, { status, resolution }).then(unwrap);
export const addTicketComment = (id, body, internal) => client.post(`/crm/tickets/${id}/comments`, { body, internal }).then(unwrap);
export const publishArticle = (id, publish) => client.post(`/crm/articles/${id}/${publish ? "publish" : "unpublish"}`).then(unwrap);

// Customer success, automation, reports
export const getAccounts = (band) => client.get("/crm/success/accounts", { params: { band: band || undefined } }).then(unwrap);
export const getRules = () => client.get("/crm/automation/rules").then(unwrap);
export const createRule = (body) => client.post("/crm/automation/rules", body).then(unwrap);
export const updateRule = (id, body) => client.patch(`/crm/automation/rules/${id}`, body).then(unwrap);
export const deleteRule = (id) => client.delete(`/crm/automation/rules/${id}`);
export const getApprovals = (mine) => client.get("/crm/approvals", { params: { mine: !!mine } }).then(unwrap);
export const decideApproval = (id, decision, comment) => client.post(`/crm/approvals/${id}/decision`, { decision, comment }).then(unwrap);
export const getApprovalCover = () => client.get("/crm/approvals/cover").then(unwrap);
export const setApprovalCover = (b) => client.put("/crm/approvals/cover", b).then(unwrap);
export const clearApprovalCover = () => client.delete("/crm/approvals/cover").then(unwrap);
export const getApprovalLink = (token) => client.get(`/public/crm/approval/${encodeURIComponent(token)}`).then(unwrap);
export const decideApprovalLink = (token, decision, comment) => client.post(`/public/crm/approval/${encodeURIComponent(token)}`, { decision, comment }).then(unwrap);
export const cancelApproval = (id) => client.post(`/crm/approvals/${id}/cancel`).then(unwrap);
export const getRuns = (ruleId) => client.get("/crm/automation/runs", { params: { ruleId: ruleId || undefined } }).then(unwrap);
export const getReportSummary = () => client.get("/crm/reports/summary").then(unwrap);

// Custom fields, import/export, merge, targets, AI assistant, webhooks
export const getCustomFields = () => client.get("/crm/custom-fields").then(unwrap);
export const saveCustomFields = (kind, defs) => client.put(`/crm/custom-fields/${kind}`, defs).then(unwrap);
export const previewImport = (kind, csv) => client.post(`/crm/import/${kind}/preview`, { csv }).then(unwrap);
export const commitImport = (kind, csv) => client.post(`/crm/import/${kind}`, { csv }).then(unwrap);
export const exportCsv = (kind) => client.get(`/crm/export/${kind}`, { responseType: "blob" }).then((r) => ({ blob: r.data, rows: Number(r.headers?.["x-row-count"] ?? 0), partial: r.headers?.["x-partial"] === "true" }));
export const getDuplicates = (kind) => client.get(`/crm/duplicates/${kind}`).then(unwrap);
export const mergeRecords = (kind, survivorId, duplicateId) => client.post(`/crm/merge/${kind}`, { survivorId, duplicateId }).then(unwrap);
export const getTargets = (period) => client.get("/crm/targets", { params: { period } }).then(unwrap);
export const setTarget = (body) => client.put("/crm/targets", body).then(unwrap);
export const deleteTarget = (id) => client.delete(`/crm/targets/${id}`);
export const dealBrief = (id) => client.post(`/crm/assistant/deals/${id}/brief`).then(unwrap);
export const leadEmailDraft = (id, goal) => client.post(`/crm/assistant/leads/${id}/email`, { goal }).then(unwrap);
export const getWebhooks = () => client.get("/crm/webhooks").then(unwrap);
export const createWebhook = (body) => client.post("/crm/webhooks", body).then(unwrap);
export const updateWebhook = (id, body) => client.patch(`/crm/webhooks/${id}`, body).then(unwrap);
export const rotateWebhookSecret = (id) => client.post(`/crm/webhooks/${id}/rotate-secret`).then(unwrap);
export const testWebhook = (id) => client.post(`/crm/webhooks/${id}/test`).then(unwrap);
export const deleteWebhook = (id) => client.delete(`/crm/webhooks/${id}`);
export const getWebhookDeliveries = (webhookId) => client.get("/crm/webhooks/deliveries", { params: { webhookId: webhookId || undefined } }).then(unwrap);

// Reports (tables, saved reports, CSV)
export const getReportTable = (section, filters) => client.get(`/crm/reports/table/${section}`, { params: filters }).then(unwrap);
export const getSavedReports = () => client.get("/crm/reports/saved").then(unwrap);
export const createSavedReport = (body) => client.post("/crm/reports/saved", body).then(unwrap);
export const deleteSavedReport = (id) => client.delete(`/crm/reports/saved/${id}`);
export const runSavedReport = (id) => client.get(`/crm/reports/saved/${id}/run`).then(unwrap);
const blobOf = (r) => ({ blob: r.data });
export const reportCsv = (section, filters) => client.get(`/crm/reports/table/${section}/csv`, { params: filters, responseType: "blob" }).then(blobOf);
export const reportPdf = (section, filters) => client.get(`/crm/reports/table/${section}/pdf`, { params: filters, responseType: "blob" }).then(blobOf);
export const savedReportPdf = (id) => client.get(`/crm/reports/saved/${id}/pdf`, { responseType: "blob" }).then(blobOf);
export const getCrmDashboards = () => client.get("/crm/dashboards").then(unwrap);
export const createCrmDashboard = (body) => client.post("/crm/dashboards", body).then(unwrap);
export const updateCrmDashboard = (id, body) => client.patch(`/crm/dashboards/${id}`, body).then(unwrap);
export const deleteCrmDashboard = (id) => client.delete(`/crm/dashboards/${id}`);
export const runCrmDashboard = (id) => client.get(`/crm/dashboards/${id}/run`).then(unwrap);
export const savedReportCsv = (id) => client.get(`/crm/reports/saved/${id}/csv`, { responseType: "blob" }).then(blobOf);

// Price books, territories
export const getPriceBooks = (activeOnly = false) => client.get("/crm/price-books", { params: { activeOnly } }).then(unwrap);
export const createPriceBook = (body) => client.post("/crm/price-books", body).then(unwrap);
export const updatePriceBook = (id, body) => client.patch(`/crm/price-books/${id}`, body).then(unwrap);
export const getTerritories = () => client.get("/crm/territories").then(unwrap);
export const createTerritory = (body) => client.post("/crm/territories", body).then(unwrap);
export const updateTerritory = (id, body) => client.patch(`/crm/territories/${id}`, body).then(unwrap);
export const deleteTerritory = (id) => client.delete(`/crm/territories/${id}`);
export const previewTerritory = (country, industry) => client.get("/crm/territories/preview", { params: { country, industry } }).then(unwrap);
export const partnerPerformance = (id) => client.get(`/crm/partners/${id}/performance`).then(unwrap);

// E-mail, acceptance links, files
export const emailQuote = (id, message) => client.post(`/crm/quotes/${id}/email`, { message }).then(unwrap);
export const emailTicketReply = (id, body) => client.post(`/crm/tickets/${id}/email-reply`, { body }).then(unwrap);
export const createAcceptanceLink = (quoteId, days) => client.post(`/crm/quotes/${quoteId}/acceptance-link`, days ? { days } : {}).then(unwrap);
export const getAcceptanceLinks = (quoteId) => client.get(`/crm/quotes/${quoteId}/acceptance-links`).then(unwrap);
export const cancelAcceptanceLink = (quoteId, id) => client.delete(`/crm/quotes/${quoteId}/acceptance-links/${id}`);
export const calendarFile = () => client.get("/crm/calendar.ics", { responseType: "blob" }).then(blobOf);
export const accountingFile = () => client.get("/crm/export/accounting", { responseType: "blob" }).then(blobOf);

// Public acceptance page (no sign-in)
export const getSignView = (token) => client.get(`/public/crm/sign/${token}`).then(unwrap);
export const signAccept = (token, name, agree) => client.post(`/public/crm/sign/${token}/accept`, { name, agree }).then(unwrap);
export const signDecline = (token, name, reason) => client.post(`/public/crm/sign/${token}/decline`, { name, reason }).then(unwrap);

// Google Calendar, through the connection made for the AI Meeting Assistant
export const googleCalendarStatus = () => client.get("/crm/calendar/google/status").then(unwrap);
export const addAllToGoogle = (timezone) => client.post("/crm/calendar/google/add-all", { timezone }).then(unwrap);
export const addActivityToGoogle = (id, timezone) => client.post(`/crm/activities/${id}/google-event`, { timezone }).then(unwrap);
export const getSupportHours = () => client.get("/crm/support-hours").then(unwrap);
export const saveSupportHours = (body) => client.put("/crm/support-hours", body).then(unwrap);

// Service desk extras
export const getDeskConfig = () => client.get("/crm/desk/config").then(unwrap);
export const saveDeskConfig = (b) => client.put("/crm/desk/config", b).then(unwrap);
export const listCanned = () => client.get("/crm/desk/canned").then(unwrap);
export const createCanned = (b) => client.post("/crm/desk/canned", b).then(unwrap);
export const deleteCanned = (id) => client.delete(`/crm/desk/canned/${id}`);
export const renderCanned = (id, ticketId) => client.get(`/crm/desk/canned/${id}/render`, { params: { ticketId } }).then(unwrap);
export const mergeTicket = (id, targetId) => client.post(`/crm/desk/tickets/${id}/merge`, { targetId }).then(unwrap);
export const splitTicket = (id, b) => client.post(`/crm/desk/tickets/${id}/split`, b).then(unwrap);
export const ticketChildren = (id) => client.get(`/crm/desk/tickets/${id}/children`).then(unwrap);
export const ticketCsatLink = (id) => client.post(`/crm/desk/tickets/${id}/csat-link`).then(unwrap);
export const deskAnalytics = (days) => client.get("/crm/desk/analytics", { params: { days } }).then(unwrap);
export const getCsat = (token) => client.get(`/public/crm/desk/csat/${encodeURIComponent(token)}`).then(unwrap);
export const answerCsat = (token, b) => client.post(`/public/crm/desk/csat/${encodeURIComponent(token)}`, b).then(unwrap);
export const submitWebTicket = (key, b) => client.post(`/public/crm/desk/web/${encodeURIComponent(key)}`, b).then(unwrap);

// Marketing extras
export const mktLists = () => client.get("/crm/mkt/lists").then(unwrap);
export const mktSaveList = (id, b) => (id ? client.put(`/crm/mkt/lists/${id}`, b) : client.post("/crm/mkt/lists", b)).then(unwrap);
export const mktDeleteList = (id) => client.delete(`/crm/mkt/lists/${id}`);
export const mktPreview = (id) => client.get(`/crm/mkt/lists/${id}/preview`).then(unwrap);
export const mktExport = (id) => client.get(`/crm/mkt/lists/${id}/export.csv`, { responseType: "blob" }).then(unwrap);
export const mktSuppressions = () => client.get("/crm/mkt/suppressions").then(unwrap);
export const mktSuppress = (b) => client.post("/crm/mkt/suppressions", b).then(unwrap);
export const mktUnsuppress = (email) => client.delete("/crm/mkt/suppressions", { params: { email } });
export const mktForms = () => client.get("/crm/mkt/forms").then(unwrap);
export const mktSaveForm = (id, b) => (id ? client.put(`/crm/mkt/forms/${id}`, b) : client.post("/crm/mkt/forms", b)).then(unwrap);
export const mktDeleteForm = (id) => client.delete(`/crm/mkt/forms/${id}`);
export const mktUtm = (b) => client.post("/crm/mkt/utm", b).then(unwrap);
export const mktCalendar = (params) => client.get("/crm/mkt/calendar", { params }).then(unwrap);
export const mktRoi = () => client.get("/crm/mkt/roi").then(unwrap);
export const getLeadForm = (key) => client.get(`/public/crm/mkt/form/${encodeURIComponent(key)}`).then(unwrap);
export const submitLeadForm = (key, b) => client.post(`/public/crm/mkt/form/${encodeURIComponent(key)}`, b).then(unwrap);
export const getUnsub = (token) => client.get(`/public/crm/mkt/unsubscribe/${encodeURIComponent(token)}`).then(unwrap);
export const doUnsub = (token) => client.post(`/public/crm/mkt/unsubscribe/${encodeURIComponent(token)}`).then(unwrap);

// Contract documents and signing
export const cdClauses = () => client.get("/crm/clauses").then(unwrap);
export const cdSaveClause = (id, b) => (id ? client.put(`/crm/clauses/${id}`, b) : client.post("/crm/clauses", b)).then(unwrap);
export const cdTemplates = () => client.get("/crm/contract-templates").then(unwrap);
export const cdSaveTemplate = (id, b) => (id ? client.put(`/crm/contract-templates/${id}`, b) : client.post("/crm/contract-templates", b)).then(unwrap);
export const cdList = (status) => client.get("/crm/contract-docs", { params: status ? { status } : {} }).then(unwrap);
export const cdCreate = (b) => client.post("/crm/contract-docs", b).then(unwrap);
export const cdGet = (id) => client.get(`/crm/contract-docs/${id}`).then(unwrap);
export const cdRevise = (id, body, note) => client.post(`/crm/contract-docs/${id}/revise`, { body, note }).then(unwrap);
export const cdRedline = (id, from, to) => client.get(`/crm/contract-docs/${id}/redline`, { params: { from, to } }).then(unwrap);
export const cdRemark = (id, text, quote) => client.post(`/crm/contract-docs/${id}/remarks`, { text, quote }).then(unwrap);
export const cdResolve = (id, rid, resolved) => client.post(`/crm/contract-docs/${id}/remarks/${rid}/resolve`, { resolved }).then(unwrap);
export const cdRequestApproval = (id, approvers) => client.post(`/crm/contract-docs/${id}/request-approval`, { approvers }).then(unwrap);
export const cdDecide = (id, approve, comment) => client.post(`/crm/contract-docs/${id}/decision`, { approve, comment }).then(unwrap);
export const cdRisk = (id) => client.get(`/crm/contract-docs/${id}/risk`).then(unwrap);
export const cdSend = (id, b) => client.post(`/crm/contract-docs/${id}/send`, b).then(unwrap);
export const cdRemind = (id, sid) => client.post(`/crm/contract-docs/${id}/signers/${sid}/remind`).then(unwrap);
export const cdVoid = (id, reason) => client.post(`/crm/contract-docs/${id}/void`, { reason }).then(unwrap);
export const cdVerify = (id) => client.get(`/crm/contract-docs/${id}/verify`).then(unwrap);
export const cdAddObligation = (id, b) => client.post(`/crm/contract-docs/${id}/obligations`, b).then(unwrap);
export const cdObligation = (id, oid, done) => client.post(`/crm/contract-docs/${id}/obligations/${oid}`, { done }).then(unwrap);
export const cdUpcoming = (days) => client.get("/crm/contract-docs/upcoming", { params: { days } }).then(unwrap);
export const cdAnalytics = () => client.get("/crm/contract-docs/analytics").then(unwrap);
export const cdSignView = (token) => client.get(`/public/crm/contract-sign/${encodeURIComponent(token)}`).then(unwrap);
export const cdSign = (token, b) => client.post(`/public/crm/contract-sign/${encodeURIComponent(token)}/sign`, b).then(unwrap);
export const cdDeclineSign = (token, reason) => client.post(`/public/crm/contract-sign/${encodeURIComponent(token)}/decline`, { reason }).then(unwrap);

export const downloadQuotePdf = (id) => client.get(`/crm/quotes/${id}/pdf`, { responseType: "blob" }).then((r) => r.data);

// Customer success plans and playbooks
export const getPlaybooks = () => client.get("/crm/success/playbooks").then(unwrap);
export const getSuccessPlans = (companyId) => client.get(`/crm/success/companies/${companyId}/plans`).then(unwrap);
export const createSuccessPlan = (companyId, body) => client.post(`/crm/success/companies/${companyId}/plans`, body).then(unwrap);
export const updateSuccessPlan = (id, body) => client.patch(`/crm/success/plans/${id}`, body).then(unwrap);
export const tickSuccessStep = (id, stepId, done) => client.post(`/crm/success/plans/${id}/steps/${stepId}`, { done }).then(unwrap);
export const getQuoteSettings = () => client.get("/crm/quote-settings").then(unwrap);
export const setQuoteChain = (b) => client.put("/crm/quote-chain", b).then(unwrap);
export const downloadContractPdf = (id) => client.get(`/crm/contract-docs/${id}/pdf`, { responseType: "blob" }).then((r) => r.data);
export const quoteProviderRequest = (id, b) => client.post(`/crm/quotes/${id}/provider-signature`, b).then(unwrap);
export const quoteProviderSync = (id) => client.post(`/crm/quotes/${id}/provider-sync`).then(unwrap);
export const signatureProviders = () => client.get("/crm/signature-providers").then(unwrap);
export const contractRemindEmail = (id) => client.post(`/crm/contract-docs/${id}/remind-email`).then(unwrap);
export const contractSendProvider = (id, b) => client.post(`/crm/contract-docs/${id}/send-provider`, b).then(unwrap);
export const contractProviderSync = (id) => client.post(`/crm/contract-docs/${id}/provider-sync`).then(unwrap);
export const setQuoteSettings = (secondApprovalDiscountPct) => client.put("/crm/quote-settings", { secondApprovalDiscountPct }).then(unwrap);
export const mktJourneys = () => client.get("/crm/mkt/journeys").then(unwrap);
export const mktSaveJourney = (id, b) => (id ? client.put(`/crm/mkt/journeys/${id}`, b) : client.post("/crm/mkt/journeys", b)).then(unwrap);
export const mktDeleteJourney = (id) => client.delete(`/crm/mkt/journeys/${id}`);
export const mktJourneyStatus = (id, status) => client.post(`/crm/mkt/journeys/${id}/status`, { status }).then(unwrap);
export const mktRunJourney = (id) => client.post(`/crm/mkt/journeys/${id}/run`, {}).then(unwrap);
export const mktJourneyReport = (id) => client.get(`/crm/mkt/journeys/${id}/report`).then(unwrap);
export const mktJourneyPeople = (id) => client.get(`/crm/mkt/journeys/${id}/people`).then(unwrap);
export const getCustomPlaybooks = () => client.get("/crm/success/custom-playbooks").then(unwrap);
export const saveCustomPlaybook = (id, body) => (id ? client.put(`/crm/success/custom-playbooks/${id}`, body) : client.post("/crm/success/custom-playbooks", body)).then(unwrap);
export const getSuccessPlanReport = () => client.get("/crm/success/plan-report").then(unwrap);
export const getSurveyTrigger = () => client.get("/crm/success/survey-trigger").then(unwrap);
export const saveSurveyTrigger = (body) => client.put("/crm/success/survey-trigger", body).then(unwrap);
export const deleteCustomPlaybook = (id) => client.delete(`/crm/success/custom-playbooks/${id}`);
export const getPlanReport = () => client.get("/crm/success/plan-report").then(unwrap);

// Support tiers: response/resolution targets per ticket priority, by customer company
export const getSlaTiers = () => client.get("/crm/sla-tiers").then(unwrap);
export const saveSlaTiers = (body) => client.put("/crm/sla-tiers", body).then(unwrap);

// Support hub (SUP-010): portal settings, catalog, incident/problem/change, chats, e-mailed feedback
export const getSupportConfig = () => client.get("/crm/support/config").then(unwrap);
export const saveSupportConfig = (b) => client.put("/crm/support/config", b).then(unwrap);
export const supportPortalUsers = () => client.get("/crm/support/portal/users").then(unwrap);
export const supportInvite = (contactId) => client.post("/crm/support/portal/invite", { contactId }).then(unwrap);
export const supportUserEnabled = (id, enabled) => client.post(`/crm/support/portal/users/${id}/${enabled ? "enable" : "disable"}`).then(unwrap);
export const supportCatalog = () => client.get("/crm/support/catalog").then(unwrap);
export const supportSaveItem = (id, b) => (id ? client.put(`/crm/support/catalog/${id}`, b) : client.post("/crm/support/catalog", b)).then(unwrap);
export const supportItsmList = (type) => client.get("/crm/support/itsm", { params: { type: type || undefined, size: 100 } }).then(unwrap);
export const supportItsmCreate = (b) => client.post("/crm/support/itsm", b).then(unwrap);
export const supportItsmUpdate = (id, b) => client.put(`/crm/support/itsm/${id}`, b).then(unwrap);
export const supportItsmMove = (id, status) => client.post(`/crm/support/itsm/${id}/move`, { status }).then(unwrap);
export const supportItsmDecide = (id, decision, note) => client.post(`/crm/support/itsm/${id}/decision`, { decision, note }).then(unwrap);
export const supportChats = (status) => client.get("/crm/support/chats", { params: { status: status || undefined } }).then(unwrap);
export const supportChat = (id) => client.get(`/crm/support/chats/${id}`).then(unwrap);
export const supportChatClaim = (id) => client.post(`/crm/support/chats/${id}/claim`).then(unwrap);
export const supportChatReply = (id, body) => client.post(`/crm/support/chats/${id}/messages`, { body }).then(unwrap);
export const supportChatEnd = (id) => client.post(`/crm/support/chats/${id}/end`).then(unwrap);
export const supportChatTicket = (id) => client.post(`/crm/support/chats/${id}/ticket`).then(unwrap);
export const supportEmailFeedback = (ticketId) => client.post(`/crm/support/tickets/${ticketId}/feedback-email`).then(unwrap);

export const getCompanyDefaults = () => client.get("/crm/company-defaults").then(unwrap);
export const saveCompanyDefaults = (b) => client.put("/crm/company-defaults", b).then(unwrap);
export const applyCompanyDefaults = () => client.post("/crm/company-defaults/apply").then(unwrap);
