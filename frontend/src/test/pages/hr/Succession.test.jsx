import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getSuccessionPlan: vi.fn(), addSuccessor: vi.fn(), removeSuccessor: vi.fn(), getHrDesignations: vi.fn(), listEmployees: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import SuccessionSection from "../../../pages/hr/SuccessionSection";

const PLAN = { roles: [{ designationId: "d1", title: "CFO", holders: ["Asha Rao"], successors: [{ id: "s1", name: "Ravi Kumar", readiness: "READY_NOW", notes: "Led audit" }] }], gaps: [{ designationId: "d2", title: "CTO", holder: "Meera Iyer" }] };
beforeEach(() => {
  Object.values(api).forEach((f) => f.mockReset());
  api.getSuccessionPlan.mockResolvedValue(PLAN);
  api.getHrDesignations.mockResolvedValue([{ id: "d1", title: "CFO" }, { id: "d2", title: "CTO" }]);
  api.listEmployees.mockResolvedValue({ items: [{ id: "e1", firstName: "Ravi", lastName: "Kumar" }] });
  api.addSuccessor.mockResolvedValue({});
  api.removeSuccessor.mockResolvedValue({});
});

describe("SuccessionSection", () => {
  it("lists successors by role and flags a role with nobody named", async () => {
    render(<SuccessionSection />);
    expect(await screen.findByText(/Ravi Kumar: Ready now/)).toBeInTheDocument();
    expect(screen.getByText(/No successor named for: CTO \(Meera Iyer\)/)).toBeInTheDocument();
  });
  it("names a successor", async () => {
    render(<SuccessionSection />);
    await screen.findByText(/Ravi Kumar: Ready now/);
    await waitFor(() => expect(screen.getAllByRole("option", { name: "Ravi Kumar" }).length).toBe(1));
    fireEvent.change(screen.getByLabelText("Role"), { target: { value: "d2" } });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.submit(screen.getByRole("form", { name: "Name a successor" }));
    await waitFor(() => expect(api.addSuccessor).toHaveBeenCalledWith({ designationId: "d2", employeeId: "e1", readiness: "READY_NOW", notes: undefined }));
  });
  it("removes an entry", async () => {
    render(<SuccessionSection />);
    fireEvent.click(await screen.findByRole("button", { name: "Remove Ravi Kumar from CFO" }));
    await waitFor(() => expect(api.removeSuccessor).toHaveBeenCalledWith("s1"));
  });
  it("shows nothing at all to someone who isn't an HR administrator", async () => {
    api.getSuccessionPlan.mockRejectedValue({ response: { status: 403 } });
    const { container } = render(<SuccessionSection />);
    await waitFor(() => expect(api.getSuccessionPlan).toHaveBeenCalled());
    expect(container.textContent).toBe("");
  });
});
