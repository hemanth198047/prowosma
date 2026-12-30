import client from "./client";
import { unwrap } from "./ops";

// My Approvals: one inbox for every module. Being named as an approver is the permission.
export const getApprovalInbox = () => client.get("/approvals/inbox", { _noCache: true }).then(unwrap);
export const getApprovalsRequested = () => client.get("/approvals/requested", { _noCache: true }).then(unwrap);
export const getApprovalsDecided = () => client.get("/approvals/decided", { _noCache: true }).then(unwrap);
export const getApproval = (id) => client.get(`/approvals/${encodeURIComponent(id)}`, { _noCache: true }).then(unwrap);
export const decideApproval = (item, decision, comment, expectedVersion) =>
  client.post(item.source === "CRM" ? `/approvals/crm/${encodeURIComponent(item.id)}/decision` : `/approvals/${encodeURIComponent(item.id)}/decision`, { decision, comment, expectedVersion }).then(unwrap);
export const respondToApproval = (id, comment) => client.post(`/approvals/${encodeURIComponent(id)}/respond`, { comment }).then(unwrap);
export const cancelApproval = (id, reason) => client.post(`/approvals/${encodeURIComponent(id)}/cancel`, { reason }).then(unwrap);
export const getDelegation = () => client.get("/approvals/delegation", { _noCache: true }).then(unwrap);
export const saveDelegation = (body) => client.put("/approvals/delegation", body).then(unwrap);
export const clearDelegation = () => client.delete("/approvals/delegation").then(unwrap);
export const saveAlternate = (alternateEmail) => client.put("/approvals/alternate", { alternateEmail }).then(unwrap);

// Decide from the e-mailed link (no sign-in).
export const getApprovalHubLink = (token) => client.get(`/public/approvals/link/${encodeURIComponent(token)}`).then(unwrap);
export const decideApprovalHubLink = (token, decision, comment) => client.post(`/public/approvals/link/${encodeURIComponent(token)}`, { decision, comment }).then(unwrap);

// AI actions
export const getAiActions = () => client.get("/crm/ai-actions", { _noCache: true }).then(unwrap);
export const proposeAiAction = (body) => client.post("/crm/ai-actions", body).then(unwrap);
export const cancelAiAction = (id, reason) => client.post(`/crm/ai-actions/${encodeURIComponent(id)}/cancel`, { reason }).then(unwrap);
export const rollbackAiAction = (id) => client.post(`/crm/ai-actions/${encodeURIComponent(id)}/rollback`, {}).then(unwrap);
export const getAiActionPolicy = () => client.get("/crm/ai-actions/policy", { _noCache: true }).then(unwrap);
export const saveAiActionPolicy = (body) => client.put("/crm/ai-actions/policy", body).then(unwrap);
