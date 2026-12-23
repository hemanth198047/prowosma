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
