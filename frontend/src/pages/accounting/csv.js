// CSV export for reports. Text cells that a spreadsheet could read as a formula (= + - @, tab, carriage return) get a leading apostrophe, so a
// vendor or account named "=HYPERLINK(...)" can't run anything when the file is opened. Numbers are passed with N() and written untouched.
export const N = (v) => ({ n: String(v ?? "") });

const NUMERIC = /^-?\d+(\.\d+)?$/;

export function csvCell(v) {
  if (v && typeof v === "object" && "n" in v) {
    const s = v.n.trim();
    if (NUMERIC.test(s)) return s;
    return csvCell(s);
  }
  let s = v === null || v === undefined ? "" : String(v);
  if (/^[=+\-@\t\r]/.test(s)) s = "'" + s;
  return /[",\r\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
}

export function toCsv(rows) {
  return rows.map((r) => r.map(csvCell).join(",")).join("\r\n") + "\r\n";
}

export function downloadCsv(filename, rows) {
  const blob = new Blob(["\ufeff" + toCsv(rows)], { type: "text/csv;charset=utf-8" });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url; a.download = filename; document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
