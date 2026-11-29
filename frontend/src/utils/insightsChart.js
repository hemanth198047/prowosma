import { bucketLabel } from "./insights";

/** Rows with a `bucket` date get a readable label. */
export const withLabels = (rows, kind) => (rows || []).map((r) => ({ ...r, label: bucketLabel(r.bucket, kind) }));

export const sum = (rows, key) => (rows || []).reduce((a, r) => a + (r[key] || 0), 0);
