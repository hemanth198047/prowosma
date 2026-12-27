import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({ getApprovalLink: vi.fn(), decideApprovalLink: vi.fn(), getApprovalCover: vi.fn(), setApprovalCover: vi.fn(), clearApprovalCover: vi.fn() }));
vi.mock("../../../api/crm", () => api);

import ApprovalLinkPage from "../../../pages/crm/ApprovalLinkPage";
import ApprovalCover from "../../../pages/crm/ApprovalCover";

function page() {
  return render(<MemoryRouter initialEntries={["/approve/tok123456789012345678"]}><Routes><Route path="/approve/:token" element={<ApprovalLinkPage />} /></Routes></MemoryRouter>);
}

describe("approving from the e-mailed link", () => {
  beforeEach(() => { vi.clearAllMocks(); });

  it("shows the request and decides only when a button is pressed", async () => {
    api.getApprovalLink.mockResolvedValue({ title: "Check this lead", record: "Acme", recordType: "LEAD", step: 1, of: 2, approver: "boss@a.com" });
    api.decideApprovalLink.mockResolvedValue({ status: "PENDING" });
    page();
    expect(await screen.findByText("Check this lead")).toBeTruthy();
    expect(screen.getByText(/deciding as boss@a.com/)).toBeTruthy();
    expect(api.decideApprovalLink).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText(/Comment/), { target: { value: "fine" } });
    fireEvent.click(screen.getByRole("button", { name: "Approve" }));
    await waitFor(() => expect(api.decideApprovalLink).toHaveBeenCalledWith("tok123456789012345678", "APPROVE", "fine"));
    expect(await screen.findByText("Approved")).toBeTruthy();
  });

  it("says plainly when the link is used up or expired", async () => {
    api.getApprovalLink.mockRejectedValue({ response: { status: 404, data: { message: "approval link not found" } } });
    page();
    expect(await screen.findByText("This link can't be opened")).toBeTruthy();
  });
});

describe("cover while away", () => {
  beforeEach(() => { vi.clearAllMocks(); });

  it("sets and stops cover", async () => {
    api.getApprovalCover.mockResolvedValue({ coverEmail: null });
    api.setApprovalCover.mockResolvedValue({ coverEmail: "pat@a.com", from: "2027-01-05", to: "2027-01-10" });
    api.clearApprovalCover.mockResolvedValue(null);
    render(<ApprovalCover />);
    expect(await screen.findByText("Nobody decides for me.")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Cover e-mail"), { target: { value: "pat@a.com" } });
    fireEvent.change(screen.getByLabelText("Cover from"), { target: { value: "2027-01-05" } });
    fireEvent.change(screen.getByLabelText("Cover to"), { target: { value: "2027-01-10" } });
    fireEvent.submit(screen.getByRole("form", { name: "Cover while away" }));
    await waitFor(() => expect(api.setApprovalCover).toHaveBeenCalledWith({ coverEmail: "pat@a.com", from: "2027-01-05", to: "2027-01-10" }));
    expect(await screen.findByText(/pat@a.com decides for me from 2027-01-05 to 2027-01-10/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Stop cover" }));
    await waitFor(() => expect(api.clearApprovalCover).toHaveBeenCalled());
    expect(await screen.findByText("Nobody decides for me.")).toBeTruthy();
  });
});
