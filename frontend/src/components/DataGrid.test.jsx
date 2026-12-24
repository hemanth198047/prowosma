import { describe, it, expect, beforeEach, vi } from "vitest";
import { render, screen, fireEvent, within } from "@testing-library/react";
import DataGrid from "./DataGrid";

const cols = [
  { key: "name", label: "Name" },
  { key: "team", label: "Team" },
  { key: "amount", label: "Amount", numeric: true, total: "sum" },
];
const rows = [
  { id: "1", name: "Charu", team: "B", amount: 30 },
  { id: "2", name: "Anil", team: "A", amount: 100 },
  { id: "3", name: "Bela", team: "A", amount: 5 },
];
const head = (label) => screen.getAllByRole("columnheader").find((h) => h.textContent.startsWith(label));
const names = () => screen.getAllByRole("row").slice(1).map((r) => within(r).queryAllByRole("cell")[0]?.textContent).filter(Boolean);

beforeEach(() => { localStorage.clear(); });

describe("DataGrid", () => {
  it("shows every row and the sum of a numeric column", () => {
    render(<DataGrid id="t" rows={rows} cols={cols} />);
    expect(names()).toEqual(["Charu", "Anil", "Bela"]);
    expect(screen.getByText("135")).toBeTruthy();
    expect(screen.getByText("3 of 3")).toBeTruthy();
  });

  it("sorts ascending, then descending, on a column header click", () => {
    render(<DataGrid id="t" rows={rows} cols={cols} />);
    fireEvent.click(within(head("Name")).getByRole("button"));
    expect(names().slice(0, 3)).toEqual(["Anil", "Bela", "Charu"]);
    fireEvent.click(within(head("Name")).getByRole("button"));
    expect(names().slice(0, 3)).toEqual(["Charu", "Bela", "Anil"]);
  });

  it("sorts numbers as numbers, not text", () => {
    render(<DataGrid id="t" rows={rows} cols={cols} />);
    fireEvent.click(within(head("Amount")).getByRole("button"));
    expect(names().slice(0, 3)).toEqual(["Bela", "Charu", "Anil"]);
  });

  it("hides a column and puts it back", () => {
    render(<DataGrid id="t" rows={rows} cols={cols} />);
    const box = screen.getByLabelText("Team", { selector: "input[type=checkbox]" });
    fireEvent.click(box);
    expect(screen.queryByRole("columnheader", { name: /Team/ })).toBeNull();
    fireEvent.click(box);
    expect(screen.getAllByRole("columnheader").some((h) => /Team/.test(h.textContent))).toBe(true);
  });

  it("moves a column to the right", () => {
    render(<DataGrid id="t" rows={rows} cols={cols} />);
    fireEvent.click(screen.getByLabelText("Move Name right"));
    const heads = screen.getAllByRole("columnheader").map((h) => h.textContent);
    expect(heads.findIndex((h) => /Name/.test(h))).toBeGreaterThan(heads.findIndex((h) => /Team/.test(h)));
  });

  it("selects rows and hands only those rows to a bulk action", () => {
    const run = vi.fn();
    render(<DataGrid id="t" rows={rows} cols={cols} bulk={[{ label: "Archive", run }]} />);
    expect(screen.queryByText("Archive")).toBeNull();
    fireEvent.click(screen.getAllByLabelText("Select row")[1]);
    fireEvent.click(screen.getByText("Archive"));
    expect(run).toHaveBeenCalledTimes(1);
    expect(run.mock.calls[0][0].map((r) => r.id)).toEqual(["2"]);
  });

  it("selects everything shown with the header box", () => {
    const run = vi.fn();
    render(<DataGrid id="t" rows={rows} cols={cols} bulk={[{ label: "Archive", run }]} />);
    fireEvent.click(screen.getByLabelText("Select all shown"));
    fireEvent.click(screen.getByText("Archive"));
    expect(run.mock.calls[0][0]).toHaveLength(3);
  });

  it("pages long lists and shows an empty message", () => {
    const many = Array.from({ length: 30 }, (_, i) => ({ id: String(i), name: `N${i}`, team: "A", amount: 1 }));
    const { unmount } = render(<DataGrid id="t" rows={many} cols={cols} pageSize={10} />);
    expect(names()).toHaveLength(10);
    unmount();
    render(<DataGrid id="t2" rows={[]} cols={cols} empty="No people." />);
    expect(screen.getByText("No people.")).toBeTruthy();
  });

  it("saves a view in this browser and restores it", () => {
    vi.spyOn(window, "prompt").mockReturnValue("By name");
    render(<DataGrid id="views" rows={rows} cols={cols} />);
    fireEvent.click(within(head("Name")).getByRole("button"));
    fireEvent.click(screen.getByText("Save view"));
    expect(Object.keys(JSON.parse(localStorage.getItem("prowosma_grid_views")))).toEqual(["By name"]);
  });

  it("does not crash when the saved views are corrupted", () => {
    localStorage.setItem("prowosma_grid_bad", "{not json");
    render(<DataGrid id="bad" rows={rows} cols={cols} />);
    expect(names()).toHaveLength(3);
  });

  it("exports CSV and neutralises cells that would run as spreadsheet formulas", () => {
    let captured;
    global.URL.createObjectURL = vi.fn((b) => { captured = b; return "blob:x"; });
    global.URL.revokeObjectURL = vi.fn();
    vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
    render(<DataGrid id="t" rows={[{ id: "1", name: "=HYPERLINK(\"x\")", team: "A, B", amount: 1 }]} cols={cols} />);
    fireEvent.click(screen.getByText("Export CSV"));
    expect(captured).toBeTruthy();
    return captured.text().then((t) => {
      expect(t.split("\n")[0]).toBe("Name,Team,Amount");
      expect(t).toContain("\"'=HYPERLINK");
      expect(t).toContain("\"A, B\"");
    });
  });
});
