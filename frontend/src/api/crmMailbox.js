import client from "./client";

const unwrap = (r) => r.data;

export const getMailbox = () => client.get("/crm/support/mailbox").then(unwrap);
export const saveMailbox = (b) => client.put("/crm/support/mailbox", b).then(unwrap);
export const testMailbox = () => client.post("/crm/support/mailbox/test").then(unwrap);
export const pollMailbox = () => client.post("/crm/support/mailbox/poll").then(unwrap);
