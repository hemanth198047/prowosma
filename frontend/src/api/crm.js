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
