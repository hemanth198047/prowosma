import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getContracts: vi.fn(), recordContract: vi.fn(), getEmployeeDocuments: vi.fn(), getContractsEnding: vi.fn() }));
vi.mock("../../../api/hr", () => api);
const toast = vi.hoisted(() => ({ show: vi.fn() }));
vi.mock("../../../components/ToastContext", () => ({ useToast: () => toast }));
import ContractsSection from "../../../pages/hr/ContractsSection";
import ContractsEndingSection from "../../../pages/hr/ContractsEndingSection";

const HISTORY = [
  { id: "k2", type: "PERMANENT", startDate: "2026-01-01", endDate: null, noticeDays: 60, weeklyHours: 40, status: "ACTIVE", reason: "Made permanent" },
  { id: "k1", type: "FIXED_TERM", startDate: "2025-01-01", endDate: "2025-12-31", noticeDays: 30, weeklyHours: 40, status: "SUPERSEDED", supersededOn: "2026-01-01", jobTitle: "Analyst" },
];
beforeEach(() => { vi.clearAllMocks(); api.getEmployeeDocuments.mockResolvedValue([{ id: "d1", title: "Signed contract", category: "CONTRACT" }, { id: "d2", title: "Passport", category: "ID_PROOF" }]); });

describe("Contract section", () => {
  it("shows nothing when the server refuses (someone else's record)", async () => {
    api.getContracts.mockRejectedValue({ response: { status: 404 } });
    const { container } = render(<ContractsSection employeeId="e1" admin={false} />);
    await waitFor(() => expect(api.getContracts).toHaveBeenCalled());
    expect(container).toBeEmptyDOMElement();
  });
  it("shows the person their history without a form", async () => {
    api.getContracts.mockResolvedValue(HISTORY);
    render(<ContractsSection employeeId="e1" admin={false} />);
    expect(await screen.findByText("Current")).toBeTruthy();
    expect(screen.getByText("Replaced on 2026-01-01")).toBeTruthy();
    expect(screen.getByText("Fixed term, Analyst")).toBeTruthy();
    expect(screen.queryByRole("form", { name: "Record contract" })).toBeNull();
  });
  it("asks HR for a reason when replacing, offers only contract documents, and omits the end date for permanent", async () => {
    api.getContracts.mockResolvedValue(HISTORY); api.recordContract.mockResolvedValue({});
    render(<ContractsSection employeeId="e1" admin />);
    await screen.findByRole("form", { name: "Record contract" });
    expect([...screen.getByLabelText("Signed document (optional)").querySelectorAll("option")].map((o) => o.textContent)).toEqual(["None", "Signed contract"]);
    expect(screen.queryByLabelText("Ends")).toBeNull();
    fireEvent.change(screen.getByLabelText("Starts"), { target: { value: "2027-01-01" } });
    fireEvent.change(screen.getByLabelText("Why it changes"), { target: { value: "Promotion" } });
    fireEvent.click(screen.getByRole("button", { name: "Save contract" }));
    await waitFor(() => expect(api.recordContract).toHaveBeenCalledWith("e1", { type: "PERMANENT", startDate: "2027-01-01", noticeDays: "30", weeklyHours: "40", reason: "Promotion" }));
  });
  it("asks for an end date on a fixed term and shows the server's refusal", async () => {
    api.getContracts.mockResolvedValue([]); api.recordContract.mockRejectedValue({ response: { data: { message: "Enter the end date." } } });
    render(<ContractsSection employeeId="e1" admin />);
    fireEvent.change(await screen.findByLabelText("Type"), { target: { value: "FIXED_TERM" } });
    expect(screen.getByLabelText("Ends")).toBeTruthy();
    expect(screen.queryByLabelText("Why it changes")).toBeNull();
    fireEvent.change(screen.getByLabelText("Starts"), { target: { value: "2027-01-01" } });
    fireEvent.change(screen.getByLabelText("Ends"), { target: { value: "2027-12-31" } });
    fireEvent.click(screen.getByRole("button", { name: "Save contract" }));
    await waitFor(() => expect(toast.show).toHaveBeenCalledWith("Enter the end date.", "error"));
  });
  it("hides the form for someone who has left", async () => {
    api.getContracts.mockResolvedValue(HISTORY);
    render(<ContractsSection employeeId="e1" admin left />);
    await screen.findByText("Current");
    expect(screen.queryByRole("form", { name: "Record contract" })).toBeNull();
  });
});

describe("Contracts ending", () => {
  it("lists soon and overdue contracts in plain words and reloads for another window", async () => {
    api.getContractsEnding.mockResolvedValue([{ id: "k1", employeeName: "Asha Rao", type: "FIXED_TERM", endDate: "2026-12-21", daysLeft: -5 }, { id: "k2", employeeName: "Ben Lee", type: "INTERN", endDate: "2027-01-15", daysLeft: 20 }]);
    render(<ContractsEndingSection />);
    expect(await screen.findByText("Ended 5 days ago, not renewed")).toBeTruthy();
    expect(screen.getByText("20 days left")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Contract window"), { target: { value: "180" } });
    await waitFor(() => expect(api.getContractsEnding).toHaveBeenLastCalledWith(180));
  });
  it("is hidden from people who are not HR administrators", async () => {
    api.getContractsEnding.mockRejectedValue({ response: { status: 403 } });
    const { container } = render(<ContractsEndingSection />);
    await waitFor(() => expect(api.getContractsEnding).toHaveBeenCalled());
    expect(container).toBeEmptyDOMElement();
  });
});
