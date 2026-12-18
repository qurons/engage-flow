import { useQuery } from "@tanstack/react-query";
import { session } from "../lib/session";
import { ErrorBanner, Loading } from "./ui";
import { NavLink, Outlet } from "react-router";
import { apiMode } from "../api";
import { useApi } from "../api/context";
import { useI18n, type Lang, type MessageKey } from "../i18n";

const NAV: { to: string; key: MessageKey; end?: boolean }[] = [
  { to: "/", key: "nav.overview", end: true },
  { to: "/customers", key: "nav.customers" },
  { to: "/segments", key: "nav.segments" },
  { to: "/events", key: "nav.events" },
  { to: "/campaigns", key: "nav.campaigns" },
  { to: "/templates", key: "nav.templates" },
  { to: "/channels", key: "nav.channels" },
  { to: "/developers", key: "nav.developers" },
  { to: "/billing", key: "nav.billing" },
  { to: "/settings", key: "nav.settings" },
];

export function Layout() {
  const { t, lang, setLang } = useI18n();
  const api = useApi();
  const orgs = useQuery({ queryKey: ["organizations"], queryFn: () => api.listOrganizations() });
  // Tenant-scoped calls carry X-Organization-Id, so pick the organization before rendering any page.
  const stored = session.getOrganizationId();
  const org = orgs.data?.find((o) => o.id === stored) ?? orgs.data?.[0];
  if (org && org.id !== stored) session.setOrganizationId(org.id);

  return (
    <div className="shell">
      <aside className="sidebar">
        <div className="brand">
          <img src="/favicon.svg" alt="" width={28} height={28} />
          <span>{t("app.name")}</span>
        </div>
        <nav aria-label={t("nav.main")}>
          <ul>
            {NAV.map((n) => (
              <li key={n.to}>
                <NavLink to={n.to} end={n.end}>{t(n.key)}</NavLink>
              </li>
            ))}
          </ul>
        </nav>
      </aside>
      <div className="main">
        <div className="topbar">
          <div className="org">{org ? org.name : "…"}</div>
          <div className="topbar-right">
            {apiMode === "mock" && (
              <span className="badge badge-warning" title={t("app.mockModeHint")}>{t("app.mockMode")}</span>
            )}
            <select aria-label={t("settings.language")} value={lang} onChange={(e) => setLang(e.target.value as Lang)}>
              <option value="uz">O'zbekcha</option>
              <option value="ru">Русский</option>
            </select>
          </div>
        </div>
        <main className="content">
          {orgs.error ? <ErrorBanner error={orgs.error} /> : org ? <Outlet /> : <Loading />}
        </main>
      </div>
    </div>
  );
}
