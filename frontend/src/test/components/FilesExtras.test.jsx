import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ cancelFileApproval: vi.fn(), convertFile: vi.fn(), downloadFileBackup: vi.fn(), fileConversions: vi.fn(), fileIndexQueue: vi.fn(), fileIndexRun: vi.fn(), fileIndexStatus: vi.fn(), getFileAudit: vi.fn(), getFileApprovals: vi.fn(), getFileBackups: vi.fn(), getMyFileApprovals: vi.fn(), requestFileApproval: vi.fn(), respondFileApproval: vi.fn(), restoreFileBackup: vi.fn() }));
vi.mock("../../api/ops", () => api);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../pages/crm/download", () => ({ saveBlob: vi.fn() }));
import { FileExtras, FilesAdmin, MyApprovals } from "../../components/files/FilesExtras";

const FILE = { id: "f1", name: "contract.pdf", version: 1, canEdit: true, indexStatus: "INDEXED" };

describe("FileExtras", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    api.fileConversions.mockResolvedValue({ targets: ["txt"] }); api.getFileApprovals.mockResolvedValue([]);
  });

  it("says whether the file is searchable, converts a copy and asks for an approval", async () => {
    api.convertFile.mockResolvedValue({ name: "contract.txt" }); api.requestFileApproval.mockResolvedValue({});
    render(<FileExtras file={FILE} me={{ manager: false, email: "a@x.test" }} />);
    expect(await screen.findByText(/words inside this file are searched/)).toBeTruthy();
    fireEvent.click(await screen.findByText("TXT"));
    await waitFor(() => expect(api.convertFile).toHaveBeenCalledWith("f1", "txt"));
    fireEvent.change(screen.getByLabelText(/People/), { target: { value: "b@x.test, c@x.test" } });
    fireEvent.click(screen.getByText("Send request"));
    await waitFor(() => expect(api.requestFileApproval).toHaveBeenCalledWith("f1", { kind: "APPROVAL", emails: ["b@x.test", "c@x.test"], message: "" }));
  });

  it("explains a scan that cannot be read, and an approval that no longer covers the file", async () => {
    api.getFileApprovals.mockResolvedValue([{ id: "r1", kind: "APPROVAL", title: "Please approve", version: 1, status: "APPROVED", matchesCurrentVersion: false, responders: [{ email: "b@x.test", decision: "APPROVED" }] }]);
    render(<FileExtras file={{ ...FILE, indexStatus: "OCR_UNAVAILABLE" }} me={{}} />);
    expect(await screen.findByText(/text recognition isn't installed/)).toBeTruthy();
    expect(await screen.findByText(/the file has changed since/)).toBeTruthy();
  });
});

describe("MyApprovals", () => {
  it("records an acceptance with the typed name", async () => {
    api.getMyFileApprovals.mockResolvedValue([{ id: "r1", kind: "ACCEPTANCE", title: "Please accept", fileName: "policy.txt", fileId: "f1", version: 2, requestedBy: "o@x.test", statement: "I have read version 2 and I accept it." }]);
    api.respondFileApproval.mockResolvedValue({});
    render(<MyApprovals />);
    fireEvent.change(await screen.findByLabelText("Type your full name"), { target: { value: "Mia Member" } });
    fireEvent.click(screen.getByText("I have read it and accept"));
    await waitFor(() => expect(api.respondFileApproval).toHaveBeenCalledWith("r1", { decision: "ACCEPTED", comment: undefined, typedName: "Mia Member", confirm: true }));
  });
});

describe("FilesAdmin", () => {
  it("shows what has been read for search and queues older files", async () => {
    api.fileIndexStatus.mockResolvedValue({ total: 3, byStatus: { INDEXED: 2, NOT_INDEXED: 1 }, capabilities: { ocr: false, officeConversion: true, notes: "Older doc files are not read." } });
    api.getFileBackups.mockResolvedValue([]); api.getFileAudit.mockResolvedValue([]); api.fileIndexQueue.mockResolvedValue({ queued: 1 });
    render(<FilesAdmin />);
    expect(await screen.findByText(/2 indexed, 1 not indexed/)).toBeTruthy();
    expect(screen.getByText(/not installed on this server/)).toBeTruthy();
    fireEvent.click(screen.getByText("Queue older files"));
    await waitFor(() => expect(api.fileIndexQueue).toHaveBeenCalledWith("MISSING"));
  });
});
