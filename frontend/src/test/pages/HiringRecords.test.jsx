import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({ getAcknowledgements: vi.fn(), uploadPublicResume: vi.fn(), uploadResume: vi.fn(), getResumes: vi.fn(), verifyResume: vi.fn(), openResume: vi.fn(), getCheckProviders: vi.fn(), addCheckProvider: vi.fn(), approveCheckProvider: vi.fn(), deactivateCheckProvider: vi.fn(), getChecks: vi.fn(), recordCheckConsent: vi.fn(), withdrawCheckConsent: vi.fn(), requestCheck: vi.fn(), recordCheckResult: vi.fn(), reviewCheck: vi.fn(), getPublicJobs: vi.fn(), applyPublic: vi.fn() }));
vi.mock("../../api/recruiting", () => api);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import HiringRecords from "../../pages/hr/HiringRecords";
import CareersPage from "../../pages/hr/CareersPage";

const cands = [{ id: "c1", firstName: "Asha", lastName: "Rao" }], apps = [{ id: "a1", candidate: "Asha Rao", job: "Engineer", stage: "SCREEN" }];
beforeEach(() => {
  Object.values(api).forEach((f) => f.mockReset());
  api.getAcknowledgements.mockResolvedValue([{ applicationId: "a1", at: "2026-12-30T10:00", to: "asha@rao.test", status: "SENT" }]);
  api.getCheckProviders.mockResolvedValue([{ id: "p1", name: "SafeHire", active: true, commitmentApproved: false }]);
});

describe("Resumes", () => {
  it("applies only the ticked suggestions, and locks files that were not scanned", async () => {
    api.getResumes.mockResolvedValue([
      { id: "r1", name: "cv.pdf", status: "CLEAN", parse: { state: "SUGGESTED", suggestions: { email: "asha.rao@example.com", phone: "+91 98" } } },
      { id: "r2", name: "old.pdf", status: "QUARANTINED", parse: { state: "NOT_READ" } }]);
    api.verifyResume.mockResolvedValue({});
    render(<HiringRecords candidates={cands} applications={apps} />);
    fireEvent.change(await screen.findByLabelText("Candidate"), { target: { value: "c1" } });
    expect(await screen.findByText(/Not scanned: locked/)).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Open old.pdf" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Open cv.pdf" }));
    await waitFor(() => expect(api.openResume).toHaveBeenCalledWith("r1", "cv.pdf"));
    expect(screen.getByRole("button", { name: "Apply ticked details" }).disabled).toBe(true);
    fireEvent.click(screen.getByLabelText("Use Phone"));
    fireEvent.change(screen.getByLabelText("Phone from cv.pdf"), { target: { value: "+91 98765 43210" } });
    fireEvent.click(screen.getByRole("button", { name: "Apply ticked details" }));
    await waitFor(() => expect(api.verifyResume).toHaveBeenCalledWith("r1", { phone: "+91 98765 43210" }));
  });
});

describe("Background checks", () => {
  it("shows an unapproved provider as not usable and records consent with its evidence", async () => {
    api.getChecks.mockResolvedValue({ consents: [{ id: "k1", scopes: ["IDENTITY"], method: "SIGNED_FORM", evidenceRef: "HR drive", withdrawn: false, validUntil: "2027-03-01" }], checks: [{ id: "x1", providerName: "SafeHire", scopes: ["IDENTITY"], status: "RESULT_RECORDED", outcome: "CLEAR", providerReference: "R-7", summary: "ok" }] });
    api.recordCheckConsent.mockResolvedValue({}); api.reviewCheck.mockResolvedValue({});
    render(<HiringRecords candidates={cands} applications={apps} />);
    expect(await screen.findByText("Not approved")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Application"), { target: { value: "a1" } });
    fireEvent.click(await screen.findByLabelText("Identity", { selector: "form[aria-label='Record consent'] input" }));
    fireEvent.change(screen.getByLabelText("Where the consent is kept"), { target: { value: "HR drive/asha.pdf" } });
    fireEvent.click(screen.getByRole("button", { name: "Record consent" }));
    await waitFor(() => expect(api.recordCheckConsent).toHaveBeenCalledWith("a1", { scopes: ["IDENTITY"], method: "SIGNED_FORM", evidenceRef: "HR drive/asha.pdf" }));
    // not-cleared needs the chance-to-respond confirmation to be offered
    fireEvent.change(screen.getByLabelText("Decision"), { target: { value: "NOT_CLEARED" } });
    expect(screen.getByLabelText(/given a chance to respond/)).toBeTruthy();
  });
});

describe("Careers page", () => {
  it("attaches a resume, shows the privacy notice and the reference", async () => {
    api.getPublicJobs.mockResolvedValue({ companyName: "Acme", privacyNotice: "We keep it for 12 months.", jobs: [{ id: "j1", title: "Engineer", description: "x", location: "Pune" }] });
    api.uploadPublicResume.mockResolvedValue({ resumeId: "u1", name: "cv.pdf" }); api.applyPublic.mockResolvedValue({ received: true, reference: "APP-ABCD2345", resumeAttached: true });
    render(<MemoryRouter initialEntries={["/careers/key1"]}><Routes><Route path="/careers/:key" element={<CareersPage />} /></Routes></MemoryRouter>);
    fireEvent.click(await screen.findByRole("button", { name: "Apply for Engineer" }));
    expect(screen.getByText("We keep it for 12 months.")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("First name"), { target: { value: "Asha" } }); fireEvent.change(screen.getByLabelText("Last name"), { target: { value: "Rao" } }); fireEvent.change(screen.getByLabelText("Email"), { target: { value: "a@r.test" } });
    fireEvent.change(screen.getByLabelText(/Resume \(optional/), { target: { files: [new File(["x"], "cv.pdf", { type: "application/pdf" })] } });
    expect(await screen.findByText("Attached: cv.pdf")).toBeTruthy();
    fireEvent.click(screen.getByLabelText(/I agree that Acme/));
    fireEvent.click(screen.getByRole("button", { name: "Apply" }));
    expect(await screen.findByText("APP-ABCD2345")).toBeTruthy();
    expect(api.applyPublic.mock.calls[0][2].resumeId).toBe("u1");
  });
});
