/**
 * A list from the server can contain a `null` entry (a record that was removed while the list was being built, an older export, a proxy that
 * rewrote the body). Almost every page does `list.map((x) => x.id)`, so one `null` blanked the whole page. Dropping the `null` entries once, here,
 * protects every page, including ones written later. Strings, numbers and objects are left exactly as they are (tags and ids are legitimately plain).
 * The data is changed in place and returned; depth is limited so a strange body can't make this run away.
 */
export function stripNullItems(data, depth = 0) {
  if (!data || typeof data !== "object" || depth > 8) return data;
  if (Array.isArray(data)) {
    let w = 0;
    for (let i = 0; i < data.length; i += 1) {
      const item = data[i];
      if (item === null || item === undefined) continue;
      if (typeof item === "object") stripNullItems(item, depth + 1);
      data[w] = item; w += 1;
    }
    data.length = w;
    return data;
  }
  if (Object.getPrototypeOf(data) !== Object.prototype) return data;       // a Blob, a File, a Date...: not JSON data
  for (const k of Object.keys(data)) { const v = data[k]; if (v && typeof v === "object") stripNullItems(v, depth + 1); }
  return data;
}
