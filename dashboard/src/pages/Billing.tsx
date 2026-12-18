import { useQuery } from "@tanstack/react-query";
import { useApi } from "../api/context";
import { Card, ErrorBanner, Loading, PageHeader, Stat } from "../components/ui";
import { useI18n } from "../i18n";
import { formatMoney, formatNumber } from "../lib/format";

export function BillingPage() {
  const api = useApi();
  const { t, lang } = useI18n();
  const usage = useQuery({ queryKey: ["usage"], queryFn: () => api.getUsage() });
  const u = usage.data;
  const day = (iso: string) => new Date(iso).toLocaleDateString(lang === "ru" ? "ru-RU" : "uz-UZ", { timeZone: "UTC" });
  return (
    <>
      <PageHeader title={t("billing.title")} />
      <ErrorBanner error={usage.error} />
      {usage.isPending ? <Loading /> : u && (
        <>
          <div className="stats">
            <Stat label={t("billing.plan")} value={u.plan.name} />
            {/* period_end is exclusive: show the last day of the period */}
            <Stat label={t("billing.period")} value={`${day(u.period_start)} – ${day(new Date(Date.parse(u.period_end) - 1).toISOString())}`} />
            <Stat label={t("billing.total")} value={formatMoney(u.total, lang)} />
            {u.messages_used != null && (
              <Stat label={t("billing.messagesUsed")}
                value={`${formatNumber(u.messages_used, lang)} / ${u.messages_limit != null ? formatNumber(u.messages_limit, lang) : "∞"}`} />
            )}
          </div>
          <Card>
            <table className="table">
              <thead>
                <tr><th>{t("billing.usageType")}</th><th className="num">{t("billing.quantity")}</th><th className="num">{t("billing.included")}</th><th>{t("billing.components")}</th><th className="num">{t("billing.amount")}</th></tr>
              </thead>
              <tbody>
                {u.lines.map((l) => (
                  <tr key={l.usage_type}>
                    <td className="mono">{l.usage_type}</td>
                    <td className="num">{formatNumber(l.quantity, lang)} {l.unit}</td>
                    <td className="num">{formatNumber(l.included, lang)}</td>
                    <td className="small muted">
                      {Object.entries(l.components ?? {}).map(([k, v]) => (
                        <div key={k}><code>{k}</code>: {formatMoney({ amount_minor: v, currency: l.amount.currency }, lang)}</div>
                      ))}
                    </td>
                    <td className="num">{formatMoney(l.amount, lang)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
            <p className="hint">{t("billing.invoicesSoon")}</p>
          </Card>
        </>
      )}
    </>
  );
}
