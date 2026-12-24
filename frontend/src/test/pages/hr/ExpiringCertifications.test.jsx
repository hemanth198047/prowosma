import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getExpiringCertifications: vi.fn() }));
vi.mock("../../../api/hr", () => api);
import ExpiringCertificationsSection from "../../../pages/hr/ExpiringCertificationsSection";

beforeEach(() => vi.clearAllMocks());
describe("ExpiringCertificationsSection", () => {
  it("lists lapsed and due certifications and reloads for another window", async () => {
    api.getExpiringCertifications.mockResolvedValue([{ employeeId: "e1", name: "Asha T", certification: "PMP", expiresOn: "2021-01-01", expired: true }, { employeeId: "e2", name: "Bo T", certification: "PMP", expiresOn: "2027-01-20", expired: false }]);
    render(<ExpiringCertificationsSection />);
    expect(await screen.findByText("Lapsed")).toBeTruthy();
    expect(screen.getByText("Due")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Certification window"), { target: { value: "365" } });
    await waitFor(() => expect(api.getExpiringCertifications).toHaveBeenLastCalledWith(365));
  });
  it("shows nothing to non-HR people", async () => {
    api.getExpiringCertifications.mockRejectedValue({ response: { status: 403 } });
    const { container } = render(<ExpiringCertificationsSection />);
    await waitFor(() => expect(api.getExpiringCertifications).toHaveBeenCalled());
    expect(container.textContent).toBe("");
  });
});
