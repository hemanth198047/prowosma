import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  getCareerSite: vi.fn(), saveCareerSite: vi.fn(), getHiringCosts: vi.fn(), addHiringCost: vi.fn(), deleteHiringCost: vi.fn(),
  getPublicJobs: vi.fn(), applyPublic: vi.fn(),
}));
vi.mock("../../api/recruiting", () => api);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import CareersAndCosts from "../../pages/hr/CareersAndCosts";
import CareersPage from "../../pages/hr/CareersPage";

describe("Careers page switch and hiring costs", () => {
  beforeEach(() => {
    Object.values(api).forEach((f) => f.mockReset());
    api.getCareerSite.mockResolvedValue({ enabled: false, key: null, companyName: null });
    api.getHiringCosts.mockResolvedValue([]);
    api.saveCareerSite.mockResolvedValue({});
    api.addHiringCost.mockResolvedValue({});
  });
  it("turns the page on, and shows the link once it is on", async () => {
    render(<CareersAndCosts jobs={[]} costPerHire={{}} />);
    const box = await screen.findByLabelText("Careers page is on");
    expect(screen.queryByText(/Link:/)).toBeNull();
    fireEvent.click(box);
    await waitFor(() => expect(api.saveCareerSite).toHaveBeenCalledWith({ enabled: true }));
  });
  it("shows the link and cost per hire per currency, never mixed", async () => {
    api.getCareerSite.mockResolvedValue({ enabled: true, key: "abcdefghijklmnopqrstuv" });
    render(<CareersAndCosts jobs={[]} costPerHire={{ INR: { totalCost: "30000.30", costPerHire: "15000.15" }, USD: { totalCost: "500", costPerHire: null } }} />);
    expect(await screen.findByText(/\/careers\/abcdefghijklmnopqrstuv/)).toBeInTheDocument();
    expect(screen.getByText(/INR: total 30000.30, 15000.15 per hire/)).toBeInTheDocument();
    expect(screen.getByText(/USD: total 500, cost per hire shown once someone is hired/)).toBeInTheDocument();
  });
  it("records a cost with the amount typed as text", async () => {
    render(<CareersAndCosts jobs={[{ id: "j1", title: "Engineer" }]} costPerHire={null} />);
    fireEvent.change(await screen.findByLabelText("Amount"), { target: { value: "1200.50" } });
    fireEvent.click(screen.getByRole("button", { name: "Record cost" }));
    await waitFor(() => expect(api.addHiringCost).toHaveBeenCalledWith(expect.objectContaining({ amount: "1200.50", currency: "INR", category: "ADVERTISING" })));
  });
});

describe("Public careers page", () => {
  const open = () => render(<MemoryRouter initialEntries={["/careers/k1"]}><Routes><Route path="/careers/:key" element={<CareersPage />} /></Routes></MemoryRouter>);
  beforeEach(() => { Object.values(api).forEach((f) => f.mockReset()); });
  it("says so when the page is not available", async () => {
    api.getPublicJobs.mockRejectedValue({ response: { status: 404 } });
    open();
    expect(await screen.findByText(/isn't available/)).toBeInTheDocument();
  });
  it("lists jobs, needs consent, and sends the application", async () => {
    api.getPublicJobs.mockResolvedValue({ companyName: "Acme", jobs: [{ id: "j1", title: "Engineer", description: "Build", location: "Pune", employmentType: "FULL_TIME" }] });
    api.applyPublic.mockResolvedValue({ received: true });
    open();
    fireEvent.click(await screen.findByRole("button", { name: "Apply for Engineer" }));
    fireEvent.change(screen.getByLabelText("First name"), { target: { value: "Asha" } });
    fireEvent.change(screen.getByLabelText("Last name"), { target: { value: "Rao" } });
    fireEvent.change(screen.getByLabelText("Email"), { target: { value: "a@r.test" } });
    expect(screen.getByRole("button", { name: "Apply" })).toBeDisabled();
    fireEvent.click(screen.getByLabelText(/I agree/));
    fireEvent.click(screen.getByRole("button", { name: "Apply" }));
    await waitFor(() => expect(api.applyPublic).toHaveBeenCalledWith("k1", "j1", expect.objectContaining({ email: "a@r.test", consent: "true" })));
    expect(await screen.findByText(/received your application/)).toBeInTheDocument();
  });
  it("shows the server's reason when an application is refused", async () => {
    api.getPublicJobs.mockResolvedValue({ jobs: [{ id: "j1", title: "Engineer", description: "x" }] });
    api.applyPublic.mockRejectedValue({ response: { data: { message: "You have already applied for this job." } } });
    open();
    fireEvent.click(await screen.findByRole("button", { name: "Apply for Engineer" }));
    fireEvent.change(screen.getByLabelText("First name"), { target: { value: "A" } });
    fireEvent.change(screen.getByLabelText("Last name"), { target: { value: "B" } });
    fireEvent.change(screen.getByLabelText("Email"), { target: { value: "a@r.test" } });
    fireEvent.click(screen.getByLabelText(/I agree/));
    fireEvent.click(screen.getByRole("button", { name: "Apply" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("already applied");
  });
});
