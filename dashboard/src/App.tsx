import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { useState } from "react";
import { createBrowserRouter, RouterProvider, type RouteObject } from "react-router";
import type { ApiClient } from "./api/client";
import { ApiProvider } from "./api/context";
import { ApiError } from "./api/errors";
import { AuthCallback, RequireAuth } from "./components/Auth";
import { Layout } from "./components/Layout";
import { Empty } from "./components/ui";
import { I18nProvider } from "./i18n";
import { BillingPage } from "./pages/Billing";
import { CampaignDetailPage } from "./pages/CampaignDetail";
import { CampaignNewPage } from "./pages/CampaignNew";
import { CampaignsPage } from "./pages/Campaigns";
import { ChannelsPage } from "./pages/Channels";
import { CustomerDetailPage } from "./pages/CustomerDetail";
import { CustomersPage } from "./pages/Customers";
import { DevelopersPage } from "./pages/Developers";
import { EventsPage } from "./pages/Events";
import { OverviewPage } from "./pages/Overview";
import { SegmentsPage } from "./pages/Segments";
import { SettingsPage } from "./pages/Settings";
import { TemplatesPage } from "./pages/Templates";

export const routes: RouteObject[] = [
  { path: "/auth/callback", element: <AuthCallback /> },
  {
    path: "/",
    element: <RequireAuth><Layout /></RequireAuth>,
    children: [
      { index: true, element: <OverviewPage /> },
      { path: "customers", element: <CustomersPage /> },
      { path: "customers/:id", element: <CustomerDetailPage /> },
      { path: "segments", element: <SegmentsPage /> },
      { path: "events", element: <EventsPage /> },
      { path: "campaigns", element: <CampaignsPage /> },
      { path: "campaigns/new", element: <CampaignNewPage /> },
      { path: "campaigns/:id", element: <CampaignDetailPage /> },
      { path: "templates", element: <TemplatesPage /> },
      { path: "channels", element: <ChannelsPage /> },
      { path: "developers", element: <DevelopersPage /> },
      { path: "billing", element: <BillingPage /> },
      { path: "settings", element: <SettingsPage /> },
      { path: "*", element: <Empty>404</Empty> },
    ],
  },
];

export function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        staleTime: 10_000,
        refetchOnWindowFocus: false,
        // Client errors (validation, not found, permission) will not change on retry.
        retry: (count, err) => !(err instanceof ApiError && err.status >= 400 && err.status < 500) && count < 2,
      },
    },
  });
}

/** Providers shared by the app and tests. */
export function AppProviders({ client, queryClient, children }: { client: ApiClient; queryClient: QueryClient; children: React.ReactNode }) {
  return (
    <ApiProvider client={client}>
      <QueryClientProvider client={queryClient}>
        <I18nProvider>{children}</I18nProvider>
      </QueryClientProvider>
    </ApiProvider>
  );
}

export function App({ client }: { client: ApiClient }) {
  const [queryClient] = useState(createQueryClient);
  const [router] = useState(() => createBrowserRouter(routes));
  return (
    <AppProviders client={client} queryClient={queryClient}>
      <RouterProvider router={router} />
    </AppProviders>
  );
}
