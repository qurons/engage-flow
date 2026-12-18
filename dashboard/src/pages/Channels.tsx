import { useQuery } from "@tanstack/react-query";
import { useApi } from "../api/context";
import { Badge, Card, ErrorBanner, Loading, PageHeader } from "../components/ui";
import { useI18n } from "../i18n";
import { formatDateTime } from "../lib/format";

export function ChannelsPage() {
  const api = useApi();
  const { t, lang } = useI18n();
  const list = useQuery({ queryKey: ["provider-accounts"], queryFn: () => api.listProviderAccounts() });
  return (
    <>
      <PageHeader title={t("channels.title")} />
      <Card>
        <ErrorBanner error={list.error} />
        {list.isPending ? <Loading /> : (
          <table className="table">
            <thead><tr><th>{t("common.channel")}</th><th>{t("common.name")}</th><th>{t("channels.provider")}</th><th>{t("common.status")}</th><th>{t("common.createdAt")}</th></tr></thead>
            <tbody>
              {list.data?.map((p) => (
                <tr key={p.id}>
                  <td>{t(`channel.${p.channel}`)}</td>
                  <td>{p.display_name}</td>
                  <td className="mono">{p.provider}</td>
                  <td><Badge tone={p.status === "active" ? "success" : p.status === "pending" ? "warning" : "danger"}>{t(`channels.status.${p.status}`)}</Badge></td>
                  <td>{formatDateTime(p.created_at, lang)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        <p className="hint">{t("channels.hint")}</p>
      </Card>
    </>
  );
}
