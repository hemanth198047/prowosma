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
