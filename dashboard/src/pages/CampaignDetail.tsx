import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import { Link, useParams } from "react-router";
import { useApi } from "../api/context";
import { ApiError } from "../api/errors";
import type { Campaign, MessageStats } from "../api/types";
import {
  Badge, Card, CampaignStatusBadge, Empty, ErrorBanner, Loading, MessageStatusBadge, Modal, PageHeader, Stat,
} from "../components/ui";
import { useI18n } from "../i18n";
import { statsFromMessages } from "../lib/domain";
import { formatDateTime, formatMoney, formatNumber, newIdempotencyKey, percent } from "../lib/format";

export function CampaignDetailPage() {
  const { id = "" } = useParams();
  const api = useApi();
  const { t, lang } = useI18n();
  const campaign = useQuery({
    queryKey: ["campaign", id],
    queryFn: () => api.getCampaign(id),
    refetchInterval: (q) => (q.state.data?.status === "running" || q.state.data?.status === "scheduled" ? 1500 : false),
  });
  const c = campaign.data;
  const segment = useQuery({ queryKey: ["segments"], queryFn: () => api.listSegments({ limit: 100 }), enabled: !!c });
  const templates = useQuery({ queryKey: ["templates"], queryFn: () => api.listTemplates({ limit: 100 }), enabled: !!c });

  if (campaign.isPending) return <Loading />;
  if (campaign.error) {
    const nf = campaign.error instanceof ApiError && campaign.error.code === "RESOURCE_NOT_FOUND";
    return nf ? <Empty>{t("campaigns.notFound")}</Empty> : <ErrorBanner error={campaign.error} />;
  }
  if (!c) return null;
  const seg = segment.data?.items.find((s) => s.id === c.segment_id);
  const tpl = templates.data?.items.find((x) => x.id === c.template_id);

  return (
    <>
      <div className="crumbs"><Link to="/campaigns">{t("campaigns.title")}</Link> /</div>
      <PageHeader title={c.name} actions={<><CampaignStatusBadge status={c.status} />{(c.status === "draft" || c.status === "scheduled") && <CancelButton id={c.id} />}</>} />
      <Card>
        <dl className="dl dl-inline">
          <dt>{t("common.channel")}</dt><dd><Badge>{t(`channel.${c.channel}`)}</Badge></dd>
          <dt>{t("campaigns.wizard.type")}</dt><dd>{t(`purpose.${c.purpose}`)}</dd>
          <dt>{t("campaigns.segment")}</dt><dd>{seg?.name ?? "…"}</dd>
          <dt>{t("campaigns.wizard.template")}</dt>
          <dd>{tpl ? <>{tpl.name} {Object.keys(tpl.current?.contents ?? {}).map((l) => <span key={l} className="tag">{l}</span>)}</> : "…"}</dd>
          <dt>{t("campaigns.scheduledAt")}</dt><dd>{c.scheduled_at ? formatDateTime(c.scheduled_at, lang) : t("campaigns.sendNow")}</dd>
          {c.launched_at && <><dt>{t("campaigns.launchedAt")}</dt><dd>{formatDateTime(c.launched_at, lang)}</dd></>}
          {c.execution_id && <><dt>ID</dt><dd className="mono small">{c.execution_id}</dd></>}
        </dl>
      </Card>
      {c.status === "draft" ? <PreviewAndLaunch campaign={c} /> : <Results campaign={c} />}
    </>
  );
}

function CancelButton({ id }: { id: string }) {
  const api = useApi();
  const { t } = useI18n();
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const cancel = useMutation({
    mutationFn: () => api.cancelCampaign(id),
    onSuccess: () => {
      setOpen(false);
      qc.invalidateQueries({ queryKey: ["campaign", id] });
      qc.invalidateQueries({ queryKey: ["campaigns"] });
    },
  });
  return (
    <>
      <button className="btn btn-small btn-danger-outline" onClick={() => setOpen(true)}>{t("campaigns.cancel")}</button>
      <Modal
        open={open}
        title={t("campaigns.cancel")}
        onClose={() => setOpen(false)}
        footer={
          <>
            <button className="btn" onClick={() => setOpen(false)}>{t("common.close")}</button>
            <button className="btn btn-danger" disabled={cancel.isPending} onClick={() => cancel.mutate()}>{t("campaigns.cancel")}</button>
          </>
        }
      >
        <ErrorBanner error={cancel.error} />
        <p>{t("campaigns.cancelConfirm")}</p>
      </Modal>
    </>
  );
}

function PreviewAndLaunch({ campaign }: { campaign: Campaign }) {
  const api = useApi();
  const { t, lang } = useI18n();
  const qc = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  // One key per launch intent: a retry after a timeout reuses it, so the API never starts a second execution.
  const launchKey = useRef(newIdempotencyKey(`launch-${campaign.id}`));
  const preview = useMutation({ mutationFn: () => api.previewCampaign(campaign.id) });
  const launch = useMutation({
    mutationFn: () => api.launchCampaign(campaign.id, launchKey.current),
    onSuccess: () => {
      setConfirming(false);
      qc.invalidateQueries({ queryKey: ["campaign", campaign.id] });
      qc.invalidateQueries({ queryKey: ["campaigns"] });
      qc.invalidateQueries({ queryKey: ["usage"] });
    },
  });
  const p = preview.data;

  return (
    <Card
      title={t("campaigns.preview")}
      actions={<button className="btn" onClick={() => preview.mutate()} disabled={preview.isPending}>{t("campaigns.previewRun")}</button>}
    >
      <ErrorBanner error={preview.error} />
      {preview.isPending && <Loading />}
      {!p && !preview.isPending && <p className="muted">{t("campaigns.previewFirst")}</p>}
      {p && (
        <>
          <div className="stats">
            <Stat label={t("campaigns.matched")} value={formatNumber(p.matched_count, lang)} />
            <Stat label={t("campaigns.recipients")} value={formatNumber(p.recipient_count, lang)} />
            <Stat label={t("campaigns.estimatedMessages")} value={formatNumber(p.estimated_messages, lang)} />
            <Stat label={t("campaigns.estimatedCost")} value={formatMoney(p.estimated_cost, lang)} />
          </div>
          {p.estimate && (
            <p className="muted small">
              {t("campaigns.providerCost")}: {formatMoney({ amount_minor: p.estimate.provider_cost_minor, currency: p.estimate.currency }, lang)}
              {" · "}
              {t("campaigns.platformFee")}: {formatMoney({ amount_minor: p.estimate.platform_fee_minor, currency: p.estimate.currency }, lang)}
            </p>
          )}
          {p.quota && !p.quota.allowed && (
            <div className="alert alert-error" role="alert">
              {t("campaigns.quotaBlocked", { used: formatNumber(p.quota.messages_used, lang), limit: p.quota.messages_limit != null ? formatNumber(p.quota.messages_limit, lang) : "∞" })}
              {p.quota.reason && <> (<code>{p.quota.reason}</code>)</>}
            </div>
          )}
          <ul className="exclusions">
            <li>{t("campaigns.excludedNoConsent")}: <strong>{formatNumber(p.excluded_no_consent, lang)}</strong></li>
            <li>{t("campaigns.excludedSuppressed")}: <strong>{formatNumber(p.excluded_suppressed, lang)}</strong></li>
            <li>{t("campaigns.excludedNoAddress")}: <strong>{formatNumber(p.excluded_no_address, lang)}</strong></li>
          </ul>
          <h3>{t("campaigns.sample")}</h3>
          <div className="samples">
            {p.sample.map((s) => (
              <figure key={s.customer_id} className="sample">
                <figcaption className="mono small">
                  {s.recipient_masked} · {s.locale}{s.sms_segments != null ? ` · ${s.sms_segments} SMS` : ""}
                </figcaption>
                <blockquote>{s.rendered}</blockquote>
                {s.missing_variables.length > 0 && (
                  <div className="field-error small">{t("campaigns.missingVars", { vars: s.missing_variables.join(", ") })}</div>
                )}
              </figure>
            ))}
          </div>
          <p className="hint">{t("campaigns.consentRecheck")}</p>
          <div className="form-actions">
            <button className="btn btn-primary" disabled={p.recipient_count === 0 || p.quota?.allowed === false} onClick={() => setConfirming(true)}>
              {t("campaigns.launch")}
            </button>
          </div>
        </>
      )}
      <Modal
        open={confirming}
        title={t("campaigns.launch")}
        onClose={() => setConfirming(false)}
        footer={
          <>
            <button className="btn" onClick={() => setConfirming(false)}>{t("common.cancel")}</button>
            <button className="btn btn-danger" onClick={() => launch.mutate()} disabled={launch.isPending}>{t("campaigns.launch")}</button>
          </>
        }
      >
        <ErrorBanner error={launch.error} />
        <p>{t("campaigns.launchConfirm", { count: formatNumber(p?.recipient_count ?? 0, lang) })}</p>
        {p && <p>{t("campaigns.estimatedCost")}: <strong>{formatMoney(p.estimated_cost, lang)}</strong></p>}
      </Modal>
    </Card>
  );
}

const STAT_KEYS: (keyof Omit<MessageStats, "total">)[] = ["delivered", "accepted", "queued", "unknown", "failed"];

function Results({ campaign }: { campaign: Campaign }) {
  const api = useApi();
  const { t, lang } = useI18n();
  const [openId, setOpenId] = useState<string | null>(null);
  const live = campaign.status === "running" || campaign.status === "scheduled";
  const messages = useQuery({
    queryKey: ["campaign", campaign.id, "messages"],
    queryFn: () => api.listCampaignMessages(campaign.id, { limit: 100 }),
    refetchInterval: live ? 2000 : false,
  });
  // The API's campaign resource has no counters; derive them from the messages when it does not send any.
  const fetched = messages.data?.items ?? [];
  const s = campaign.stats ?? statsFromMessages(fetched);
  const partial = !campaign.stats && !!messages.data?.next_cursor;
  return (
    <>
      <Card title={t("campaigns.stats")}>
        <div className="progress" role="img" aria-label={STAT_KEYS.map((k) => `${t(`stats.${k}`)} ${s[k]}`).join(", ")}>
          {STAT_KEYS.map((k) => s[k] > 0 && <div key={k} className={`seg seg-${k}`} style={{ flexGrow: s[k] }} title={`${t(`stats.${k}`)}: ${s[k]}`} />)}
        </div>
        {partial && <p className="hint">{t("campaigns.statsFromMessages", { count: fetched.length })}</p>}
        <div className="stats">
          {STAT_KEYS.map((k) => (
            <Stat key={k} label={t(`stats.${k}`)} value={`${formatNumber(s[k], lang)} · ${percent(s[k], s.total)}`}
              hint={k === "accepted" ? t("stats.acceptedHint") : undefined} />
          ))}
        </div>
      </Card>
      <Card title={t("campaigns.messages")}>
        <ErrorBanner error={messages.error} />
        {messages.isPending ? <Loading /> : (messages.data?.items.length ?? 0) === 0 ? <Empty /> : (
          <table className="table">
            <thead>
              <tr><th>ID</th><th>{t("message.recipient")}</th><th>{t("common.status")}</th><th>{t("message.error")}</th><th>{t("common.createdAt")}</th></tr>
            </thead>
            <tbody>
              {messages.data?.items.map((m) => (
                <tr key={m.id}>
                  <td><button className="link mono small" onClick={() => setOpenId(m.id)}>{m.id}</button></td>
                  <td className="mono">{m.recipient_masked}</td>
                  <td><MessageStatusBadge status={m.status} /></td>
                  <td className="small">{m.error_code ?? ""}</td>
                  <td>{formatDateTime(m.updated_at, lang)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Card>
      <MessageModal id={openId} onClose={() => setOpenId(null)} />
    </>
  );
}

function MessageModal({ id, onClose }: { id: string | null; onClose: () => void }) {
  const api = useApi();
  const { t, lang } = useI18n();
  const msg = useQuery({ queryKey: ["message", id], queryFn: () => api.getMessage(id!), enabled: !!id });
  const m = msg.data;
  return (
    <Modal open={!!id} title={t("message.title")} onClose={onClose}>
      <ErrorBanner error={msg.error} />
      {msg.isPending ? <Loading /> : m && (
        <>
          <dl className="dl">
            <dt>ID</dt><dd className="mono small">{m.id}</dd>
            <dt>{t("message.recipient")}</dt><dd className="mono">{m.recipient_masked}</dd>
            <dt>{t("common.status")}</dt><dd><MessageStatusBadge status={m.status} /></dd>
            {m.error_code && <><dt>{t("message.error")}</dt><dd><code>{m.error_code}</code> {m.error_message}</dd></>}
            {!m.error_code && m.error_message && <><dt>{t("message.error")}</dt><dd>{m.error_message}</dd></>}
          </dl>
          <h3>{t("message.attempts")}</h3>
          {(m.attempts ?? []).length === 0 ? <Empty /> : (
            <table className="table">
              <thead><tr><th>#</th><th>{t("message.provider")}</th><th>{t("message.providerId")}</th><th>{t("common.status")}</th><th>{t("message.error")}</th><th></th></tr></thead>
              <tbody>
                {(m.attempts ?? []).map((a) => (
                  <tr key={a.attempt}>
                    <td>{a.attempt}</td>
                    <td>{a.provider}</td>
                    <td className="mono small">{a.provider_message_id ?? "—"}</td>
                    <td><MessageStatusBadge status={a.status} /></td>
                    <td className="small">{a.error_code ?? ""}</td>
                    <td>{formatDateTime(a.at, lang)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </>
      )}
    </Modal>
  );
}
