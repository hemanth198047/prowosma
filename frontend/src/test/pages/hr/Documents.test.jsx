import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import DocumentsSection from "../../../pages/hr/DocumentsSection";

const api = vi.hoisted(() => ({ getEmployeeDocuments: vi.fn(), uploadEmployeeDocument: vi.fn(), downloadEmployeeDocument: vi.fn(), deleteEmployeeDocument: vi.fn(), uploadOwnDocument: vi.fn(), uploadDocumentVersion: vi.fn(), getDocumentVersions: vi.fn(), verifyDocument: vi.fn(), setDocumentExpiry: vi.fn() }));
vi.mock("../../../api/hr", () => api);
const toast = vi.hoisted(() => ({ show: vi.fn() }));
vi.mock("../../../components/ToastContext", () => ({ useToast: () => toast }));

const DOC = { id: "d1", category: "CONTRACT", title: "Employment contract", fileName: "contract.pdf", size: 2048, uploadedAt: "2026-12-18T10:00:00Z" };

beforeEach(() => {
  vi.clearAllMocks();
  api.getEmployeeDocuments.mockResolvedValue([DOC]);
  URL.createObjectURL = vi.fn(() => "blob:x"); URL.revokeObjectURL = vi.fn();
});

describe("Documents", () => {
  it("shows nothing when the server refuses (a manager or colleague)", async () => {
    api.getEmployeeDocuments.mockRejectedValue({ response: { status: 404 } });
    const { container } = render(<DocumentsSection employeeId="e1" admin={false} />);
    await waitFor(() => expect(api.getEmployeeDocuments).toHaveBeenCalled());
    expect(container.textContent).toBe("");
  });
  it("shows an employee their own documents without upload or remove", async () => {
    render(<DocumentsSection employeeId="e1" admin={false} />);
    expect(await screen.findByText("Employment contract")).toBeTruthy();
    expect(screen.queryByText("Upload")).toBeNull(); expect(screen.queryByText("Remove")).toBeNull();
  });
  it("downloads through the API as a file", async () => {
    api.downloadEmployeeDocument.mockResolvedValue(new Blob(["x"]));
    render(<DocumentsSection employeeId="e1" admin={false} />);
    fireEvent.click(await screen.findByText("Download"));
    await waitFor(() => expect(api.downloadEmployeeDocument).toHaveBeenCalledWith("d1", undefined));
    expect(URL.createObjectURL).toHaveBeenCalled();
  });
  it("lets HR upload with a category and remove a document", async () => {
    api.uploadEmployeeDocument.mockResolvedValue({}); api.deleteEmployeeDocument.mockResolvedValue({});
    render(<DocumentsSection employeeId="e1" admin />);
    await screen.findByText("Employment contract");
    const file = new File(["%PDF"], "offer.pdf", { type: "application/pdf" });
    fireEvent.change(screen.getByLabelText(/^File/), { target: { files: [file] } });
    fireEvent.change(screen.getByLabelText("Category"), { target: { value: "OFFER_LETTER" } });
    fireEvent.click(screen.getByText("Upload"));
    await waitFor(() => expect(api.uploadEmployeeDocument).toHaveBeenCalledWith("e1", file, "OFFER_LETTER", "", ""));
    fireEvent.click(screen.getByText("Remove"));
    await waitFor(() => expect(api.deleteEmployeeDocument).toHaveBeenCalledWith("d1"));
  });
  it("tells HR why an upload was refused, and keeps Upload disabled with no file", async () => {
    api.uploadEmployeeDocument.mockRejectedValue({ response: { data: { message: "Upload a PDF, Word document, text file, PNG or JPEG (file name up to 200 characters)." } } });
    render(<DocumentsSection employeeId="e1" admin />);
    await screen.findByText("Employment contract");
    expect(screen.getByText("Upload").disabled).toBe(true);
    fireEvent.change(screen.getByLabelText(/^File/), { target: { files: [new File(["x"], "a.pdf")] } });
    fireEvent.click(screen.getByText("Upload"));
    await waitFor(() => expect(toast.show).toHaveBeenCalledWith(expect.stringMatching(/Upload a PDF/), "error"));
  });

  it("lets an employee add their own paper from the allowed categories and shows it as not verified", async () => {
    api.getEmployeeDocuments.mockResolvedValue([{ ...DOC, id: "d2", category: "CERTIFICATE", title: "Degree", source: "EMPLOYEE", verified: false, version: 1, earlierVersions: 0 }]);
    api.uploadOwnDocument.mockResolvedValue({}); api.deleteEmployeeDocument.mockResolvedValue({});
    render(<DocumentsSection employeeId="e1" admin={false} own />);
    expect(await screen.findByText(/added by the employee, not yet verified/)).toBeTruthy();
    const options = [...screen.getByLabelText("Category").querySelectorAll("option")].map((o) => o.textContent);
    expect(options).toEqual(["ID proof", "Certificate", "Other"]);
    const file = new File(["x"], "id.pdf", { type: "application/pdf" });
    fireEvent.change(screen.getByLabelText(/^File/), { target: { files: [file] } });
    fireEvent.submit(screen.getByRole("form", { name: "Upload document" }));
    await waitFor(() => expect(api.uploadOwnDocument).toHaveBeenCalledWith(file, "ID_PROOF", "", ""));
    expect(api.uploadEmployeeDocument).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Take back Degree" }));
    await waitFor(() => expect(api.deleteEmployeeDocument).toHaveBeenCalledWith("d2"));
    expect(screen.queryByText("Verify")).toBeNull();
  });
  it("gives HR verify, new version and a version history with downloads of earlier files", async () => {
    api.getEmployeeDocuments.mockResolvedValue([{ ...DOC, id: "d3", source: "EMPLOYEE", verified: false, version: 2, earlierVersions: 1 }]);
    api.verifyDocument.mockResolvedValue({}); api.uploadDocumentVersion.mockResolvedValue({});
    api.getDocumentVersions.mockResolvedValue([{ version: 2, current: true, fileName: "b.pdf", uploadedAt: "2026-12-20T10:00:00Z", uploadedBy: "hr@x" }, { version: 1, current: false, fileName: "a.pdf", uploadedAt: "2026-12-18T10:00:00Z", uploadedBy: "e@x" }]);
    api.downloadEmployeeDocument.mockResolvedValue(new Blob(["x"]));
    render(<DocumentsSection employeeId="e1" admin />);
    fireEvent.click(await screen.findByRole("button", { name: "Verify Employment contract" }));
    await waitFor(() => expect(api.verifyDocument).toHaveBeenCalledWith("d3"));
    const file = new File(["y"], "c.pdf", { type: "application/pdf" });
    fireEvent.change(screen.getByLabelText("New version of Employment contract"), { target: { files: [file] } });
    await waitFor(() => expect(api.uploadDocumentVersion).toHaveBeenCalledWith("d3", file));
    fireEvent.click(await screen.findByRole("button", { name: "Versions of Employment contract" }));
    expect(await screen.findByText(/Version 1: a\.pdf/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Download version 1 of Employment contract" }));
    await waitFor(() => expect(api.downloadEmployeeDocument).toHaveBeenCalledWith("d3", 1));
  });
});
