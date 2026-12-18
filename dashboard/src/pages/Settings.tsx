import { useQuery } from "@tanstack/react-query";
import { apiMode } from "../api";
import { useApi } from "../api/context";
import { Card, Field, PageHeader } from "../components/ui";
import { useI18n, type Lang } from "../i18n";
import { signOut } from "../lib/oidc";

export function SettingsPage() {
  const api = useApi();
  const { t, lang, setLang } = useI18n();
  const orgs = useQuery({ queryKey: ["organizations"], queryFn: () => api.listOrganizations() });
  const org = orgs.data?.[0];
  return (
    <>
      <PageHeader title={t("settings.title")} />
      <Card>
        <Field label={t("settings.language")}>
          {(id) => (
            <select id={id} value={lang} onChange={(e) => setLang(e.target.value as Lang)}>
              <option value="uz">O'zbekcha</option>
              <option value="ru">Русский</option>
            </select>
          )}
        </Field>
        <dl className="dl">
          <dt>{t("settings.apiMode")}</dt><dd><code>{apiMode}</code></dd>
          <dt>{t("settings.organization")}</dt><dd>{org ? `${org.name} (${org.id})` : "—"}</dd>
          <dt>{t("settings.role")}</dt><dd>{org?.role ?? "—"}</dd>
        </dl>
      </Card>
      {apiMode === "http" && (
        <Card>
          <button className="btn" onClick={() => signOut()}>{t("settings.signOut")}</button>
        </Card>
      )}
    </>
  );
}
