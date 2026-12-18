import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router";
import { useApi } from "../api/context";
import { Badge, Card, CampaignStatusBadge, Empty, ErrorBanner, Loading, PageHeader } from "../components/ui";
import { useI18n } from "../i18n";
import { formatDateTime, formatNumber, percent } from "../lib/format";

export function CampaignsPage() {
  const api = useApi();
  const { t, lang } = useI18n();
  const list = useQuery({
    queryKey: ["campaigns", "list"],
    queryFn: () => api.listCampaigns({ limit: 50 }),
    refetchInterval: (q) => (q.state.data?.items.some((c) => c.status === "running" || c.status === "scheduled") ? 2000 : false),
  });
  return (
    <>
      <PageHeader title={t("campaigns.title")} actions={<Link className="btn btn-primary" to="/campaigns/new">{t("campaigns.new")}</Link>} />
      <Card>
        <ErrorBanner error={list.error} />
        {list.isPending ? <Loading /> : list.data?.items.length === 0 ? <Empty /> : (
          <table className="table">
            <thead>
              <tr>
                <th>{t("common.name")}</th><th>{t("common.channel")}</th><th>{t("common.status")}</th>
                <th>{t("campaigns.recipients")}</th><th>{t("campaigns.delivered")}</th><th>{t("common.createdAt")}</th>
              </tr>
            </thead>
            <tbody>
              {list.data?.items.map((c) => (
                <tr key={c.id}>
                  <td><Link to={`/campaigns/${c.id}`}>{c.name}</Link></td>
                  <td><Badge>{t(`channel.${c.channel}`)}</Badge></td>
                  <td><CampaignStatusBadge status={c.status} /></td>
                  <td>{c.recipient_count != null ? formatNumber(c.recipient_count, lang) : "—"}</td>
                  <td>{c.stats?.total ? `${formatNumber(c.stats!.delivered, lang)} (${percent(c.stats!.delivered, c.stats!.total)})` : "—"}</td>
                  <td>{formatDateTime(c.created_at, lang)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Card>
    </>
  );
}
