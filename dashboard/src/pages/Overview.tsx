import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router";
import { useApi } from "../api/context";
import { Card, CampaignStatusBadge, ErrorBanner, Loading, PageHeader, Stat } from "../components/ui";
import { useI18n, type MessageKey } from "../i18n";
import { formatDateTime, formatNumber, percent } from "../lib/format";

export function OverviewPage() {
  const api = useApi();
  const { t, lang } = useI18n();
  const usage = useQuery({ queryKey: ["usage"], queryFn: () => api.getUsage() });
  const campaigns = useQuery({ queryKey: ["campaigns", "list"], queryFn: () => api.listCampaigns({ limit: 5 }) });
  const keys = useQuery({ queryKey: ["api-keys"], queryFn: () => api.listApiKeys() });
  const events = useQuery({ queryKey: ["events", "first"], queryFn: () => api.listEvents({ limit: 1 }) });
  const channels = useQuery({ queryKey: ["provider-accounts"], queryFn: () => api.listProviderAccounts() });
  const templates = useQuery({ queryKey: ["templates", "first"], queryFn: () => api.listTemplates({ limit: 1 }) });

  const line = (type: string) => usage.data?.lines.find((l) => l.usage_type === type)?.quantity ?? 0;
  const launched = campaigns.data?.items.filter((c) => c.launched_at) ?? [];
  const counted = launched.filter((c) => c.stats);
  const sent = counted.reduce((n, c) => n + c.stats!.total, 0);
  const delivered = counted.reduce((n, c) => n + c.stats!.delivered, 0);

  const steps: { key: MessageKey; done: boolean; to: string }[] = [
    { key: "overview.step.apiKey", done: (keys.data ?? []).some((k) => !k.revoked_at), to: "/developers" },
    { key: "overview.step.event", done: (events.data?.items.length ?? 0) > 0, to: "/events" },
    { key: "overview.step.channel", done: (channels.data ?? []).some((c) => c.status === "active"), to: "/channels" },
    { key: "overview.step.template", done: (templates.data?.items.length ?? 0) > 0, to: "/templates" },
    { key: "overview.step.campaign", done: launched.length > 0, to: "/campaigns/new" },
  ];

  return (
    <>
      <PageHeader title={t("overview.title")} />
      <ErrorBanner error={usage.error ?? campaigns.error} />
      <div className="stats">
        <Stat label={t("overview.smsThisMonth")} value={usage.data ? formatNumber(line("sms.segment"), lang) : "…"} />
        <Stat label={t("overview.telegramThisMonth")} value={usage.data ? formatNumber(line("telegram.message"), lang) : "…"} />
        <Stat label={t("overview.deliveryRate")} value={campaigns.data ? percent(delivered, sent) : "…"} hint={t("overview.deliveryRateHint")} />
        <Stat label={t("overview.events")} value={usage.data ? formatNumber(line("events.ingested"), lang) : "…"} />
      </div>
      <div className="grid-2">
        <Card title={t("overview.recentCampaigns")}>
          {campaigns.isPending ? <Loading /> : (
            <table className="table">
              <thead>
                <tr><th>{t("common.name")}</th><th>{t("common.status")}</th><th>{t("campaigns.delivered")}</th><th>{t("common.createdAt")}</th></tr>
              </thead>
              <tbody>
                {campaigns.data?.items.map((c) => (
                  <tr key={c.id}>
                    <td><Link to={`/campaigns/${c.id}`}>{c.name}</Link></td>
                    <td><CampaignStatusBadge status={c.status} /></td>
                    <td>{c.stats?.total ? `${formatNumber(c.stats!.delivered, lang)} / ${formatNumber(c.stats!.total, lang)}` : "—"}</td>
                    <td>{formatDateTime(c.created_at, lang)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </Card>
        <Card title={t("overview.gettingStarted")}>
          <ol className="checklist">
            {steps.map((s) => (
              <li key={s.key} className={s.done ? "done" : ""}>
                <span aria-hidden="true">{s.done ? "✓" : "○"}</span>{" "}
                {s.done ? t(s.key) : <Link to={s.to}>{t(s.key)}</Link>}
              </li>
            ))}
          </ol>
        </Card>
      </div>
    </>
  );
}
