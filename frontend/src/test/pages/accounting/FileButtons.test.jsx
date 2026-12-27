import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";

const api = vi.hoisted(() => ({ downloadReportFile: vi.fn() }));
vi.mock("../../../api/accounting", () => api);
import FileButtons from "../../../pages/accounting/FileButtons";

beforeEach(() => vi.clearAllMocks());

describe("statement downloads", () => {
  it("asks for the Excel and the PDF of the report on screen with its dates", async () => {
    api.downloadReportFile.mockResolvedValue();
    render(<FileButtons report="profit-and-loss" params={{ from: "2025-01-01", to: "2025-01-31" }} />);
    fireEvent.click(screen.getByRole("button", { name: "Download Excel" }));
    await waitFor(() => expect(api.downloadReportFile).toHaveBeenCalledWith("profit-and-loss", "xlsx", { from: "2025-01-01", to: "2025-01-31" }));
    fireEvent.click(screen.getByRole("button", { name: "Download PDF" }));
    await waitFor(() => expect(api.downloadReportFile).toHaveBeenCalledWith("profit-and-loss", "pdf", { from: "2025-01-01", to: "2025-01-31" }));
  });
  it("says so when the file cannot be built", async () => {
    api.downloadReportFile.mockRejectedValue({ response: { status: 409 } });
    render(<FileButtons report="cash-flow" params={{}} />);
    fireEvent.click(screen.getByRole("button", { name: "Download PDF" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(/Set up the report first/);
  });
});
