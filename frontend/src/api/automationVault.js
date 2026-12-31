import client from "./client";

const unwrap = (r) => r.data;

// Credential vault and approved destinations (workspace admins only). Secret values are never returned.
export const vaultStatus = () => client.get("/automation-vault/status").then(unwrap);
export const vaultSecrets = () => client.get("/automation-vault/secrets").then(unwrap);
export const vaultCreateSecret = (b) => client.post("/automation-vault/secrets", b).then(unwrap);
export const vaultUpdateSecret = (id, b) => client.put(`/automation-vault/secrets/${id}`, b).then(unwrap);
export const vaultDeleteSecret = (id) => client.delete(`/automation-vault/secrets/${id}`);
export const vaultDestinations = () => client.get("/automation-vault/destinations").then(unwrap);
export const vaultCreateDestination = (b) => client.post("/automation-vault/destinations", b).then(unwrap);
export const vaultUpdateDestination = (id, b) => client.put(`/automation-vault/destinations/${id}`, b).then(unwrap);
export const vaultVerifyDestination = (id) => client.post(`/automation-vault/destinations/${id}/verify`).then(unwrap);
export const vaultDeleteDestination = (id) => client.delete(`/automation-vault/destinations/${id}`);
