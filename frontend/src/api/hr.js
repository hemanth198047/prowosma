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

export const getLeaveTypes = () => client.get("/hr/leave-types").then(unwrap);
export const saveLeaveType = (id, body) => (id ? client.put(`/hr/leave-types/${id}`, body) : client.post("/hr/leave-types", body)).then(unwrap);
export const getHolidays = (year) => client.get("/hr/holidays", { params: { year } }).then(unwrap);
export const addHoliday = (body) => client.post("/hr/holidays", body).then(unwrap);
export const removeHoliday = (id) => client.delete(`/hr/holidays/${id}`).then(unwrap);
export const getLeaveBalances = (params) => client.get("/hr/leave/balances", { params }).then(unwrap);
export const adjustLeave = (body) => client.post("/hr/leave/adjust", body).then(unwrap);
export const getLeaveRequests = (params) => client.get("/hr/leave/requests", { params }).then(unwrap);
export const requestLeave = (body) => client.post("/hr/leave/requests", body).then(unwrap);
export const decideLeave = (id, approve, note) => client.post(`/hr/leave/requests/${id}/${approve ? "approve" : "reject"}`, { note }).then(unwrap);
export const cancelLeave = (id) => client.post(`/hr/leave/requests/${id}/cancel`).then(unwrap);

export const getChecklistTemplates = () => client.get("/hr/checklist-templates").then(unwrap);
export const saveChecklistTemplate = (id, body) => (id ? client.put(`/hr/checklist-templates/${id}`, body) : client.post("/hr/checklist-templates", body)).then(unwrap);
export const getEmployeeChecklists = (id) => client.get(`/hr/employees/${id}/checklists`).then(unwrap);
export const startChecklist = (id, body) => client.post(`/hr/employees/${id}/checklists`, body).then(unwrap);
export const cancelChecklist = (id) => client.post(`/hr/checklists/${id}/cancel`).then(unwrap);
export const getMyTasks = () => client.get("/hr/tasks").then(unwrap);
export const completeTask = (id, note) => client.post(`/hr/tasks/${id}/complete`, { note }).then(unwrap);
export const reopenTask = (id) => client.post(`/hr/tasks/${id}/reopen`).then(unwrap);

export const getEmployeeDocuments = (id) => client.get(`/hr/employees/${id}/documents`).then(unwrap);
export const uploadEmployeeDocument = (id, file, category, title) => {
  const form = new FormData();
  form.append("file", file); form.append("category", category); if (title) form.append("title", title);
  return client.post(`/hr/employees/${id}/documents`, form).then(unwrap);
};
export const downloadEmployeeDocument = (docId) => client.get(`/hr/documents/${docId}/download`, { responseType: "blob" }).then((r) => r.data);
export const deleteEmployeeDocument = (docId) => client.delete(`/hr/documents/${docId}`).then(unwrap);

export const carryOverLeave = (year) => client.post("/hr/leave/carry-over", { year }).then(unwrap);

// Payroll (separate switch and separate access from HR)
export const getPaySettings = () => client.get("/hr/payroll/settings").then(unwrap);
export const savePaySettings = (body) => client.put("/hr/payroll/settings", body).then(unwrap);
export const getPayAdmins = () => client.get("/hr/payroll/admins").then(unwrap);
export const setPayAdmin = (email, admin) => client.put("/hr/payroll/admins", { email, admin }).then(unwrap);
export const getPayComponents = () => client.get("/hr/payroll/components").then(unwrap);
export const savePayComponent = (id, body) => (id ? client.put(`/hr/payroll/components/${id}`, body) : client.post("/hr/payroll/components", body)).then(unwrap);
export const getPayAssignments = (employeeId) => client.get(`/hr/payroll/employees/${employeeId}/assignments`).then(unwrap);
export const addPayAssignment = (employeeId, body) => client.post(`/hr/payroll/employees/${employeeId}/assignments`, body).then(unwrap);
export const getPayRuns = () => client.get("/hr/payroll/runs").then(unwrap);
export const getPayRun = (month) => client.get(`/hr/payroll/runs/${month}`).then(unwrap);
export const calculatePayRun = (month) => client.post(`/hr/payroll/runs/${month}/calculate`).then(unwrap);
export const approvePayRun = (month) => client.post(`/hr/payroll/runs/${month}/approve`).then(unwrap);
export const getRunPayslips = (month) => client.get(`/hr/payroll/runs/${month}/payslips`).then(unwrap);
export const getMyPayslips = () => client.get("/hr/payroll/my-payslips").then(unwrap);
export const postPayRun = (month) => client.post(`/hr/payroll/runs/${month}/post`).then(unwrap);
export const getPayRecon = (month) => client.get(`/hr/payroll/runs/${month}/reconciliation`).then(unwrap);
export const downloadBankFile = (month) => client.get(`/hr/payroll/runs/${month}/bank-file`, { responseType: "blob" }).then((r) => r.data);
export const getPayBanks = () => client.get("/hr/payroll/bank-accounts").then(unwrap);
export const savePayBank = (employeeId, body) => client.put(`/hr/payroll/employees/${employeeId}/bank`, body).then(unwrap);
export const getPayAdjustments = (month) => client.get("/hr/payroll/adjustments", { params: { month } }).then(unwrap);
export const addPayAdjustment = (employeeId, body) => client.post(`/hr/payroll/employees/${employeeId}/adjustments`, body).then(unwrap);
export const voidPayAdjustment = (id) => client.post(`/hr/payroll/adjustments/${id}/void`).then(unwrap);
export const getPayLoans = () => client.get("/hr/payroll/loans").then(unwrap);
export const addPayLoan = (employeeId, body) => client.post(`/hr/payroll/employees/${employeeId}/loans`, body).then(unwrap);
export const cancelPayLoan = (id) => client.post(`/hr/payroll/loans/${id}/cancel`).then(unwrap);
export const deferPayInstalment = (id) => client.post(`/hr/payroll/loan-instalments/${id}/defer`).then(unwrap);
export const previewPayArrears = (employeeId, body) => client.post(`/hr/payroll/employees/${employeeId}/arrears/preview`, body).then(unwrap);
export const applyPayArrears = (employeeId, body) => client.post(`/hr/payroll/employees/${employeeId}/arrears`, body).then(unwrap);
export const getPaySettlement = (employeeId) => client.get(`/hr/payroll/employees/${employeeId}/settlement`).then(unwrap);
export const settlePay = (employeeId, body) => client.post(`/hr/payroll/employees/${employeeId}/settlement`, body).then(unwrap);
export const getPayAnalytics = (from, to) => client.get("/hr/payroll/analytics", { params: { from, to } }).then(unwrap);
export const submitPayClaim = (body) => client.post("/hr/payroll/claims", body).then(unwrap);
export const getMyClaims = () => client.get("/hr/payroll/my-claims").then(unwrap);
export const cancelPayClaim = (id) => client.post(`/hr/payroll/claims/${id}/cancel`).then(unwrap);
export const getPayClaims = (status) => client.get("/hr/payroll/claims", { params: status ? { status } : {} }).then(unwrap);
export const approvePayClaim = (id, targetMonth) => client.post(`/hr/payroll/claims/${id}/approve`, { targetMonth }).then(unwrap);
export const rejectPayClaim = (id, reason) => client.post(`/hr/payroll/claims/${id}/reject`, { reason }).then(unwrap);
export const reopenPayClaim = (id) => client.post(`/hr/payroll/claims/${id}/reopen`).then(unwrap);
export const addPayOvertime = (employeeId, body) => client.post(`/hr/payroll/employees/${employeeId}/overtime`, body).then(unwrap);
export const submitPayDeclaration = (body) => client.post("/hr/payroll/declarations", body).then(unwrap);
export const getMyDeclarations = () => client.get("/hr/payroll/my-declarations").then(unwrap);
export const cancelPayDeclaration = (id) => client.post(`/hr/payroll/declarations/${id}/cancel`).then(unwrap);
export const getPayDeclarations = (status) => client.get("/hr/payroll/declarations", { params: status ? { status } : {} }).then(unwrap);
export const verifyPayDeclaration = (id, body) => client.post(`/hr/payroll/declarations/${id}/verify`, body).then(unwrap);
export const rejectPayDeclaration = (id, note) => client.post(`/hr/payroll/declarations/${id}/reject`, { note }).then(unwrap);
export const getStatutoryRules = () => client.get("/hr/payroll/statutory-rules").then(unwrap);
export const addStatutoryRule = (body) => client.post("/hr/payroll/statutory-rules", body).then(unwrap);
