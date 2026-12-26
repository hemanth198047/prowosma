import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  getMyDisciplinary: vi.fn(), getDisciplinary: vi.fn(), listEmployees: vi.fn(), createDisciplinary: vi.fn(), issueDisciplinary: vi.fn(),
  discardDisciplinary: vi.fn(), acknowledgeDisciplinary: vi.fn(), appealDisciplinary: vi.fn(), decideDisciplinary: vi.fn(), getDisciplinarySettings: vi.fn(), saveDisciplinarySettings: vi.fn(),
}));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import DisciplinarySection from "../../../pages/hr/DisciplinarySection";

const REC = { id: "r1", type: "WRITTEN_WARNING", status: "ISSUED", incidentDate: "2026-12-01", summary: "Late deliveries", action: "Written warning", validUntil: "2027-12-01" };

describe("DisciplinarySection", () => {
  beforeEach(() => { vi.clearAllMocks(); api.getDisciplinary.mockResolvedValue([]); api.listEmployees.mockResolvedValue({ items: [] }); api.getDisciplinarySettings.mockResolvedValue({ requireSeparateIssuer: true }); });
  it("shows nothing to someone with no records who is not HR", async () => {
    api.getMyDisciplinary.mockResolvedValue([]);
    const { container } = render(<DisciplinarySection admin={false} />);
    await waitFor(() => expect(api.getMyDisciplinary).toHaveBeenCalled());
    expect(container.textContent).toBe("");
  });
  it("lets the employee acknowledge, saying plainly that it is not agreement", async () => {
    api.getMyDisciplinary.mockResolvedValue([REC]);
    api.acknowledgeDisciplinary.mockResolvedValue({});
    render(<DisciplinarySection admin={false} />);
    expect(await screen.findByText(/does not mean you agree/)).toBeTruthy();
    fireEvent.click(screen.getByText("I have received this"));
    await waitFor(() => expect(api.acknowledgeDisciplinary).toHaveBeenCalledWith("r1"));
  });
  it("lets HR save a draft and issue it", async () => {
    api.getMyDisciplinary.mockResolvedValue([]);
    api.listEmployees.mockResolvedValue({ items: [{ id: "e1", firstName: "Asha", lastName: "Rao" }] });
    api.getDisciplinary.mockResolvedValue([{ id: "r2", employeeName: "Asha Rao", type: "OTHER", status: "DRAFT", incidentDate: "2026-12-02" }]);
    api.createDisciplinary.mockResolvedValue({});
    api.issueDisciplinary.mockResolvedValue({});
    render(<DisciplinarySection admin />);
    fireEvent.change(await screen.findByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.change(screen.getByLabelText("Incident date"), { target: { value: "2026-12-02" } });
    fireEvent.change(screen.getByLabelText("What happened"), { target: { value: "Missed shift" } });
    fireEvent.change(screen.getByLabelText("What was decided"), { target: { value: "Verbal warning" } });
    fireEvent.click(screen.getByText("Save draft"));
    await waitFor(() => expect(api.createDisciplinary).toHaveBeenCalledWith(expect.objectContaining({ employeeId: "e1", validUntil: null })));
    fireEvent.click(await screen.findByText("Issue"));
    await waitFor(() => expect(api.issueDisciplinary).toHaveBeenCalledWith("r2"));
  });

  it("asks for the suspended days only for a suspension and sends them", async () => {
    api.getMyDisciplinary.mockResolvedValue([]);
    api.listEmployees.mockResolvedValue({ items: [{ id: "e1", firstName: "Asha", lastName: "Rao" }] });
    api.createDisciplinary.mockResolvedValue({});
    render(<DisciplinarySection admin />);
    fireEvent.change(await screen.findByLabelText("Person"), { target: { value: "e1" } });
    expect(screen.queryByLabelText("Suspended from")).toBeNull();
    fireEvent.change(screen.getByLabelText("Type"), { target: { value: "SUSPENSION" } });
    fireEvent.change(screen.getByLabelText("Suspended from"), { target: { value: "2026-03-10" } });
    fireEvent.change(screen.getByLabelText("Suspended until"), { target: { value: "2026-03-12" } });
    fireEvent.change(screen.getByLabelText("Incident date"), { target: { value: "2026-03-09" } });
    fireEvent.change(screen.getByLabelText("What happened"), { target: { value: "x" } });
    fireEvent.change(screen.getByLabelText("What was decided"), { target: { value: "Suspended" } });
    fireEvent.change(screen.getByLabelText("Counts until (optional)"), { target: { value: "2027-03-09" } });
    fireEvent.click(screen.getByText("Save draft"));
    await waitFor(() => expect(api.createDisciplinary).toHaveBeenCalledWith(expect.objectContaining({ type: "SUSPENSION", suspendedFrom: "2026-03-10", suspendedTo: "2026-03-12", validUntil: "2027-03-09" })));
  });

  it("says it could not load instead of claiming there are no records", async () => {
    api.getMyDisciplinary.mockRejectedValue({ response: { status: 500 } });
    render(<DisciplinarySection admin={false} />);
    expect(await screen.findByText("Couldn't load disciplinary records.")).toBeTruthy();
    expect(screen.queryByText("No records.")).toBeNull();
  });
  it("shows the issuer rule to HR and saves a change", async () => {
    api.getMyDisciplinary.mockResolvedValue([]); api.saveDisciplinarySettings.mockResolvedValue({ requireSeparateIssuer: false });
    render(<DisciplinarySection admin />);
    const box = await screen.findByLabelText(/A different HR administrator must issue/);
    expect(box.checked).toBe(true);
    fireEvent.click(box);
    await waitFor(() => expect(api.saveDisciplinarySettings).toHaveBeenCalledWith({ requireSeparateIssuer: false }));
    await waitFor(() => expect(screen.getByLabelText(/A different HR administrator must issue/).checked).toBe(false));
  });
});
