/**
 * A list of RECORDS from the server can contain a `null` entry (a record removed while the list was being built, an older export, a proxy that
 * rewrote the body). Almost every page does `list.map((x) => x.id)`, so one `null` blanked the whole page. Such entries are dropped once, here.
 *
 * Only lists of records are touched: an array that holds at least one plain object and nothing but plain objects and nulls. Arrays where the
 * position means something (a table row `["Jan", null, 300]`, a chart series `[5, null, 7]`, a tag list) keep every entry, because removing one
 * would shift the columns or misalign a series, and a page that saved the list back would write the shift into the database.
 * The data is changed in place and returned; depth is limited so a strange body can't make this run away.
 */
const isPlain = (v) => v !== null && typeof v === "object" && !Array.isArray(v) && Object.getPrototypeOf(v) === Object.prototype;

export function stripNullItems(data, depth = 0) {
  if (!data || typeof data !== "object" || depth > 8) return data;
  if (Array.isArray(data)) {
    const isRecordList = data.some(isPlain) && data.every((x) => x === null || x === undefined || isPlain(x));
    if (isRecordList) {
      let w = 0;
      for (let i = 0; i < data.length; i += 1) { if (data[i] == null) continue; data[w] = data[i]; w += 1; }
      data.length = w;
    }
    for (const item of data) if (item && typeof item === "object") stripNullItems(item, depth + 1);
    return data;
  }
  if (Object.getPrototypeOf(data) !== Object.prototype) return data;       // a Blob, a File, a Date...: not JSON data
  for (const k of Object.keys(data)) { const v = data[k]; if (v && typeof v === "object") stripNullItems(v, depth + 1); }
  return data;
}
