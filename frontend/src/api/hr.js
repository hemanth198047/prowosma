import client from "./client";

const unwrap = (r) => r.data;

export const hrStatus = () => client.get("/hr/status").then(unwrap);
export const hrMe = () => client.get("/hr/me").then(unwrap);
export const getHrDepartments = () => client.get("/hr/departments").then(unwrap);
export const saveHrDepartment = (id, body) => (id ? client.put(`/hr/departments/${id}`, body) : client.post("/hr/departments", body)).then(unwrap);
export const getHrDesignations = () => client.get("/hr/designations").then(unwrap);
export const saveHrDesignation = (id, body) => (id ? client.put(`/hr/designations/${id}`, body) : client.post("/hr/designations", body)).then(unwrap);
export const listEmployees = (params) => client.get("/hr/employees", { params }).then(unwrap);
export const getEmployee = (id) => client.get(`/hr/employees/${id}`).then(unwrap);
export const createEmployee = (body) => client.post("/hr/employees", body).then(unwrap);
export const updateEmployee = (id, body) => client.put(`/hr/employees/${id}`, body).then(unwrap);
export const confirmEmployee = (id, body = {}) => client.post(`/hr/employees/${id}/confirm`, body).then(unwrap);
export const terminateEmployee = (id, body) => client.post(`/hr/employees/${id}/terminate`, body).then(unwrap);
export const getEmployeeHistory = (id) => client.get(`/hr/employees/${id}/history`).then(unwrap);
export const getHrOrgChart = () => client.get("/hr/org-chart").then(unwrap);
