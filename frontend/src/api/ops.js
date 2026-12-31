import client from "./client";

/** Never hand a page something it can't render: a null body or an error object becomes a failed load, and an empty object where a list is expected becomes an empty list. */
const fail = (status, message) => Object.assign(new Error(message), { response: { status, data: { message } } });
export const unwrap = (r) => {
  const d = r?.data;
  if (d === null) throw fail(502, "The server sent an empty answer.");
  if (d && typeof d === "object" && Object.getPrototypeOf(d) === Object.prototype) {   // plain JSON objects only: never a Blob or ArrayBuffer
    const keys = Object.keys(d);
    if (keys.length === 0) return [];
    if (typeof d.error === "string" && d.retryAfterSeconds !== undefined) throw fail(429, d.error);
  }
  return d;
};

// Inventory
export const invMe = () => client.get("/inventory/me").then(unwrap);
export const getInvItems = (q, includeInactive) => client.get("/inventory/items", { params: { ...(q ? { q } : {}), includeInactive: !!includeInactive } }).then(unwrap);
export const saveInvItem = (id, body) => (id ? client.put(`/inventory/items/${id}`, body) : client.post("/inventory/items", body)).then(unwrap);
export const getInvWarehouses = () => client.get("/inventory/warehouses").then(unwrap);
export const saveInvWarehouse = (id, body) => (id ? client.put(`/inventory/warehouses/${id}`, body) : client.post("/inventory/warehouses", body)).then(unwrap);
export const getInvLots = (params) => client.get("/inventory/lots", { params }).then(unwrap);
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
export const getOrderReceipts = (id) => client.get(`/procurement/orders/${id}/receipts`).then(unwrap);
export const draftBillFromReceipt = (id, body) => client.post(`/procurement/receipts/${id}/draft-bill`, body).then(unwrap);
export const getOrderMatch = (id) => client.get(`/procurement/orders/${id}/match`).then(unwrap);
export const getPrcSettings = () => client.get("/procurement/settings").then(unwrap);
export const savePrcSettings = (body) => client.put("/procurement/settings", body).then(unwrap);
export const payOrderBill = (id, body) => client.post(`/procurement/orders/${id}/pay`, body).then(unwrap);
export const getOrderPayments = (id) => client.get(`/procurement/orders/${id}/payments`).then(unwrap);
export const attachReceiptInvoice = (id, file) => { const f = new FormData(); f.append("file", file); return client.post(`/procurement/receipts/${id}/invoice`, f).then(unwrap); };
export const downloadReceiptInvoice = (id) => client.get(`/procurement/receipts/${id}/invoice`, { responseType: "blob" }).then(unwrap);
export const getSupplierPerformance = () => client.get("/procurement/supplier-performance").then(unwrap);

// Files
const form = (file, fields) => { const f = new FormData(); f.append("file", file); Object.entries(fields || {}).forEach(([k, v]) => { if (v !== undefined && v !== null && v !== "") (Array.isArray(v) ? v : [v]).forEach((x) => f.append(k, x)); }); return f; };
export const filesMe = () => client.get("/files/me").then(unwrap);
export const getFolders = (parentId) => client.get("/files/folders", { params: parentId ? { parentId } : {} }).then(unwrap);
export const createFolder = (body) => client.post("/files/folders", body).then(unwrap);
export const renameFolder = (id, name) => client.put(`/files/folders/${id}`, { name }).then(unwrap);
export const shareFolder = (id, body) => client.put(`/files/folders/${id}/sharing`, body).then(unwrap);
export const trashFolder = (id) => client.delete(`/files/folders/${id}`);
export const getFiles = (folderId) => client.get("/files/items", { params: folderId ? { folderId } : {} }).then(unwrap);
export const getFile = (id) => client.get(`/files/items/${id}`).then(unwrap);
export const uploadFile = (file, fields) => client.post("/files/items", form(file, fields)).then(unwrap);
export const uploadVersion = (id, file, note) => client.post(`/files/items/${id}/versions`, form(file, { note })).then(unwrap);
export const restoreFileVersion = (id, n) => client.post(`/files/items/${id}/versions/${n}/restore`).then(unwrap);
export const editFile = (id, body) => client.put(`/files/items/${id}`, body).then(unwrap);
export const downloadFile = (id, version) => client.get(`/files/items/${id}/download`, { params: version ? { version } : {}, responseType: "blob" }).then(unwrap);
export const checkOutFile = (id) => client.post(`/files/items/${id}/checkout`).then(unwrap);
export const checkInFile = (id, file, note) => client.post(`/files/items/${id}/checkin`, file ? form(file, { note }) : new FormData()).then(unwrap);
export const trashFile = (id) => client.delete(`/files/items/${id}`);
export const searchFiles = (params) => client.get("/files/search", { params }).then(unwrap);
export const getFileBin = () => client.get("/files/bin").then(unwrap);
export const restoreFromBin = (id) => client.post(`/files/bin/${id}/restore`).then(unwrap);
export const purgeFromBin = (id) => client.delete(`/files/bin/${id}`);
export const setFileHold = (id, hold, reason) => client.put(`/files/items/${id}/hold`, { hold, reason }).then(unwrap);
export const setFileRetention = (id, until) => client.put(`/files/items/${id}/retention`, { until }).then(unwrap);
export const getFileAnalytics = () => client.get("/files/analytics").then(unwrap);
export const createFileShare = (id, body) => client.post(`/files/items/${id}/shares`, body).then(unwrap);
export const getFileShares = (id) => client.get(`/files/items/${id}/shares`).then(unwrap);
export const revokeFileShare = (id) => client.delete(`/files/shares/${id}`);
export const fileCapabilities = () => client.get("/files/capabilities").then(unwrap);
export const fileIndexStatus = () => client.get("/files/index").then(unwrap);
export const fileIndexQueue = (scope) => client.post("/files/index/queue", { scope }).then(unwrap);
export const fileIndexRun = (max) => client.post("/files/index/run", { max }).then(unwrap);
export const fileConversions = (id) => client.get(`/files/items/${id}/conversions`).then(unwrap);
export const convertFile = (id, to) => client.post(`/files/items/${id}/convert`, { to }).then(unwrap);
export const downloadFileBackup = () => client.get("/files/backup", { responseType: "blob" }).then(unwrap);
export const restoreFileBackup = (file) => client.post("/files/restore", form(file)).then(unwrap);
export const getFileBackups = () => client.get("/files/backups").then(unwrap);
export const getFileAudit = (fileId) => client.get("/files/audit", { params: fileId ? { fileId } : {} }).then(unwrap);
export const requestFileApproval = (id, body) => client.post(`/files/items/${id}/approvals`, body).then(unwrap);
export const getFileApprovals = (id) => client.get(`/files/items/${id}/approvals`).then(unwrap);
export const getMyFileApprovals = () => client.get("/files/approvals/mine").then(unwrap);
export const respondFileApproval = (id, body) => client.post(`/files/approvals/${id}/respond`, body).then(unwrap);
export const cancelFileApproval = (id) => client.post(`/files/approvals/${id}/cancel`).then(unwrap);
export const getSharedFile = (token) => client.get(`/public/files/${encodeURIComponent(token)}`).then(unwrap);
export const downloadSharedFile = (token, password) => client.post(`/public/files/${encodeURIComponent(token)}/download`, { password }, { responseType: "blob" }).then(unwrap);

// Chat extras
export const getPins = (channelId) => client.get(`/chat/channels/${channelId}/pins`).then(unwrap);
export const pinMessage = (channelId, messageId) => client.put(`/chat/channels/${channelId}/pins/${messageId}`).then(unwrap);
export const unpinMessage = (channelId, messageId) => client.delete(`/chat/channels/${channelId}/pins/${messageId}`);
export const getSavedMessages = () => client.get("/chat/saved").then(unwrap);
export const saveMessage = (channelId, messageId, note) => client.put(`/chat/channels/${channelId}/saved/${messageId}`, { note }).then(unwrap);
export const unsaveMessage = (messageId) => client.delete(`/chat/saved/${messageId}`);
export const markChannelRead = (channelId) => client.post(`/chat/channels/${channelId}/read`);
export const getUnread = () => client.get("/chat/unread").then(unwrap);
export const getReaders = (channelId, messageId) => client.get(`/chat/channels/${channelId}/messages/${messageId}/readers`).then(unwrap);
export const scheduleMessage = (channelId, content, sendAt) => client.post(`/chat/channels/${channelId}/scheduled`, { content, sendAt }).then(unwrap);
export const getScheduledMessages = () => client.get("/chat/scheduled").then(unwrap);
export const cancelScheduledMessage = (id) => client.delete(`/chat/scheduled/${id}`);
export const createPoll = (channelId, body) => client.post(`/chat/channels/${channelId}/polls`, body).then(unwrap);
export const getPoll = (id) => client.get(`/chat/polls/${id}`).then(unwrap);
export const votePoll = (id, options) => client.post(`/chat/polls/${id}/vote`, { options }).then(unwrap);
export const closePoll = (id) => client.post(`/chat/polls/${id}/close`).then(unwrap);
export const searchChat = (params) => client.get("/chat/search", { params }).then(unwrap);
export const messageToTask = (channelId, messageId, body) => client.post(`/chat/channels/${channelId}/messages/${messageId}/task`, body || {}).then(unwrap);
export const getChatStatuses = () => client.get("/chat/status").then(unwrap);
export const setChatStatus = (body) => client.put("/chat/status", body).then(unwrap);

// Scheduling and timesheets
export const schMe = () => client.get("/schedule/me").then(unwrap);
export const getHours = () => client.get("/schedule/hours").then(unwrap);
export const saveHours = (body) => client.put("/schedule/hours", body).then(unwrap);
export const getTimesheet = (week) => client.get("/schedule/timesheet", { params: week ? { week } : {} }).then(unwrap);
export const submitTimesheet = (week) => client.post("/schedule/timesheet/submit", { week }).then(unwrap);
export const getPendingSheets = () => client.get("/schedule/timesheets/pending").then(unwrap);
export const sheetAction = (id, action, body) => client.post(`/schedule/timesheets/${encodeURIComponent(id)}/${action}`, body || {}).then(unwrap);
export const getUtilization = (from, to) => client.get("/schedule/utilization", { params: { from, to } }).then(unwrap);
export const getApptTypes = () => client.get("/schedule/types").then(unwrap);
export const saveApptType = (id, body) => (id ? client.put(`/schedule/types/${id}`, body) : client.post("/schedule/types", body)).then(unwrap);
export const getMyBookings = () => client.get("/schedule/bookings").then(unwrap);
export const cancelBooking = (id, reason) => client.delete(`/schedule/bookings/${id}`, { params: reason ? { reason } : {} });
export const getResources = () => client.get("/schedule/resources").then(unwrap);
export const saveResource = (id, body) => (id ? client.put(`/schedule/resources/${id}`, body) : client.post("/schedule/resources", body)).then(unwrap);
export const reserveResource = (id, body) => client.post(`/schedule/resources/${id}/reservations`, body).then(unwrap);
export const getReservations = (id, from, to) => client.get(`/schedule/resources/${id}/reservations`, { params: { from, to } }).then(unwrap);
export const downloadIcs = () => client.get("/schedule/calendar.ics", { responseType: "blob" }).then(unwrap);
export const getBookingPage = (publicId) => client.get(`/public/booking/${encodeURIComponent(publicId)}`).then(unwrap);
export const getBookingSlots = (publicId, from, to) => client.get(`/public/booking/${encodeURIComponent(publicId)}/slots`, { params: { from, to } }).then(unwrap);
export const bookSlot = (publicId, body) => client.post(`/public/booking/${encodeURIComponent(publicId)}/book`, body).then(unwrap);
export const getBookingInfo = (token) => client.get(`/public/booking/cancel/${encodeURIComponent(token)}`).then(unwrap);
export const cancelPublicBooking = (token, reason) => client.post(`/public/booking/cancel/${encodeURIComponent(token)}`, { reason });

// Automation hub
export const getRuleTemplates = () => client.get("/automation-hub/templates").then(unwrap);
export const createRuleFromTemplate = (key) => client.post(`/automation-hub/templates/${key}/create`).then(unwrap);
export const duplicateRule = (id) => client.post(`/automation-hub/${id}/duplicate`).then(unwrap);
export const setRuleLimit = (id, maxRunsPerHour) => client.put(`/automation-hub/${id}/limit`, { maxRunsPerHour }).then(unwrap);
export const getRuleAnalytics = () => client.get("/automation-hub/analytics").then(unwrap);

// Business overview
export const getOverview = () => client.get("/bi/overview").then(unwrap);
export const getMetricHistory = (metric) => client.get("/bi/history", { params: { metric } }).then(unwrap);
export const setThreshold = (metric, op, value) => client.put("/bi/thresholds", { metric, op, value }).then(unwrap);
export const clearThreshold = (metric) => client.delete("/bi/thresholds", { params: { metric } });
export const getMetricAnalysis = (metric) => client.get("/bi/analysis", { params: { metric } }).then(unwrap);
export const downloadOverviewPdf = () => client.get("/bi/overview.pdf", { responseType: "blob" }).then(unwrap);
export const getOverviewSubscription = () => client.get("/bi/subscription").then(unwrap);
export const setOverviewSubscription = (frequency) => client.put("/bi/subscription", { frequency }).then(unwrap);
export const clearOverviewSubscription = () => client.delete("/bi/subscription");
export const getBiDashboards = () => client.get("/bi/dashboards").then(unwrap);
export const createBiDashboard = (b) => client.post("/bi/dashboards", b).then(unwrap);
export const updateBiDashboard = (id, b) => client.put(`/bi/dashboards/${id}`, b).then(unwrap);
export const deleteBiDashboard = (id) => client.delete(`/bi/dashboards/${id}`);
export const runBiDashboard = (id) => client.get(`/bi/dashboards/${id}/run`).then(unwrap);
export const downloadOverviewCsv = () => client.get("/bi/overview.csv", { responseType: "blob" }).then(unwrap);

// AI governance
export const getAiLimits = () => client.get("/ai-governance/limits").then(unwrap);
export const saveAiLimits = (body) => client.put("/ai-governance/limits", body).then(unwrap);
export const getAiUsage = (params) => client.get("/ai-governance/usage", { params }).then(unwrap);
export const getAiFeedbackSummary = () => client.get("/ai-governance/feedback").then(unwrap);
export const sendAiFeedback = (body) => client.post("/ai-governance/feedback", body);

// ───────────── Expenses and travel ─────────────
const ex = (m, u, b) => client[m](`/expense${u}`, b).then(unwrap);
export const expMe = () => ex("get", "/me");
export const expPolicy = () => ex("get", "/policy");
export const expSavePolicy = (b) => ex("put", "/policy", b);
export const expClaims = (scope, status) => client.get("/expense/claims", { params: { scope, ...(status ? { status } : {}) } }).then(unwrap);
export const expNewClaim = (b) => ex("post", "/claims", b);
export const expClaim = (id) => ex("get", `/claims/${id}`);
export const expAddLine = (id, b) => ex("post", `/claims/${id}/lines`, b);
export const expRemoveLine = (id, l) => client.delete(`/expense/claims/${id}/lines/${l}`).then(unwrap);
export const expClaimAction = (id, a, b) => ex("post", `/claims/${id}/${a}`, b || {});
export const expUnpostClaim = (id, reason) => ex("post", `/claims/${id}/unpost`, { reason });
export const expEmployeePayables = () => ex("get", "/employee-payables");
export const expPostClaim = (id) => ex("post", `/claims/${id}/post`, {});
export const expPayableCsv = () => client.get("/expense/payable.csv", { responseType: "text" }).then(unwrap);
export const expAdvances = (scope) => client.get("/expense/advances", { params: { scope } }).then(unwrap);
export const expNewAdvance = (b) => ex("post", "/advances", b);
export const expAdvanceAction = (id, a, b) => ex("post", `/advances/${id}/${a}`, b || {});
export const expBudgets = () => ex("get", "/budgets");
export const expNewBudget = (b) => ex("post", "/budgets", b);
export const expTrips = (scope) => client.get("/expense/trips", { params: { scope } }).then(unwrap);
export const expNewTrip = (b) => ex("post", "/trips", b);
export const expReadReceipt = (fileId) => ex("post", `/receipts/${fileId}/read`, {});
export const expTripBooking = (id, b) => ex("post", `/trips/${id}/booking`, b);
export const expTripAction = (id, a, b) => ex("post", `/trips/${id}/${a}`, b || {});
export const expImportCard = (csv) => ex("post", "/card-lines/import", { csv });
export const expCardLines = (status) => client.get("/expense/card-lines", { params: status ? { status } : {} }).then(unwrap);
export const expCardAction = (id, b) => ex("post", `/card-lines/${id}`, b);
export const expAnalytics = (from, to) => client.get("/expense/analytics", { params: { from: from || "", to: to || "" } }).then(unwrap);
export const expBillable = () => ex("get", "/billable");

// ───────────── Assets and IT service ─────────────
const as = (m, u, b) => client[m](`/assets${u}`, b).then(unwrap);
export const astDepAccounts = () => as("get", "/depreciation/accounts");
export const astSaveDepAccounts = (b) => as("put", "/depreciation/accounts", b);
export const astClassAccounts = () => as("get", "/depreciation/class-accounts");
export const astSaveClassAccounts = (b) => as("put", "/depreciation/class-accounts", b);
export const astDeleteClassAccounts = (category) => client.delete("/assets/depreciation/class-accounts", { params: { category } }).then(unwrap);
export const astApproveAcquisition = (id, b) => as("post", `/items/${id}/acquisition/approve`, b || {});
export const astPostAcquisition = (id, b) => as("post", `/items/${id}/acquisition/post`, b);
export const astDepFor = (month) => client.get("/assets/depreciation", { params: { month } }).then(unwrap);
export const astDepRun = (month) => as("post", "/depreciation/run", { month });
export const astRelations = (id) => as("get", `/items/${id}/relations`);
export const astAddRelation = (id, b) => as("post", `/items/${id}/relations`, b);
export const astRemoveRelation = (rid) => client.delete(`/assets/relations/${rid}`).then(unwrap);
export const astImpact = (id) => as("get", `/items/${id}/impact`);
export const astImportDiscovered = (b) => as("post", "/discovery/import", b);
export const astInbox = (status) => client.get("/assets/discovery", { params: status ? { status } : {} }).then(unwrap);
export const astRegisterDiscovered = (id, b) => as("post", `/discovery/${id}/register`, b || {});
export const astDismissDiscovered = (id) => as("post", `/discovery/${id}/dismiss`, {});
export const astNotSeen = (days) => client.get("/assets/discovery/not-seen", { params: { days } }).then(unwrap);
export const astPostDisposal = (id) => as("post", `/items/${id}/dispose/post`, {});
export const astPurchaseOrder = (number) => as("get", `/purchase-orders/${encodeURIComponent(number)}`);
export const astRegisterFromPo = (b) => as("post", "/purchase-orders/register", b);
export const astMe = () => as("get", "/me");
export const astList = (p) => client.get("/assets/items", { params: p || {} }).then(unwrap);
export const astSave = (id, b) => (id ? as("put", `/items/${id}`, b) : as("post", "/items", b));
export const astGet = (id) => as("get", `/items/${id}`);
export const astLabel = (id) => as("get", `/items/${id}/label`);
export const astAction = (id, a, b) => as("post", `/items/${id}/${a}`, b || {});
export const astCloseMaint = (mid, b) => as("post", `/maintenance/${mid}/close`, b || {});
export const astAudits = () => as("get", "/audits");
export const astStartAudit = (b) => as("post", "/audits", b);
export const astScan = (id, tag) => as("post", `/audits/${id}/scan`, { tag });
export const astCloseAudit = (id) => as("post", `/audits/${id}/close`, {});
export const astRequests = (scope) => client.get("/assets/requests", { params: { scope } }).then(unwrap);
export const astNewRequest = (b) => as("post", "/requests", b);
export const astUpdateRequest = (id, b) => as("put", `/requests/${id}`, b);
export const astReport = () => as("get", "/report");
export const astCsv = () => client.get("/assets/register.csv", { responseType: "text" }).then(unwrap);

// ───────────── Forms and surveys ─────────────
const fm = (m, u, b) => client[m](`/forms${u}`, b).then(unwrap);
export const frmMe = () => fm("get", "/me");
export const frmList = () => client.get("/forms").then(unwrap);
export const frmTemplates = () => fm("get", "/templates");
export const frmSave = (id, b) => (id ? fm("put", `/${id}`, b) : client.post("/forms", b).then(unwrap));
export const frmAction = (id, a) => fm("post", `/${id}/${a}`, {});
export const frmFill = (id) => fm("get", `/${id}/fill`);
export const frmSubmit = (id, answers) => fm("post", `/${id}/submit`, { answers });
export const frmDraft = (id, answers) => fm("post", `/${id}/draft`, { answers });
export const frmResume = (id, code) => fm("get", `/${id}/draft/${encodeURIComponent(code)}`);
export const frmResponses = (id, status) => client.get(`/forms/${id}/responses`, { params: status ? { status } : {} }).then(unwrap);
export const frmDecide = (rid, a, b) => fm("post", `/responses/${rid}/${a}`, b || {});
export const frmConvert = (rid, target) => fm("post", `/responses/${rid}/convert/${target}`, {});
export const frmAnalytics = (id) => fm("get", `/${id}/analytics`);
export const frmExport = (id) => client.get(`/forms/${id}/export.csv`, { responseType: "text" }).then(unwrap);
export const pubFormGet = (key) => client.get(`/public/forms/${encodeURIComponent(key)}`).then(unwrap);
export const pubFormSubmit = (key, answers, website, extra) => client.post(`/public/forms/${encodeURIComponent(key)}/submit`, { answers, website, ...(extra || {}) }).then(unwrap);
export const pubFormChallenge = (key) => client.get(`/public/forms/${encodeURIComponent(key)}/challenge`).then(unwrap);
export const pubFormUpload = (key, file) => { const fd = new FormData(); fd.append("file", file); return client.post(`/public/forms/${encodeURIComponent(key)}/upload`, fd).then(unwrap); };
/** Opens a response's uploaded file (only files that passed the virus scan open). */
export async function frmOpenFile(rid, uploadId, name) {
  const res = await client.get(`/forms/responses/${rid}/files/${uploadId}`, { responseType: "blob" });
  const url = URL.createObjectURL(res.data); const a = document.createElement("a"); a.href = url; a.download = name || "file"; document.body.appendChild(a); a.click(); a.remove(); setTimeout(() => URL.revokeObjectURL(url), 1000);
}
export const pubFormDraft = (key, answers) => client.post(`/public/forms/${encodeURIComponent(key)}/draft`, { answers }).then(unwrap);
export const pubFormResume = (key, code) => client.get(`/public/forms/${encodeURIComponent(key)}/draft/${encodeURIComponent(code)}`).then(unwrap);

// ───────────── Whiteboard ─────────────
const bd = (m, u, b) => client[m](`/board${u}`, b).then(unwrap);
export const brdList = () => bd("get", "/boards");
export const brdTemplates = () => bd("get", "/templates");
export const brdCreate = (b) => bd("post", "/boards", b);
export const brdOpen = (id) => bd("get", `/boards/${id}`);
export const brdSettings = (id, b) => bd("put", `/boards/${id}`, b);
export const brdChanges = (id, since) => client.get(`/board/boards/${id}/changes`, { params: { since } }).then(unwrap);
export const brdAdd = (id, b) => bd("post", `/boards/${id}/elements`, b);
export const brdChange = (id, eid, b) => bd("patch", `/boards/${id}/elements/${eid}`, b);
export const brdRemove = (id, eid) => client.delete(`/board/boards/${id}/elements/${eid}`).then(unwrap);
export const brdComment = (id, eid, text) => bd("post", `/boards/${id}/elements/${eid}/comments`, { text });
export const brdComments = (id) => bd("get", `/boards/${id}/comments`);
export const brdResolve = (cid) => bd("post", `/comments/${cid}/resolve`, {});
export const brdVoting = (id, b) => bd("post", `/boards/${id}/voting`, b);
export const brdVote = (id, elementId) => bd("post", `/boards/${id}/vote`, { elementId });
export const brdTimer = (id, minutes) => bd("post", `/boards/${id}/timer`, { minutes });
export const brdVersions = (id) => bd("get", `/boards/${id}/versions`);
export const brdSaveVersion = (id, label) => bd("post", `/boards/${id}/versions`, { label });
export const brdRestore = (id, sid) => bd("post", `/boards/${id}/versions/${sid}/restore`, {});
export const brdToTask = (id, eid) => bd("post", `/boards/${id}/elements/${eid}/task`, {});
export const brdExport = (id) => bd("get", `/boards/${id}/export`);
export const brdLive = () => bd("get", "/live");
export const brdSetLive = (enabled) => bd("put", "/live", { enabled });
export const brdImageBlob = (boardId, elementId) => client.get(`/board/boards/${boardId}/elements/${elementId}/image`, { responseType: "blob" }).then(unwrap);

// ───────────── Shop and point of sale ─────────────
const cm = (m, u, b) => client[m](`/commerce${u}`, b).then(unwrap);
export const cmMe = () => cm("get", "/me");
export const cmStores = () => cm("get", "/stores");
export const cmSaveStore = (id, b) => (id ? cm("put", `/stores/${id}`, b) : cm("post", "/stores", b));
export const cmProducts = (storeId) => client.get("/commerce/products", { params: storeId ? { storeId } : {} }).then(unwrap);
export const cmSaveProduct = (id, b) => (id ? cm("put", `/products/${id}`, b) : cm("post", "/products", b));
export const cmPages = (storeId) => client.get("/commerce/pages", { params: storeId ? { storeId } : {} }).then(unwrap);
export const cmSavePage = (id, b) => (id ? cm("put", `/pages/${id}`, b) : cm("post", "/pages", b));
export const cmCoupons = () => cm("get", "/coupons");
export const cmSaveCoupon = (id, b) => (id ? cm("put", `/coupons/${id}`, b) : cm("post", "/coupons", b));
export const cmOrders = (status, channel) => client.get("/commerce/orders", { params: { ...(status ? { status } : {}), ...(channel ? { channel } : {}) } }).then(unwrap);
export const cmOrderAction = (id, a, b) => cm("post", `/orders/${id}/${a}`, b || {});
export const cmReturns = () => cm("get", "/returns");
export const cmReturnStep = (rid, step, b) => cm("post", `/returns/${rid}/${step}`, b || {});
export const cmAbandoned = () => cm("get", "/abandoned-carts");
export const cmAnalytics = () => cm("get", "/analytics");
export const posRegisters = () => cm("get", "/pos/registers");
export const posAddRegister = (b) => cm("post", "/pos/registers", b);
export const posOpen = (id, b) => cm("post", `/pos/registers/${id}/open`, b);
export const posShifts = () => cm("get", "/pos/shifts");
export const posShift = (id) => cm("get", `/pos/shifts/${id}`);
export const posCash = (id, b) => cm("post", `/pos/shifts/${id}/cash`, b);
export const posClose = (id, b) => cm("post", `/pos/shifts/${id}/close`, b);
export const posLookup = (registerId, q) => client.get("/commerce/pos/lookup", { params: { registerId, q } }).then(unwrap);
export const posSale = (b) => cm("post", "/pos/sales", b);
export const posSales = (sessionId, review) => client.get("/commerce/pos/sales", { params: { ...(sessionId ? { sessionId } : {}), review: !!review } }).then(unwrap);
export const posReturn = (id, b) => cm("post", `/pos/sales/${id}/return`, b);
export const posReceipt = (id) => cm("get", `/pos/sales/${id}/receipt`);
export const posIssueGift = (b) => cm("post", "/pos/giftcards", b);
export const posGiftBalance = (code) => cm("post", "/pos/giftcards/balance", { code });
export const posCustomer = (email) => client.get("/commerce/pos/customer", { params: { email } }).then(unwrap);
const sh = (slug) => `/public/shop/${encodeURIComponent(slug)}`;
export const shopStore = (slug) => client.get(sh(slug)).then(unwrap);
export const shopPage = (slug, page) => client.get(`${sh(slug)}/page/${encodeURIComponent(page)}`).then(unwrap);
export const shopProducts = (slug, q, category) => client.get(`${sh(slug)}/products`, { params: { ...(q ? { q } : {}), ...(category ? { category } : {}) } }).then(unwrap);
export const shopQuote = (slug, b) => client.post(`${sh(slug)}/quote`, b).then(unwrap);
export const shopCheckout = (slug, b) => client.post(`${sh(slug)}/checkout`, b).then(unwrap);
export const shopSaveCart = (slug, b) => client.post(`${sh(slug)}/cart`, b).then(unwrap);
export const shopTrack = (slug, b) => client.post(`${sh(slug)}/track`, b).then(unwrap);

// ───────────── Manufacturing ─────────────
const mf = (m, u, b) => client[m](`/manufacturing${u}`, b).then(unwrap);
export const mfMe = () => mf("get", "/me");
export const mfWcs = () => mf("get", "/work-centers");
export const mfSaveWc = (id, b) => (id ? mf("put", `/work-centers/${id}`, b) : mf("post", "/work-centers", b));
export const mfPm = (id, b) => mf("post", `/work-centers/${id}/maintenance`, b || {});
export const mfPmDue = () => mf("get", "/maintenance-due");
export const mfBoms = () => mf("get", "/boms");
export const mfAddBom = (b) => mf("post", "/boms", b);
export const mfActivate = (id) => mf("post", `/boms/${id}/activate`, {});
export const mfMrp = (p) => client.get("/manufacturing/mrp", { params: p }).then(unwrap);
export const mfOrders = (status) => client.get("/manufacturing/orders", { params: status ? { status } : {} }).then(unwrap);
export const mfOrder = (id) => mf("get", `/orders/${id}`);
export const mfCreate = (b) => mf("post", "/orders", b);
export const mfOrderAct = (id, act, b) => mf("post", `/orders/${id}/${act}`, b || {});
export const mfTerminalQueue = (workCenterId) => client.get("/manufacturing/terminal/queue", { params: { workCenterId } }).then(unwrap);
export const mfTerminalOp = (id, seq, act, b, operatorSession) => operatorSession
  ? client.post(`/manufacturing/terminal/orders/${id}/operations/${seq}/${act}`, b || {}, { headers: { "X-Operator-Session": operatorSession } }).then(unwrap)
  : mf("post", `/terminal/orders/${id}/operations/${seq}/${act}`, b || {});
export const mfAtSuppliers = () => mf("get", "/at-suppliers");
export const mfRateHelp = (b) => mf("post", "/rate-help", b);
export const mfOp = (id, seq, act, b) => mf("post", `/orders/${id}/operations/${seq}/${act}`, b || {});
export const mfCapacity = (from, to) => client.get("/manufacturing/capacity", { params: { from, to } }).then(unwrap);
export const mfAnalytics = () => mf("get", "/analytics");

// ───────────── Field service and logistics ─────────────
const fs = (m, u, b) => client[m](`/fieldservice${u}`, b).then(unwrap);
export const fsMe = () => fs("get", "/me");
export const fsTerritories = () => fs("get", "/territories");
export const fsAddTerritory = (b) => fs("post", "/territories", b);
export const fsTechs = () => fs("get", "/technicians");
export const fsSaveTech = (id, b) => (id ? fs("put", `/technicians/${id}`, b) : fs("post", "/technicians", b));
export const fsTimeOff = (id, b) => fs("post", `/technicians/${id}/time-off`, b);
export const fsSharing = (on) => fs("post", "/me/sharing", { on });
export const fsPing = (lat, lng) => fs("post", "/me/location", { lat, lng });
export const fsLocations = () => fs("get", "/locations");
export const fsRoute = (day, email) => client.get("/fieldservice/route", { params: { day, email } }).then(unwrap);
export const fsJobs = (status, mine) => client.get("/fieldservice/jobs", { params: { status, mine } }).then(unwrap);
export const fsJob = (id) => fs("get", `/jobs/${id}`);
export const fsCreateJob = (b) => fs("post", "/jobs", b);
export const fsSuggest = (id, start) => client.get(`/fieldservice/jobs/${id}/suggest`, { params: { start } }).then(unwrap);
export const fsJobAct = (id, act, b) => fs("post", `/jobs/${id}/${act}`, b || {});
export const fsContracts = () => fs("get", "/contracts");
export const fsSaveContract = (id, b) => (id ? fs("put", `/contracts/${id}`, b) : fs("post", "/contracts", b));
export const fsGenerate = (days) => client.post("/fieldservice/contracts/generate", null, { params: { days } }).then(unwrap);
export const fsDeliveries = () => fs("get", "/deliveries");
export const fsAddDelivery = (b) => fs("post", "/deliveries", b);
export const fsDeliveryAct = (id, act, b) => fs("post", `/deliveries/${id}/${act}`, b || {});
export const fsAnalytics = () => fs("get", "/analytics");

// ───────────── Business planning ─────────────
const pl = (m, u, b) => client[m](`/planning${u}`, b).then(unwrap);
const enc = encodeURIComponent;
export const plMe = () => pl("get", "/me");
export const bdList = () => pl("get", "/budgets");
export const bdCreate = (b) => pl("post", "/budgets", b);
export const bdGet = (id) => pl("get", `/budgets/${id}`);
export const bdSettings = (id, b) => pl("put", `/budgets/${id}/settings`, b);
export const bdNewVersion = (id, b) => pl("post", `/budgets/${id}/versions`, b);
export const bdVersion = (id, vid) => pl("get", `/budgets/${id}/versions/${vid}`);
export const bdLines = (id, vid, b) => pl("put", `/budgets/${id}/versions/${vid}/lines`, b);
export const bdStep = (id, vid, step, b) => pl("post", `/budgets/${id}/versions/${vid}/${step}`, b || {});
export const bdVariance = (id, version) => client.get(`/planning/budgets/${id}/variance`, { params: { version } }).then(unwrap);
export const plPlans = () => pl("get", "/plans");
export const plPlan = (id) => pl("get", `/plans/${id}`);
export const plCreate = (b) => pl("post", "/plans", b);
export const plAddScenario = (id, b) => pl("post", `/plans/${id}/scenarios`, b);
export const plDrivers = (id, sc, b) => pl("put", `/plans/${id}/scenarios/${enc(sc)}/drivers`, b);
export const plLines = (id, sc, b) => pl("put", `/plans/${id}/scenarios/${enc(sc)}/lines`, b);
export const plTeam = (id, sc, b) => pl("put", `/plans/${id}/scenarios/${enc(sc)}/team`, b);
export const plBreakEven = (id, sc, b) => pl("put", `/plans/${id}/scenarios/${enc(sc)}/break-even`, b);
export const plActual = (id, month, b) => pl("put", `/plans/${id}/actuals/${month}`, b);
export const plResult = (id, sc, forecast) => client.get(`/planning/plans/${id}/scenarios/${enc(sc)}/result`, { params: { forecast } }).then(unwrap);
export const plCompare = (id) => pl("get", `/plans/${id}/compare`);
export const plSensitivity = (id, sc, driver, steps) => client.get(`/planning/plans/${id}/scenarios/${enc(sc)}/sensitivity`, { params: { driver, steps } }).then(unwrap);
export const plLineActuals = (id, sc) => pl("post", `/plans/${id}/scenarios/${enc(sc)}/line-actuals`, {});
export const plActualsFromAccounting = (id, b) => pl("post", `/plans/${id}/actuals/from-accounting`, b || {});
export const plPublishBudget = (id, scenario) => pl("post", `/plans/${id}/budget/publish`, { scenario });
export const plBudgetVariance = (id) => pl("get", `/plans/${id}/budget/variance`);
export const plAct = (id, act, b) => pl("post", `/plans/${id}/${act}`, b || {});
export const plItems = (kind) => pl("get", `/items/${kind}`);
export const plSaveItem = (kind, id, b) => (id ? pl("put", `/items/${kind}/${id}`, b) : pl("post", `/items/${kind}`, b));
export const plDeleteItem = (id) => pl("delete", `/items/${id}`);

// ───────────── Software development and QA ─────────────
const dq = (m, u, b) => client[m](`/devqa${u}`, b).then(unwrap);
const dqGet = (u, params) => client.get(`/devqa${u}`, { params }).then(unwrap);
export const dqMe = () => dq("get", "/me");
export const dqProjects = () => dq("get", "/projects");
export const dqAddProject = (b) => dq("post", "/projects", b);
export const dqIssues = (p) => dqGet("/issues", p);
export const dqAddIssue = (b) => dq("post", "/issues", b);
export const dqEditIssue = (id, b) => dq("put", `/issues/${id}`, b);
export const dqMove = (id, to, note) => dq("post", `/issues/${id}/transition`, { to, note });
export const dqSprints = (projectId) => dqGet("/sprints", { projectId });
export const dqAddSprint = (b) => dq("post", "/sprints", b);
export const dqSprintAct = (id, act) => dq("post", `/sprints/${id}/${act}`, {});
export const dqReleases = (projectId) => dqGet("/releases", { projectId });
export const dqAddRelease = (b) => dq("post", "/releases", b);
export const dqReadiness = (id) => dq("get", `/releases/${id}/readiness`);
export const dqShip = (id, b) => dq("post", `/releases/${id}/ship`, b || {});
export const dqEnvs = () => dq("get", "/environments");
export const dqAddEnv = (b) => dq("post", "/environments", b);
export const dqData = () => dq("get", "/test-data");
export const dqAddData = (b) => dq("post", "/test-data", b);
export const dqCases = (projectId) => dqGet("/cases", { projectId });
export const dqSaveCase = (id, b) => (id ? dq("put", `/cases/${id}`, b) : dq("post", "/cases", b));
export const dqRuns = (projectId) => dqGet("/runs", { projectId });
export const dqStartRun = (b) => dq("post", "/runs", b);
export const dqResult = (id, caseId, b) => dq("post", `/runs/${id}/results/${caseId}`, b);
export const dqFinishRun = (id) => dq("post", `/runs/${id}/finish`, {});
export const dqTrace = (projectId) => dqGet("/traceability", { projectId });
export const dqBuilds = (projectId) => dqGet("/builds", { projectId });
export const dqAddBuild = (b) => dq("post", "/builds", b);
export const dqDeploys = (projectId) => dqGet("/deployments", { projectId });
export const dqAddDeploy = (b) => dq("post", "/deployments", b);
export const dqIncidents = () => dq("get", "/incidents");
export const dqAddIncident = (b) => dq("post", "/incidents", b);
export const dqIncidentAct = (id, act, b) => dq("post", `/incidents/${id}/${act}`, b || {});
export const dqMetrics = (projectId) => dqGet("/metrics", { projectId });

// ───────────── Customer subscriptions ─────────────
const sb = (m, u, b) => client[m](`/subscriptions${u}`, b).then(unwrap);
export const sbMe = () => sb("get", "/me");
export const sbPlans = () => sb("get", "/plans");
export const sbSavePlan = (id, b) => (id ? sb("put", `/plans/${id}`, b) : sb("post", "/plans", b));
export const sbCoupons = () => sb("get", "/coupons");
export const sbAddCoupon = (b) => sb("post", "/coupons", b);
export const sbDunningConfig = (retryDays) => sb("put", "/dunning-config", { retryDays });
export const sbSubs = (status) => client.get("/subscriptions/subscriptions", { params: status ? { status } : {} }).then(unwrap);
export const sbCreate = (b) => sb("post", "/subscriptions", b);
export const sbAct = (id, act, b) => sb("post", `/subscriptions/${id}/${act}`, b || {});
export const sbRunBilling = (asOf) => client.post("/subscriptions/run-billing", null, { params: asOf ? { asOf } : {} }).then(unwrap);
export const sbInvoices = (status) => client.get("/subscriptions/invoices", { params: status ? { status } : {} }).then(unwrap);
export const sbInvoiceAct = (id, act, b) => sb("post", `/invoices/${id}/${act}`, b || {});
export const sbDunning = (apply) => (apply ? client.post("/subscriptions/dunning/apply").then(unwrap) : sb("get", "/dunning"));
export const sbRevenue = () => sb("get", "/revenue");
export const sbReport = () => sb("get", "/report");

// ───────────── Low-code apps ─────────────
const lc = (m, u, b) => client[m](`/lowcode${u}`, b).then(unwrap);
export const lcMe = () => lc("get", "/me");
export const lcApps = () => lc("get", "/apps");
export const lcCreate = (b) => lc("post", "/apps", b);
export const lcImport = (b) => lc("post", "/apps/import", b);
export const lcApp = (id) => lc("get", `/apps/${id}`);
export const lcSaveDraft = (id, definition) => lc("put", `/apps/${id}/draft`, { definition });
export const lcDefinition = (id, env) => client.get(`/lowcode/apps/${id}/definition`, { params: { env } }).then(unwrap);
export const lcExport = (id, which) => client.get(`/lowcode/apps/${id}/export`, { params: { which } }).then(unwrap);
export const lcPublish = (id, act) => lc("post", `/apps/${id}/${act}`, {});
export const lcVersions = (id) => lc("get", `/apps/${id}/versions`);
export const lcVersionAct = (id, act, v) => lc("post", `/apps/${id}/${act}/${v}`, {});
export const lcRecords = (id, object, params) => client.get(`/lowcode/apps/${id}/records/${object}`, { params }).then(unwrap);
export const lcAddRecord = (id, object, env, b) => client.post(`/lowcode/apps/${id}/records/${object}`, b, { params: { env } }).then(unwrap);
export const lcEditRecord = (id, rid, env, b) => client.put(`/lowcode/apps/${id}/record/${rid}`, b, { params: { env } }).then(unwrap);
export const lcDelRecord = (id, rid, env) => client.delete(`/lowcode/apps/${id}/record/${rid}`, { params: { env } }).then(unwrap);
export const lcApproval = (id, rid, env, action, note) => client.post(`/lowcode/apps/${id}/record/${rid}/${action}`, { note }, { params: { env } }).then(unwrap);
export const lcDashboard = (id, name, env) => client.get(`/lowcode/apps/${id}/dashboards/${encodeURIComponent(name)}`, { params: { env } }).then(unwrap);
export const lcNotifications = () => lc("get", "/notifications");
export const lcTry = (expr, values) => lc("post", "/try-expression", { expr, values });
export const lcPreviewFormula = (id, body) => lc("post", `/apps/${id}/preview-formula`, body);

// ───────────── Security and governance ─────────────
const sg = (m, u, b) => client[m](`/secgov${u}`, b).then(unwrap);
export const sgMe = () => sg("get", "/me");
export const sgList = (what) => sg("get", `/${what}`);
export const sgAdd = (what, b) => sg("post", `/${what}`, b);
export const sgPut = (what, id, b) => sg("put", `/${what}/${id}`, b);
export const sgAct = (what, id, act, b) => sg("post", `/${what}/${id}/${act}`, b || {});
export const sgDelete = (what, id) => client.delete(`/secgov/${what}/${id}`).then(unwrap);
export const sgReviewItem = (id, index, decision, note) => sg("post", `/reviews/${id}/items/${index}`, { decision, note });
export const sgReviewActioned = (id, index) => sg("post", `/reviews/${id}/items/${index}/actioned`);
export const sgPending = (id) => sg("get", `/policies/${id}/pending`);
export const sgPrivacyDays = (days) => sg("put", "/privacy-days", { days });
export const sgBackups = (days) => client.get("/secgov/backups", { params: { restoreTestEveryDays: days } }).then(unwrap);
export const sgControl = (id, b) => sg("post", `/frameworks/${id}/controls`, b);
export const sgEvidence = (id, code, b) => sg("post", `/frameworks/${id}/controls/${encodeURIComponent(code)}/evidence`, b);
export const sgSeal = () => sg("post", "/audit/seal");
export const sgVerify = () => sg("get", "/audit/verify");
export const sgLatestSeal = () => sg("get", "/audit/latest-seal");
export const sgAudit = (module) => client.get("/secgov/audit", { params: module ? { module } : {} }).then(unwrap);

// ───────────── Setup guide and command centre ─────────────
const cc = (m, u, b) => client[m](`/command${u}`, b).then(unwrap);
export const ccMe = () => cc("get", "/me");
export const ccRecommend = (b) => cc("post", "/setup/recommend", b);
export const ccApply = (b) => cc("post", "/setup/apply", b);
export const ccUndo = (id) => cc("post", `/setup/${id}/undo`, {});
export const ccSetups = () => cc("get", "/setup");
export const ccAttention = () => cc("get", "/attention");
export const ccHealth = () => cc("get", "/health");
export const ccBriefing = () => cc("get", "/briefing");
export const ccDecisions = (q) => client.get("/command/decisions", { params: q ? { q } : {} }).then(unwrap);
export const ccAddDecision = (b) => cc("post", "/decisions", b);
export const ccFeedback = () => cc("get", "/feedback");
export const ccAddFeedback = (b) => cc("post", "/feedback", b);
export const ccTriage = (id, status, reply) => cc("post", `/feedback/${id}/triage`, { status, reply });
export const ccTimeline = (type, id) => client.get("/command/timeline", { params: { type, id } }).then(unwrap);
export const ccActivity = () => cc("get", "/activity");
export const ccExplain = (term) => client.get("/command/explain", { params: term ? { term } : {} }).then(unwrap);
export const ccNotBuilt = () => cc("get", "/not-built");
export const ccAskSettings = () => cc("get", "/ask/settings");
export const ccSaveAskSettings = (b) => cc("put", "/ask/settings", b);
export const ccAsk = (question) => cc("post", "/ask", { question });
export const ccFollowups = () => cc("get", "/followups");
export const ccRefreshFollowups = () => cc("post", "/followups/refresh", {});
export const ccFollowupAction = (id, action, days) => cc("post", `/followups/${id}/${action}`, days ? { days } : {});
export const ccDiagnostics = () => cc("get", "/diagnostics");
export const ccRemediate = (code, status, note) => cc("post", `/diagnostics/${code}`, { status, note });

// ───────────── Business workflows ─────────────
const fl = (m, u, b) => client[m](`/flows${u}`, b).then(unwrap);
export const flMe = () => fl("get", "/me");
export const flDefs = () => fl("get", "/definitions");
export const flLimits = () => fl("get", "/limits");
export const flList = (type, status) => client.get("/flows/instances", { params: { ...(type ? { type } : {}), ...(status ? { status } : {}) } }).then(unwrap);
export const flStart = (b) => fl("post", "/instances", b);
export const flGet = (id) => fl("get", `/instances/${encodeURIComponent(id)}`);
export const flStep = (id, index, b) => fl("post", `/instances/${encodeURIComponent(id)}/steps/${index}`, b || {});
export const flRecords = (kind, q) => client.get("/flows/records", { params: { kind, ...(q ? { q } : {}) } }).then(unwrap);
export const flSetRefs = (id, b) => fl("put", `/instances/${encodeURIComponent(id)}/refs`, b);
export const flChecks = (id) => fl("get", `/instances/${encodeURIComponent(id)}/checks`);
export const flSync = (id) => fl("post", `/instances/${encodeURIComponent(id)}/sync`, {});
export const flCancel = (id, reason) => fl("post", `/instances/${encodeURIComponent(id)}/cancel`, { reason });
export const flOrderToDelivery = (orderId, b) => fl("post", `/bridges/order-to-delivery/${orderId}`, b);
export const flIncidentToBug = (incidentId, projectId) => fl("post", `/bridges/incident-to-bug/${incidentId}`, { projectId });
export const flBridges = () => fl("get", "/bridges");

// ───────────── Regional settings and translations ─────────────
const px = (m, u, b) => client[m](`/prefs${u}`, b).then(unwrap);
export const pxMe = () => px("get", "/me");
export const pxSettings = () => px("get", "/settings");
export const pxSave = (b) => px("put", "/settings", b);
export const pxBundle = (lang) => px("get", `/translations/${lang}`);
export const pxSetText = (lang, key, value) => px("put", `/translations/${lang}`, { key, value });
export const pxClearText = (lang, key) => px("delete", `/translations/${lang}/${encodeURIComponent(key)}`);

// ───────────── Integration hub ─────────────
const hb = (m, u, b) => client[m](`/hub${u}`, b).then(unwrap);
export const hbMe = () => hb("get", "/me");
export const hbProviders = () => hb("get", "/providers");
export const hbGuide = (key) => hb("get", `/providers/${key}/guide`);
export const hbConfigure = (key, b) => hb("put", `/providers/${key}`, b);
export const hbTest = (key) => hb("post", `/providers/${key}/test`, {});
export const hbDisconnect = (key) => hb("post", `/providers/${key}/disconnect`, {});
export const hbLogs = (provider) => client.get("/hub/logs", { params: provider ? { provider } : {} }).then(unwrap);

// ───────────── Platform owner console ─────────────
const pf = (m, u, b) => client[m](`/platform${u}`, b).then(unwrap);
export const pfMe = () => pf("get", "/me");
export const pfNotices = () => pf("get", "/notices");
export const pfTenants = (q) => client.get("/platform/tenants", { params: q ? { q } : {} }).then(unwrap);
export const pfStatus = (id, status, reason) => pf("post", `/tenants/${encodeURIComponent(id)}/status`, { status, reason });
export const pfAssign = (id, b) => pf("post", `/tenants/${encodeURIComponent(id)}/plan`, b);
export const pfDeletionRequest = (id, reason) => pf("post", `/tenants/${encodeURIComponent(id)}/deletion-request`, { reason });
export const pfDeletions = () => pf("get", "/deletions");
export const pfDeletionAct = (id, act) => pf("post", `/deletions/${id}/${act}`, {});
export const pfDeletionPreview = (id) => pf("get", `/deletions/${id}/preview`);
export const pfDeletionExecute = (id, confirm) => pf("post", `/deletions/${id}/execute`, { confirm });
export const pfRollouts = () => pf("get", "/rollouts");
export const pfSetRollout = (module, percent) => pf("post", "/rollouts", { module, percent });
export const workspaceExportPreview = () => client.get("/workspace-data/export/preview").then(unwrap);
export const workspaceExportDownload = () => client.get("/workspace-data/export", { responseType: "blob" });
export const pfPlans = () => pf("get", "/plans");
export const pfSavePlan = (b) => pf("post", "/plans", b);
export const pfCoupons = () => pf("get", "/coupons");
export const pfSaveCoupon = (b) => pf("post", "/coupons", b);
export const pfMetrics = () => pf("get", "/metrics");
export const pfAddNotice = (b) => pf("post", "/notices", b);
export const pfEndNotice = (id) => pf("post", `/notices/${id}/end`, {});
export const pfAudit = () => pf("get", "/audit");
export const pfOwners = () => pf("get", "/owners");
export const pfAddOwner = (email) => pf("post", "/owners", { email });
export const pfRemoveOwner = (email) => client.delete(`/platform/owners`, { params: { email } });
export const pfHealth = () => pf("get", "/health");
export const pfPerformance = () => pf("get", "/performance");
export const pfBenchmark = () => pf("post", "/benchmark", {});
export const pfLimits = () => pf("get", "/limits");
export const invPostingAccounts = () => client.get("/inventory/posting/accounts").then(unwrap);
export const invSavePostingAccounts = (body) => client.put("/inventory/posting/accounts", body).then(unwrap);
export const invPostingHistory = () => client.get("/inventory/posting").then(unwrap);
export const invStockAccounts = () => client.get("/inventory/posting/stock-accounts").then(unwrap);
export const invSaveStockAccounts = (body) => client.put("/inventory/posting/stock-accounts", body).then(unwrap);
export const invReverseMonth = (body) => client.post("/inventory/posting/reverse", body).then(unwrap);
export const invPostMonth = (month) => client.post("/inventory/posting/run", { month }).then(unwrap);

// Time policy, rates, costing, capacity planning and focus sessions
export const tpPolicy = () => client.get("/timeplan/policy").then(unwrap);
export const tpSavePolicy = (b) => client.put("/timeplan/policy", b).then(unwrap);
export const tpRates = () => client.get("/timeplan/rates").then(unwrap);
export const tpSaveRate = (email, b) => client.put(`/timeplan/rates/${encodeURIComponent(email)}`, b).then(unwrap);
export const tpCosting = () => client.get("/timeplan/costing").then(unwrap);
export const tpSaveBudget = (projectId, b) => client.put(`/timeplan/budgets/${encodeURIComponent(projectId)}`, b).then(unwrap);
export const tpOvertime = (week) => client.get("/timeplan/overtime", { params: week ? { week } : {} }).then(unwrap);
export const tpMonth = (month, email) => client.get("/timeplan/month", { params: { month, ...(email ? { email } : {}) } }).then(unwrap);
export const tpAllocations = () => client.get("/timeplan/allocations").then(unwrap);
export const tpAddAllocation = (b) => client.post("/timeplan/allocations", b).then(unwrap);
export const tpDeleteAllocation = (id) => client.delete(`/timeplan/allocations/${id}`).then(unwrap);
export const tpForecast = (from, weeks) => client.get("/timeplan/forecast", { params: { ...(from ? { from } : {}), weeks } }).then(unwrap);
export const tpBalance = (from, weeks) => client.get("/timeplan/balance", { params: { ...(from ? { from } : {}), weeks } }).then(unwrap);
export const tpFocus = () => client.get("/timeplan/focus").then(unwrap);
export const tpStartFocus = (b) => client.post("/timeplan/focus", b).then(unwrap);
export const tpStopFocus = (id, b) => client.post(`/timeplan/focus/${id}/stop`, b || {}).then(unwrap);
export const tpFocusGoal = (dailyGoalMin) => client.put("/timeplan/focus-goal", { dailyGoalMin }).then(unwrap);
export const tpTrends = (weeks, email) => client.get("/timeplan/trends", { params: { weeks, ...(email ? { email } : {}) } }).then(unwrap);
export const tpDayPlan = (date) => client.get("/timeplan/day-plan", { params: date ? { date } : {} }).then(unwrap);
export const tpSaveDayPlan = (date, items) => client.put("/timeplan/day-plan", { items }, { params: { date } }).then(unwrap);
export const tpEntries = (from, to, email) => client.get("/timeplan/entries", { params: { from, to, ...(email ? { email } : {}) } }).then(unwrap);
export const tpCorrect = (taskId, logId, b) => client.put(`/timeplan/tasks/${taskId}/logs/${logId}`, b).then(unwrap);
export const tpEditAllocation = (id, b) => client.put(`/timeplan/allocations/${id}`, b).then(unwrap);

export const getRequisitions = () => client.get("/procurement/requisitions").then(unwrap);
export const createRequisition = (body) => client.post("/procurement/requisitions", body).then(unwrap);
export const requisitionAction = (id, action, body) => client.post(`/procurement/requisitions/${encodeURIComponent(id)}/${action}`, body || {}).then(unwrap);
export const getRfqs = () => client.get("/procurement/rfqs").then(unwrap);
export const createRfq = (body) => client.post("/procurement/rfqs", body).then(unwrap);
export const recordRfqQuote = (id, body) => client.post(`/procurement/rfqs/${encodeURIComponent(id)}/quotes`, body).then(unwrap);
export const getRfqComparison = (id) => client.get(`/procurement/rfqs/${encodeURIComponent(id)}/comparison`).then(unwrap);
export const awardRfq = (id, body) => client.post(`/procurement/rfqs/${encodeURIComponent(id)}/award`, body).then(unwrap);

// Valuation method, scan/pick/pack/dispatch, receipt journals (INV-001)
export const getInvValuation = () => client.get("/inventory/valuation").then(unwrap);
export const proposeInvMethod = (body) => client.post("/inventory/valuation/changes", body).then(unwrap);
export const invMethodAction = (id, action) => client.post(`/inventory/valuation/changes/${id}/${action}`).then(unwrap);
export const invScan = (code, warehouseId) => client.get("/inventory/scan", { params: { code, ...(warehouseId ? { warehouseId } : {}) } }).then(unwrap);
export const getInvPicks = (status) => client.get("/inventory/picks", { params: status ? { status } : {} }).then(unwrap);
export const createInvPick = (body) => client.post("/inventory/picks", body).then(unwrap);
export const invPickAction = (id, action, body) => client.post(`/inventory/picks/${id}/${action}`, body || {}).then(unwrap);
export const getReceiptJournals = () => client.get("/inventory/posting/receipt-journals").then(unwrap);
export const setReceiptJournal = (enabled) => client.put("/inventory/posting/receipt-journal", { enabled }).then(unwrap);
export const retryReceiptJournal = (group) => client.post(`/inventory/posting/receipt-journals/${encodeURIComponent(group)}/retry`).then(unwrap);

// Procurement budgets and the supplier portal (buyer side)
export const getPrcBudgets = () => client.get("/procurement/budgets").then(unwrap);
export const addPrcBudget = (body) => client.post("/procurement/budgets", body).then(unwrap);
export const voidPrcBudget = (id) => client.post(`/procurement/budgets/${encodeURIComponent(id)}/void`, {}).then(unwrap);
export const getPrcBudgetLedger = (params) => client.get("/procurement/budgets/ledger", { params }).then(unwrap);
export const getPrcBudgetSettings = () => client.get("/procurement/budgets/settings").then(unwrap);
export const savePrcBudgetSettings = (body) => client.put("/procurement/budgets/settings", body).then(unwrap);
export const closeOrderShort = (id, reason) => client.post(`/procurement/orders/${encodeURIComponent(id)}/close-short`, { reason }).then(unwrap);
export const invitePortalUser = (supplierId, email) => client.post(`/procurement/suppliers/${encodeURIComponent(supplierId)}/portal/invite`, { email }).then(unwrap);
export const getPortalUsers = (supplierId) => client.get(`/procurement/suppliers/${encodeURIComponent(supplierId)}/portal/users`).then(unwrap);
export const disablePortalUser = (supplierId, userId) => client.post(`/procurement/suppliers/${encodeURIComponent(supplierId)}/portal/users/${encodeURIComponent(userId)}/disable`, {}).then(unwrap);
export const getPortalSettings = () => client.get("/procurement/portal-settings").then(unwrap);
export const savePortalSettings = (body) => client.put("/procurement/portal-settings", body).then(unwrap);

// Manufacturing: operators (badge + PIN), subcontract materials, rate snapshots
export const mfOperators = () => mf("get", "/operators");
export const mfAddOperator = (b) => mf("post", "/operators", b);
export const mfOperatorAct = (id, act) => mf("post", `/operators/${encodeURIComponent(id)}/${act}`, {});
export const mfOperatorSettings = () => mf("get", "/operator-settings");
export const mfSaveOperatorSettings = (b) => client.put("/manufacturing/operator-settings", b).then(unwrap);
export const mfSetPin = (b) => mf("post", "/terminal/operator-pin", b);
export const mfOperatorSignIn = (b) => mf("post", "/terminal/operator-session", b);
export const mfOperatorSignOut = (session) => client.post("/manufacturing/terminal/operator-session/end", {}, { headers: { "X-Operator-Session": session } }).then(unwrap);
export const mfSubMaterial = (id, seq, type, b) => mf("post", `/orders/${encodeURIComponent(id)}/operations/${seq}/materials/${type}`, b);
export const mfReconciliation = (id, seq) => mf("get", `/orders/${encodeURIComponent(id)}/operations/${seq}/reconciliation`);
export const mfRateSnapshots = () => mf("get", "/rate-snapshots");
export const mfReleaseRates = (b) => mf("post", "/rate-snapshots", b);
export const mfApplyRates = (id) => mf("post", `/rate-snapshots/${encodeURIComponent(id)}/apply`, {});
export const tpUnassigned = (projectId) => client.get("/timeplan/unassigned", { params: projectId ? { projectId } : {} }).then(unwrap);
export const tpUnassignedReport = () => client.get("/timeplan/unassigned/report").then(unwrap);
export const tpAttributionHistory = () => client.get("/timeplan/unassigned/history").then(unwrap);
export const tpPreviewMapping = (b) => client.post("/timeplan/unassigned/preview", b).then(unwrap);
export const tpApplyMapping = (b) => client.post("/timeplan/unassigned/apply", b).then(unwrap);
export const tpUndoMapping = (batch, b) => client.post(`/timeplan/unassigned/undo/${encodeURIComponent(batch)}`, b).then(unwrap);

// AI governance controls (kill switch, paid fallback, cache, prompt library, evaluation sets)
export const setAiKillSwitch = (body) => client.post("/ai-governance/kill-switch", body).then(unwrap);
export const setAiPaidFallback = (body) => client.post("/ai-governance/routing/paid-fallback", body).then(unwrap);
export const getAiCache = () => client.get("/ai-governance/cache").then(unwrap);
export const clearAiCache = () => client.delete("/ai-governance/cache").then(unwrap);
export const getAiPrompts = () => client.get("/ai-governance/prompts").then(unwrap);
export const createAiPrompt = (b) => client.post("/ai-governance/prompts", b).then(unwrap);
export const addAiPromptVersion = (id, b) => client.post(`/ai-governance/prompts/${id}/versions`, b).then(unwrap);
export const approveAiPromptVersion = (id, n) => client.post(`/ai-governance/prompts/${id}/versions/${n}/approve`).then(unwrap);
export const deactivateAiPrompt = (id) => client.post(`/ai-governance/prompts/${id}/deactivate`).then(unwrap);
export const deleteAiPrompt = (id) => client.delete(`/ai-governance/prompts/${id}`);
export const getAiEvalSets = () => client.get("/ai-governance/eval-sets").then(unwrap);
export const createAiEvalSet = (b) => client.post("/ai-governance/eval-sets", b).then(unwrap);
export const deleteAiEvalSet = (id) => client.delete(`/ai-governance/eval-sets/${id}`);
export const runAiEvalSet = (id, b) => client.post(`/ai-governance/eval-sets/${id}/run`, b || {}).then(unwrap);
export const getAiEvalRuns = (id) => client.get(`/ai-governance/eval-sets/${id}/runs`).then(unwrap);
