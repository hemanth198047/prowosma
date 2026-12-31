import client from "./client";

const unwrap = (r) => r.data;
const B = "/hr/recruiting";

export const getRequisitions = () => client.get(`${B}/requisitions`).then(unwrap);
export const addRequisition = (body) => client.post(`${B}/requisitions`, body).then(unwrap);
export const requisitionAction = (id, action, note) => client.post(`${B}/requisitions/${id}/${action}`, { note }).then(unwrap);
export const getJobs = () => client.get(`${B}/jobs`).then(unwrap);
export const openJob = (body) => client.post(`${B}/jobs`, body).then(unwrap);
export const closeJob = (id) => client.post(`${B}/jobs/${id}/close`).then(unwrap);
export const getCandidates = (q, talentPool) => client.get(`${B}/candidates`, { params: { ...(q ? { q } : {}), talentPool: !!talentPool } }).then(unwrap);
export const addCandidate = (body) => client.post(`${B}/candidates`, body).then(unwrap);
export const editCandidate = (id, body) => client.put(`${B}/candidates/${id}`, body).then(unwrap);
export const getApplications = (jobId, stage) => client.get(`${B}/applications`, { params: { ...(jobId ? { jobId } : {}), ...(stage ? { stage } : {}) } }).then(unwrap);
export const applyToJob = (body) => client.post(`${B}/applications`, body).then(unwrap);
export const moveApplication = (id, body) => client.post(`${B}/applications/${id}/stage`, body).then(unwrap);
export const scheduleInterview = (id, body) => client.post(`${B}/applications/${id}/interviews`, body).then(unwrap);
export const prepareOffer = (id, body) => client.post(`${B}/applications/${id}/offers`, body).then(unwrap);
export const getInterviews = (applicationId) => client.get(`${B}/interviews`, { params: applicationId ? { applicationId } : {} }).then(unwrap);
export const cancelInterview = (id) => client.post(`${B}/interviews/${id}/cancel`).then(unwrap);
export const getScorecards = (id) => client.get(`${B}/interviews/${id}/scorecards`).then(unwrap);
export const submitScorecard = (id, body) => client.post(`${B}/interviews/${id}/scorecards`, body).then(unwrap);
export const getOffers = () => client.get(`${B}/offers`).then(unwrap);
export const offerAction = (id, action, note) => client.post(`${B}/offers/${id}/${action}`, { note }).then(unwrap);
export const convertOffer = (id, body) => client.post(`${B}/offers/${id}/convert`, body || {}).then(unwrap);
export const getRecruitingAnalytics = () => client.get(`${B}/analytics`).then(unwrap);

// Careers page and cost of hiring
export const getCareerSite = () => client.get(`${B}/career-site`).then(unwrap);
export const saveCareerSite = (body) => client.put(`${B}/career-site`, body).then(unwrap);
export const getHiringCosts = () => client.get(`${B}/costs`).then(unwrap);
export const addHiringCost = (body) => client.post(`${B}/costs`, body).then(unwrap);
export const deleteHiringCost = (id) => client.delete(`${B}/costs/${id}`).then(unwrap);
// Public (no sign-in): the key in the path is the only credential.
export const getPublicJobs = (key) => client.get(`/public/careers/${encodeURIComponent(key)}`).then(unwrap);
export const applyPublic = (key, jobId, body) => client.post(`/public/careers/${encodeURIComponent(key)}/jobs/${encodeURIComponent(jobId)}/apply`, body).then(unwrap);

// Resumes, acknowledgement e-mails and background checks
export const getAcknowledgements = () => client.get(`${B}/acknowledgements`).then(unwrap);
export const uploadPublicResume = (key, file) => { const fd = new FormData(); fd.append("file", file); return client.post(`/public/careers/${encodeURIComponent(key)}/resume`, fd).then(unwrap); };
export const uploadResume = (candidateId, file) => { const fd = new FormData(); fd.append("file", file); return client.post(`${B}/candidates/${candidateId}/resumes`, fd).then(unwrap); };
export const getResumes = (candidateId) => client.get(`${B}/candidates/${candidateId}/resumes`).then(unwrap);
export const verifyResume = (id, body) => client.post(`${B}/resumes/${id}/verify`, body).then(unwrap);
export const openResume = async (id, name) => { const r = await client.get(`${B}/resumes/${id}/file`, { responseType: "blob" }); const url = URL.createObjectURL(r.data); const a = document.createElement("a"); a.href = url; a.download = name || "resume"; document.body.appendChild(a); a.click(); a.remove(); URL.revokeObjectURL(url); };
export const getCheckProviders = () => client.get(`${B}/check-providers`).then(unwrap);
export const addCheckProvider = (body) => client.post(`${B}/check-providers`, body).then(unwrap);
export const approveCheckProvider = (id, body) => client.post(`${B}/check-providers/${id}/approve-commitment`, body).then(unwrap);
export const deactivateCheckProvider = (id) => client.post(`${B}/check-providers/${id}/deactivate`).then(unwrap);
export const getChecks = (applicationId) => client.get(`${B}/applications/${applicationId}/checks`).then(unwrap);
export const recordCheckConsent = (applicationId, body) => client.post(`${B}/applications/${applicationId}/check-consents`, body).then(unwrap);
export const withdrawCheckConsent = (id, body) => client.post(`${B}/check-consents/${id}/withdraw`, body).then(unwrap);
export const requestCheck = (applicationId, body) => client.post(`${B}/applications/${applicationId}/checks`, body).then(unwrap);
export const recordCheckResult = (id, body) => client.post(`${B}/checks/${id}/result`, body).then(unwrap);
export const reviewCheck = (id, body) => client.post(`${B}/checks/${id}/review`, body).then(unwrap);
