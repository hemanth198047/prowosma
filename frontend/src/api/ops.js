import client from "./client";

const unwrap = (r) => r.data;

// Inventory
export const invMe = () => client.get("/inventory/me").then(unwrap);
export const getInvItems = (q, includeInactive) => client.get("/inventory/items", { params: { ...(q ? { q } : {}), includeInactive: !!includeInactive } }).then(unwrap);
export const saveInvItem = (id, body) => (id ? client.put(`/inventory/items/${id}`, body) : client.post("/inventory/items", body)).then(unwrap);
export const getInvWarehouses = () => client.get("/inventory/warehouses").then(unwrap);
export const saveInvWarehouse = (id, body) => (id ? client.put(`/inventory/warehouses/${id}`, body) : client.post("/inventory/warehouses", body)).then(unwrap);
export const getInvStock = (params) => client.get("/inventory/stock", { params }).then(unwrap);
export const getInvMovements = (itemId) => client.get("/inventory/movements", { params: itemId ? { itemId } : {} }).then(unwrap);
export const getInvOverview = (deadDays) => client.get("/inventory/overview", { params: { deadDays } }).then(unwrap);
export const invAction = (action, body) => client.post(`/inventory/${action}`, body).then(unwrap);

// Procurement
export const prcMe = () => client.get("/procurement/me").then(unwrap);
export const getSuppliers = () => client.get("/procurement/suppliers").then(unwrap);
export const saveSupplier = (id, body) => (id ? client.put(`/procurement/suppliers/${id}`, body) : client.post("/procurement/suppliers", body)).then(unwrap);
export const getPurchaseOrders = (status) => client.get("/procurement/orders", { params: status ? { status } : {} }).then(unwrap);
export const createPurchaseOrder = (body) => client.post("/procurement/orders", body).then(unwrap);
export const poAction = (id, action, body) => client.post(`/procurement/orders/${id}/${action}`, body || {}).then(unwrap);
export const getSupplierPerformance = () => client.get("/procurement/supplier-performance").then(unwrap);
