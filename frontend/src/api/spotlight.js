import client from "./client";

export const getSpotlightSummary = () => client.get("/spotlight/summary");
export const getSpotlightFeed = (params) => client.get("/spotlight/feed", { params });
export const getSpotlightStar = (month) => client.get("/spotlight/star", { params: month ? { month } : {} });
export const getSpotlightPeople = () => client.get("/spotlight/people");
export const giveKudos = (body) => client.post("/spotlight/kudos", body);
export const deleteKudos = (id) => client.delete(`/spotlight/kudos/${id}`);
export const reactToKudos = (id, emoji) => client.post(`/spotlight/kudos/${id}/react`, { emoji });
export const getSpotlightSettings = () => client.get("/spotlight/settings");
export const setSpotlightEnabled = (value) => client.put("/spotlight/settings", { value });
export const setSpotlightOptOut = (value) => client.put("/spotlight/me/opt-out", { value });
export const getContributions = (params) => client.get("/spotlight/contributions", { params });
export const polishKudos = (draft, value) => client.post("/spotlight/polish", { draft, value: value || undefined });
