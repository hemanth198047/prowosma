import client from "./client";

const unwrap = (r) => r.data;
const E = "/crm/emailing";

export const emGetSettings = () => client.get(`${E}/settings`).then(unwrap);
export const emSaveSettings = (b) => client.put(`${E}/settings`, b).then(unwrap);
export const emTemplates = () => client.get(`${E}/templates`).then(unwrap);
export const emSaveTemplate = (id, b) => (id ? client.put(`${E}/templates/${id}`, b) : client.post(`${E}/templates`, b)).then(unwrap);
export const emDeleteTemplate = (id) => client.delete(`${E}/templates/${id}`).then(unwrap);
export const emPreview = (id) => client.get(`${E}/templates/${id}/preview`).then(unwrap);
export const emTestSend = (id) => client.post(`${E}/templates/${id}/test`).then(unwrap);
export const emSends = () => client.get(`${E}/sends`).then(unwrap);
export const emSaveSend = (id, b) => (id ? client.put(`${E}/sends/${id}`, b) : client.post(`${E}/sends`, b)).then(unwrap);
export const emDeleteSend = (id) => client.delete(`${E}/sends/${id}`).then(unwrap);
export const emAudience = (id) => client.get(`${E}/sends/${id}/audience`).then(unwrap);
export const emStart = (id, confirmCount) => client.post(`${E}/sends/${id}/start`, { confirmCount }).then(unwrap);
export const emPause = (id) => client.post(`${E}/sends/${id}/pause`).then(unwrap);
export const emResume = (id) => client.post(`${E}/sends/${id}/resume`).then(unwrap);
export const emCancel = (id) => client.post(`${E}/sends/${id}/cancel`).then(unwrap);
export const emResults = (id) => client.get(`${E}/sends/${id}/results`).then(unwrap);
export const emBounce = (b) => client.post(`${E}/bounces`, b).then(unwrap);
