import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getPayGrades: vi.fn(), savePayGrade: vi.fn(), getPayStructures: vi.fn(), savePayStructure: vi.fn(), deletePayGrade: vi.fn(), deletePayStructure: vi.fn(), getPlacementRules: vi.fn(), savePlacementRule: vi.fn(), deletePlacementRule: vi.fn(), getHrDepartments: vi.fn(), getHrDesignations: vi.fn() }));
vi.mock("../../api/hr", () => api);
import PayGradesSection from "../../pages/hr/PayGradesSection";

const comps = [{ id: "c1", name: "HRA", calc: "PERCENT_OF_BASIC", active: true }, { id: "c2", name: "Transport", calc: "FIXED", active: true }, { id: "c3", name: "Old", calc: "FIXED", active: false }];
beforeEach(() => {
  vi.clearAllMocks();
  api.getPayGrades.mockResolvedValue([{ id: "g1", name: "G1", minBasic: "20000.00", maxBasic: "40000.00", active: true }]);
  api.getPlacementRules.mockResolvedValue([]); api.getHrDepartments.mockResolvedValue([{ id: "dp1", name: "Sales" }]); api.getHrDesignations.mockResolvedValue([{ id: "d1", title: "Rep" }]);
  api.getPayStructures.mockResolvedValue([{ id: "s1", name: "Engineer", gradeId: "g1", items: [{ componentId: "c1", name: "HRA", amount: null }, { componentId: "c2", name: "Transport", amount: "1000.00" }], timesUsed: 2, active: true }]);
});

describe("Grades and structures", () => {
  it("lists grades and structures with how often a structure was used", async () => {
    render(<PayGradesSection components={comps} />);
    expect(await screen.findByRole("cell", { name: "G1" })).toBeTruthy();
    expect(screen.getByText("HRA, Transport 1000.00")).toBeTruthy();
  });
  it("adds a grade and shows the server's refusal", async () => {
    api.savePayGrade.mockResolvedValueOnce({}).mockRejectedValueOnce({ response: { data: { message: "A grade with that name already exists." } } });
    const changed = vi.fn();
    render(<PayGradesSection components={comps} onChanged={changed} />);
    await screen.findByRole("cell", { name: "G1" });
    const fill = () => { fireEvent.change(screen.getByLabelText("Grade name"), { target: { value: "G2" } }); fireEvent.change(screen.getByLabelText("Lowest basic"), { target: { value: "1" } }); fireEvent.change(screen.getByLabelText("Highest basic"), { target: { value: "2" } }); fireEvent.submit(screen.getByRole("form", { hidden: true, name: "New grade" })); };
    fill();
    await waitFor(() => expect(api.savePayGrade).toHaveBeenCalledWith(null, { name: "G2", minBasic: "1", maxBasic: "2" }));
    expect(await screen.findByText("Grade added.")).toBeTruthy(); expect(changed).toHaveBeenCalled();
    fill();
    expect(await screen.findByText(/already exists/)).toBeTruthy();
  });
  it("builds a structure from the switched-on components only", async () => {
    api.savePayStructure.mockResolvedValue({});
    render(<PayGradesSection components={comps} />);
    await screen.findByRole("cell", { name: "G1" });
    expect(screen.queryByLabelText(/Old/)).toBeNull();
    fireEvent.change(screen.getByLabelText("Structure name"), { target: { value: "Analyst" } });
    fireEvent.click(screen.getByLabelText("HRA"));
    fireEvent.change(screen.getByLabelText("Transport (monthly)"), { target: { value: "500" } });
    fireEvent.change(screen.getByLabelText("Default grade"), { target: { value: "g1" } });
    fireEvent.submit(screen.getByRole("form", { hidden: true, name: "New structure" }));
    await waitFor(() => expect(api.savePayStructure).toHaveBeenCalledWith(null, { name: "Analyst", gradeId: "g1", items: [{ componentId: "c1" }, { componentId: "c2", amount: "500" }] }));
  });
  it("switches a grade off", async () => {
    api.savePayGrade.mockResolvedValue({});
    render(<PayGradesSection components={comps} />);
    await screen.findByRole("cell", { name: "G1" });
    fireEvent.click(screen.getAllByText("Switch off")[0]);
    await waitFor(() => expect(api.savePayGrade).toHaveBeenCalledWith("g1", { active: false }));
  });
  it("edits a grade's band in place", async () => {
    api.savePayGrade.mockResolvedValue({});
    render(<PayGradesSection components={comps} />);
    fireEvent.click(await screen.findByLabelText("Edit grade G1"));
    expect(screen.getByLabelText("Grade name").value).toBe("G1");
    fireEvent.change(screen.getByLabelText("Highest basic"), { target: { value: "45000" } });
    fireEvent.submit(screen.getByRole("form", { hidden: true, name: "New grade" }));
    await waitFor(() => expect(api.savePayGrade).toHaveBeenCalledWith("g1", { name: "G1", minBasic: "20000.00", maxBasic: "45000" }));
    expect(await screen.findByText("Grade saved.")).toBeTruthy();
  });
  it("edits a structure's components and default grade", async () => {
    api.savePayStructure.mockResolvedValue({});
    render(<PayGradesSection components={comps} />);
    fireEvent.click(await screen.findByLabelText("Edit structure Engineer"));
    expect(screen.getByLabelText("Structure name").value).toBe("Engineer");
    expect(screen.getByLabelText("HRA").checked).toBe(true);
    fireEvent.change(screen.getByLabelText("Transport (monthly)"), { target: { value: "1500" } });
    fireEvent.submit(screen.getByRole("form", { hidden: true, name: "New structure" }));
    await waitFor(() => expect(api.savePayStructure).toHaveBeenCalledWith("s1", { name: "Engineer", gradeId: "g1", items: [{ componentId: "c1" }, { componentId: "c2", amount: "1500" }] }));
  });
  it("tells the person when a grade was archived instead of deleted", async () => {
    api.deletePayGrade.mockResolvedValue({ result: "ARCHIVED", message: "\"G1\" is used by pay history, so it was archived instead of deleted." });
    render(<PayGradesSection components={comps} />);
    await screen.findByRole("cell", { name: "G1" });
    fireEvent.click(screen.getByLabelText("Delete grade G1"));
    expect(await screen.findByText(/archived instead of deleted/)).toBeTruthy();
    expect(api.deletePayGrade).toHaveBeenCalledWith("g1");
  });
  it("adds a placement rule", async () => {
    api.savePlacementRule.mockResolvedValue({});
    render(<PayGradesSection components={comps} />);
    await screen.findByRole("cell", { name: "G1" });
    fireEvent.change(screen.getByLabelText("Rule name"), { target: { value: "Reps" } });
    fireEvent.change(await screen.findByLabelText("Designation"), { target: { value: "d1" } });
    fireEvent.change(screen.getByLabelText("Rule grade"), { target: { value: "g1" } });
    fireEvent.submit(screen.getByLabelText("New placement rule"));
    await waitFor(() => expect(api.savePlacementRule).toHaveBeenCalledWith(null, { name: "Reps", designationId: "d1", departmentId: null, gradeId: "g1", priority: "0" }));
  });
});
