import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getAnnouncements: vi.fn(), saveAnnouncement: vi.fn(), archiveAnnouncement: vi.fn(), acknowledgePolicy: vi.fn(), getPolicyAcknowledgments: vi.fn(), getHrDepartments: vi.fn(), getHrDesignations: vi.fn() }));
const outlet = vi.hoisted(() => ({ admin: true }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("react-router-dom", async (orig) => ({ ...(await orig()), useOutletContext: () => ({ admin: outlet.admin }) }));
import NewsView from "../../../pages/hr/NewsView";

const A = (o) => ({ id: "a1", kind: "POLICY", title: "Leave policy", body: "Text", scope: "ALL", rules: [], match: "ALL", version: 1, archived: false, acknowledged: false, ...o });

describe("NewsView audience and category", () => {
  beforeEach(() => {
    vi.clearAllMocks(); outlet.admin = true;
    api.getAnnouncements.mockResolvedValue([]);
    api.getHrDepartments.mockResolvedValue([{ id: "d1", name: "Engineering" }]);
    api.getHrDesignations.mockResolvedValue([{ id: "g1", title: "Engineer" }]);
  });

  it("publishes for everyone when no condition is added", async () => {
    api.saveAnnouncement.mockResolvedValue({});
    render(<NewsView />);
    expect(await screen.findByText("Everyone in the company.")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Title"), { target: { value: "Hello" } });
    fireEvent.change(screen.getByLabelText("Text"), { target: { value: "Body" } });
    fireEvent.click(screen.getByText("Publish"));
    await waitFor(() => expect(api.saveAnnouncement).toHaveBeenCalledWith(null, expect.objectContaining({ title: "Hello", rules: [], match: "ALL" })));
  });

  it("sends several conditions with a category and the any/all choice", async () => {
    api.saveAnnouncement.mockResolvedValue({});
    render(<NewsView />);
    fireEvent.click(await screen.findByText("Add a condition"));
    fireEvent.change(screen.getByLabelText("Condition 1 value"), { target: { value: "India" } });
    fireEvent.click(screen.getByText("Add a condition"));
    fireEvent.change(screen.getByLabelText("Condition 2 kind"), { target: { value: "DEPARTMENT" } });
    fireEvent.change(screen.getByLabelText("Condition 2 value"), { target: { value: "d1" } });
    fireEvent.change(screen.getByLabelText("Match"), { target: { value: "ANY" } });
    fireEvent.change(screen.getByLabelText("Category (optional)"), { target: { value: "Conduct" } });
    fireEvent.change(screen.getByLabelText("Title"), { target: { value: "Code" } });
    fireEvent.change(screen.getByLabelText("Text"), { target: { value: "Body" } });
    fireEvent.click(screen.getByText("Publish"));
    await waitFor(() => expect(api.saveAnnouncement).toHaveBeenCalledWith(null, expect.objectContaining({ category: "Conduct", match: "ANY", rules: [{ scope: "COUNTRY", value: "India" }, { scope: "DEPARTMENT", value: "d1" }] })));
  });

  it("removes a condition and offers at most five", async () => {
    render(<NewsView />);
    const add = await screen.findByText("Add a condition");
    for (let i = 0; i < 5; i++) fireEvent.click(screen.getByText("Add a condition"));
    expect(screen.queryByText("Add a condition")).toBeNull();
    fireEvent.click(screen.getByLabelText("Remove condition 1"));
    expect(screen.getByText("Add a condition")).toBeTruthy();
    expect(add).toBeTruthy();
  });

  it("filters by category and shows HR who a policy is for", async () => {
    api.getAnnouncements.mockResolvedValue([A({ category: "Conduct" }), A({ id: "a2", title: "Fire drill", category: "Safety", scope: "COUNTRY", rules: [{ scope: "COUNTRY", value: "India" }, { scope: "LOCATION", value: "Pune" }], match: "ALL" })]);
    render(<NewsView />);
    expect(await screen.findByText("For: country India and location Pune")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Category"), { target: { value: "Conduct" } });
    expect(screen.queryByText(/Fire drill/)).toBeNull();
    expect(screen.getByText(/Leave policy/)).toBeTruthy();
  });

  it("lets a person acknowledge and gives them no publishing form", async () => {
    outlet.admin = false;
    api.getAnnouncements.mockResolvedValue([A()]);
    api.acknowledgePolicy.mockResolvedValue({});
    render(<NewsView />);
    fireEvent.click(await screen.findByText("I have read and accept this policy"));
    await waitFor(() => expect(api.acknowledgePolicy).toHaveBeenCalledWith("a1"));
    expect(screen.queryByText("Publish")).toBeNull();
  });
});
