import client from "./client";

export const getOverdueImpact = (params) => client.get("/overdue/impact", { params });
export const explainOverdueImpact = (params) => client.post("/overdue/impact/explain", null, { params });
