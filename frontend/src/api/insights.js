import client from "./client";

/** One section of Reports & Analytics: overview | delivery | workload | goals | people. `params` = the API form of the filters. */
export const getInsights = (section, params) => client.get(`/analytics/insights/${section}`, { params });

/** The tasks behind a number, for the same filters. */
export const getInsightRecords = (params) => client.get("/analytics/insights/records", { params });

export const getUserGroups = () => client.get("/user-groups");
