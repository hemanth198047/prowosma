import client from "./client";

const unwrap = (r) => r.data;
// Support (a workspace's own tickets)
export const supportList = () => client.get("/support/tickets").then(unwrap);
export const supportGet = (id) => client.get(`/support/tickets/${id}`).then(unwrap);
export const supportRaise = (b) => client.post("/support/tickets", b).then(unwrap);
export const supportReply = (id, message) => client.post(`/support/tickets/${id}/reply`, { message }).then(unwrap);
export const supportClose = (id) => client.post(`/support/tickets/${id}/close`, {}).then(unwrap);
// Support (platform team)
export const pfSupportList = (status = "") => client.get("/platform/support", { params: status ? { status } : {} }).then(unwrap);
export const pfSupportGet = (id) => client.get(`/platform/support/${id}`).then(unwrap);
export const pfSupportReply = (id, message, internal) => client.post(`/platform/support/${id}/reply`, { message, internal }).then(unwrap);
export const pfSupportAssign = (id, assignee) => client.post(`/platform/support/${id}/assign`, { assignee }).then(unwrap);
export const pfSupportPriority = (id, priority) => client.post(`/platform/support/${id}/priority`, { priority }).then(unwrap);
export const pfSupportStatus = (id, status) => client.post(`/platform/support/${id}/status`, { status }).then(unwrap);
// Custom domains
export const domainsList = () => client.get("/domains").then(unwrap);
export const domainClaim = (domain) => client.post("/domains", { domain }).then(unwrap);
export const domainVerify = (domain) => client.post("/domains/verify", { domain }).then(unwrap);
export const domainLanding = (domain, kind, key) => client.post("/domains/landing", { domain, kind, key }).then(unwrap);
export const domainRemove = (domain) => client.delete("/domains", { params: { domain } }).then(unwrap);
// Plan change preview
export const planChangePreview = (planId) => client.get("/billing/change-preview", { params: { planId } }).then(unwrap);
