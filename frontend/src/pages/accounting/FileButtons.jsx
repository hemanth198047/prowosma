import { useState } from "react";
import { downloadReportFile } from "../../api/accounting";

/** Downloads the report that is on screen as an Excel workbook or a PDF, built on the server from the same report (same dates, same access). */
export default function FileButtons({ report, params }) {
  const [busy, setBusy] = useState(""); const [error, setError] = useState("");
  async function go(format) {
    setBusy(format); setError("");
    try { await downloadReportFile(report, format, params); }
    catch (e) { setError(e?.response?.status === 409 ? "Set up the report first (see Setup)." : "Couldn't build the file."); }
    finally { setBusy(""); }
  }
  return (
    <>
      <button className="btn" type="button" disabled={!!busy} onClick={() => go("xlsx")}>Download Excel</button>{" "}
      <button className="btn" type="button" disabled={!!busy} onClick={() => go("pdf")}>Download PDF</button>
      {error && <span role="alert" className="crm-error"> {error}</span>}
    </>
  );
}
