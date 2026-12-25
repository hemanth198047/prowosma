import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  getSuccessionPlan: vi.fn(), addSuccessor: vi.fn(), removeSuccessor: vi.fn(), getHrDesignations: vi.fn(), listEmployees: vi.fn(), getSuccessorSuggestions: vi.fn(),
  getTalentPools: vi.fn(), createTalentPool: vi.fn(), deleteTalentPool: vi.fn(), addToTalentPool: vi.fn(), removeFromTalentPool: vi.fn(),
}));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import SuccessionSection from "../../../pages/hr/SuccessionSection";
import TalentPoolsSection from "../../../pages/hr/TalentPoolsSection";

beforeEach(() => {
  vi.clearAllMocks();
  api.getSuccessionPlan.mockResolvedValue({ roles: [], gaps: [] });
  api.getHrDesignations.mockResolvedValue([{ id: "d1", title: "Lead" }]);
  api.listEmployees.mockResolvedValue({ items: [{ id: "e1", firstName: "Ann", lastName: "A" }, { id: "e2", firstName: "Bob", lastName: "B" }] });
});

describe("successor suggestions", () => {
  it("is disabled until a role is chosen, then lists people with what they still need", async () => {
    api.getSuccessorSuggestions.mockResolvedValue({ designationId: "d1", title: "Lead", required: 2, suggestions: [{ employeeId: "e1", name: "Ann A", met: 1, required: 2, coveragePercent: 50, stillNeeds: ["SQL level 3"], alreadyNamed: false }, { employeeId: "e2", name: "Bob B", met: 1, required: 2, coveragePercent: 50, stillNeeds: [], alreadyNamed: true }] });
    render(<SuccessionSection />);
    const btn = await screen.findByRole("button", { name: "Suggest from skills" });
    expect(btn).toBeDisabled();
    fireEvent.change(screen.getByLabelText("Role"), { target: { value: "d1" } });
    fireEvent.click(btn);
    expect(await screen.findByText(/Ann A: meets 1 of 2 \(50%\)/)).toBeInTheDocument();
    expect(screen.getByText(/Still needs SQL level 3/)).toBeInTheDocument();
    expect(screen.getByText(/\(already named\)/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Choose Ann A" }));
    expect(screen.getByLabelText("Person")).toHaveValue("e1");
  });
  it("can choose a suggested person who is not in the first page of employees, and drops suggestions when the role changes", async () => {
    api.getHrDesignations.mockResolvedValue([{ id: "d1", title: "Lead" }, { id: "d2", title: "Head" }]);
    api.getSuccessorSuggestions.mockResolvedValue({ title: "Lead", required: 1, suggestions: [{ employeeId: "e500", name: "Zed Far", met: 1, required: 1, coveragePercent: 100, stillNeeds: [], alreadyNamed: false }] });
    render(<SuccessionSection />);
    fireEvent.change(await screen.findByLabelText("Role"), { target: { value: "d1" } });
    fireEvent.click(screen.getByRole("button", { name: "Suggest from skills" }));
    fireEvent.click(await screen.findByRole("button", { name: "Choose Zed Far" }));
    expect(screen.getByLabelText("Person")).toHaveValue("e500");
    fireEvent.change(screen.getByLabelText("Role"), { target: { value: "d2" } });
    expect(screen.queryByText(/Zed Far: meets/)).toBeNull();
  });
  it("shows the message when the role has no requirements", async () => {
    api.getSuccessorSuggestions.mockResolvedValue({ title: "Lead", required: 0, suggestions: [], message: "This role has no skill requirements yet." });
    render(<SuccessionSection />);
    fireEvent.change(await screen.findByLabelText("Role"), { target: { value: "d1" } });
    fireEvent.click(screen.getByRole("button", { name: "Suggest from skills" }));
    expect(await screen.findByText(/no skill requirements yet/)).toBeInTheDocument();
  });
});

describe("talent pools", () => {
  const pool = { id: "p1", name: "High potential", description: "Watch", members: [{ employeeId: "e1", name: "Ann A", note: "strong" }] };
  it("is hidden for people who are not HR administrators", async () => {
    api.getTalentPools.mockRejectedValue({ response: { status: 403 } });
    const { container } = render(<TalentPoolsSection />);
    await waitFor(() => expect(api.getTalentPools).toHaveBeenCalled());
    expect(container).toBeEmptyDOMElement();
  });
  it("lists pools and their people, adds one, removes one", async () => {
    api.getTalentPools.mockResolvedValue([pool]); api.addToTalentPool.mockResolvedValue(pool); api.removeFromTalentPool.mockResolvedValue(pool);
    render(<TalentPoolsSection />);
    expect(await screen.findByText(/Ann A\. strong/)).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e2" } });
    fireEvent.change(screen.getByLabelText("Note"), { target: { value: "ready" } });
    fireEvent.click(screen.getByRole("button", { name: "Add to pool" }));
    await waitFor(() => expect(api.addToTalentPool).toHaveBeenCalledWith("p1", { employeeId: "e2", note: "ready" }));
    fireEvent.click(screen.getByRole("button", { name: "Remove Ann A from High potential" }));
    await waitFor(() => expect(api.removeFromTalentPool).toHaveBeenCalledWith("p1", "e1"));
  });
  it("creates a pool and asks before deleting one", async () => {
    api.getTalentPools.mockResolvedValue([pool]); api.createTalentPool.mockResolvedValue({}); api.deleteTalentPool.mockResolvedValue({});
    const confirm = vi.spyOn(window, "confirm").mockReturnValueOnce(false).mockReturnValueOnce(true);
    render(<TalentPoolsSection />);
    fireEvent.change(await screen.findByLabelText("Pool name"), { target: { value: "Future managers" } });
    fireEvent.click(screen.getByRole("button", { name: "Create pool" }));
    await waitFor(() => expect(api.createTalentPool).toHaveBeenCalledWith({ name: "Future managers", description: undefined }));
    fireEvent.click(screen.getByRole("button", { name: "Delete pool High potential" }));
    expect(api.deleteTalentPool).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Delete pool High potential" }));
    await waitFor(() => expect(api.deleteTalentPool).toHaveBeenCalledWith("p1"));
    confirm.mockRestore();
  });
});
