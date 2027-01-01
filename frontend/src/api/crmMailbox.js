import client from "./client";

const unwrap = (r) => r.data;

export const getMailbox = () => client.get("/crm/support/mailbox").then(unwrap);
export const saveMailbox = (b) => client.put("/crm/support/mailbox", b).then(unwrap);
export const testMailbox = () => client.post("/crm/support/mailbox/test").then(unwrap);
export const pollMailbox = () => client.post("/crm/support/mailbox/poll").then(unwrap);

export const getDeskRules = () => client.get("/crm/support/config").then(unwrap);
export const saveDeskRules = (b) => client.put("/crm/support/config", b).then(unwrap);
export const setCompanyView = (id, on) => client.post(`/crm/support/portal/users/${id}/company-view`, { on }).then(unwrap);
