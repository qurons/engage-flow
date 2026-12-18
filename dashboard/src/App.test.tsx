import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { createMemoryRouter, RouterProvider } from "react-router";
import { AppProviders, createQueryClient, routes } from "./App";
import { MockApiClient } from "./api/mock/MockApiClient";

function renderAt(path: string, api = new MockApiClient({ latencyMs: 0 })) {
  localStorage.setItem("ef.lang", "uz");
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <AppProviders client={api} queryClient={createQueryClient()}>
      <RouterProvider router={router} />
    </AppProviders>,
  );
  return { api, router };
}

describe("dashboard", () => {
  it("lists customers with masked phone numbers and searches them", async () => {
    renderAt("/customers");
    const table = await screen.findByRole("table");
    expect(within(table).getAllByRole("row").length).toBeGreaterThan(5);
    expect(within(table).queryByText(/^\+998\d{9}$/)).toBeNull();
    expect(within(table).getAllByText(/\+998 \d\d \*\*\*-\*\*-\d\d/).length).toBeGreaterThan(0);

    await userEvent.type(screen.getByRole("searchbox"), "customer-1001");
    await userEvent.click(screen.getByRole("button", { name: "Qidirish" }));
    await waitFor(() => expect(within(screen.getByRole("table")).getAllByRole("row")).toHaveLength(2));
  });

  it("previews a draft campaign and launches it after confirmation", async () => {
    const api = new MockApiClient({ latencyMs: 0 });
    const draft = (await api.listCampaigns()).items.find((c) => c.status === "draft")!;
    renderAt(`/campaigns/${draft.id}`, api);

    await userEvent.click(await screen.findByRole("button", { name: "Auditoriya va narxni hisoblash" }));
    expect(await screen.findByText("Namuna xabarlar")).toBeInTheDocument();
    expect(screen.getAllByText(/so'm/).length).toBeGreaterThan(0);

    await userEvent.click(screen.getByRole("button", { name: "Ishga tushirish" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText(/ortga qaytarib bo'lmaydi/)).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole("button", { name: "Ishga tushirish" }));

    expect(await screen.findByText("Natijalar")).toBeInTheDocument();
    expect((await api.getCampaign(draft.id)).status).not.toBe("draft");
  });

  it("shows inline validation errors from the API", async () => {
    renderAt("/customers");
    await userEvent.click(await screen.findByRole("button", { name: "Yangi mijoz" }));
    const dialog = await screen.findByRole("dialog");
    await userEvent.type(within(dialog).getByLabelText("Telefon"), "12345");
    await userEvent.click(within(dialog).getByRole("button", { name: "Yaratish" }));
    expect(await within(dialog).findByText("invalid_e164")).toBeInTheDocument();
    expect(within(dialog).getByRole("alert")).toHaveTextContent("Ma'lumotlar noto'g'ri to'ldirilgan.");
  });

  it("switches the interface to Russian", async () => {
    renderAt("/");
    expect(await screen.findByRole("heading", { name: "Umumiy ko'rinish" })).toBeInTheDocument();
    await userEvent.selectOptions(screen.getByRole("combobox", { name: "Interfeys tili" }), "ru");
    expect(await screen.findByRole("heading", { name: "Обзор" })).toBeInTheDocument();
  });

  it("reveals a new API key secret once", async () => {
    renderAt("/developers");
    await userEvent.click(await screen.findByRole("button", { name: "Yangi kalit" }));
    const dialog = await screen.findByRole("dialog");
    await userEvent.type(within(dialog).getByLabelText("Nomi"), "CI");
    await userEvent.click(within(dialog).getByRole("button", { name: "Yaratish" }));
    expect(await within(dialog).findByText(/^ef_live_[0-9a-f]{48}$/)).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole("button", { name: "Yopish" }));
    await waitFor(() => expect(screen.queryByText(/^ef_live_[0-9a-f]{48}$/)).toBeNull());
    expect(screen.getByText("CI")).toBeInTheDocument();
  });
});

describe("templates", () => {
  it("creates a template with a body per locale", async () => {
    renderAt("/templates");
    await userEvent.click(await screen.findByRole("button", { name: "Yangi shablon" }));
    const dialog = await screen.findByRole("dialog");
    await userEvent.type(within(dialog).getByLabelText("Nomi"), "Test");
    await userEvent.type(within(dialog).getByLabelText(/Matn: O'zbekcha/), "Salom {{{{ attributes.first_name }}");
    await userEvent.type(within(dialog).getByLabelText(/Matn: Ruscha/), "Привет");
    expect(within(dialog).getByText("attributes.first_name")).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole("button", { name: "Saqlash" }));
    const row = (await screen.findByText("Test")).closest("tr")!;
    expect(within(row).getByText("uz")).toBeInTheDocument();
    expect(within(row).getByText("ru")).toBeInTheDocument();
  });
});
