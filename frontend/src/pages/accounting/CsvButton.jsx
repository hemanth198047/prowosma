import { downloadCsv } from "./csv";

/** Downloads what is on screen as a CSV file. `rows` is a function so the file is built only when it is clicked. */
export default function CsvButton({ filename, rows }) {
  return <button className="btn" type="button" onClick={() => downloadCsv(filename, rows())}>Download CSV</button>;
}
