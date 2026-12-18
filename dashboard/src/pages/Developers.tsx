import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { useApi } from "../api/context";
import type { ApiKey, ApiKeyCreated, ApiKeyInput, ApiKeyScope, WebhookEndpointCreated, WebhookEndpointInput } from "../api/types";
import { Badge, Card, CopyButton, Empty, ErrorBanner, Field, Loading, Modal, PageHeader, SecretReveal, fieldError } from "../components/ui";
import { useI18n } from "../i18n";
import { formatDateTime } from "../lib/format";

const SCOPES: ApiKeyScope[] = ["events:write", "customers:read", "customers:write", "campaigns:read", "campaigns:write", "messages:read"];
const WEBHOOK_EVENTS = ["message.accepted", "message.delivered", "message.failed", "campaign.completed", "consent.changed"];

const QUICKSTART = `curl -X POST https://api.engageflow.uz/v1/events \\
  -H "Authorization: Bearer $ENGAGEFLOW_API_KEY" \\
  -H "Idempotency-Key: order-created-ORD-1001" \\
  -H "Content-Type: application/json" \\
  -d '{
    "event_id": "order-created-ORD-1001",
    "event_name": "order.created",
    "external_customer_id": "customer-1001",
    "occurred_at": "2026-12-18T10:00:00Z",
    "properties": {"order_id": "ORD-1001", "amount": 250000, "currency": "UZS"}
  }'`;

export function DevelopersPage() {
  const { t } = useI18n();
  return (
    <>
      <PageHeader title={t("dev.title")} />
      <ApiKeysCard />
      <WebhooksCard />
      <Card title={t("dev.quickstart")} actions={<CopyButton value={QUICKSTART} />}>
        <p className="hint">{t("dev.quickstartHint")}</p>
        <pre className="code">{QUICKSTART}</pre>
      </Card>
    </>
  );
}

function ApiKeysCard() {
  const api = useApi();
  const { t, lang } = useI18n();
  const qc = useQueryClient();
  const [creating, setCreating] = useState(false);
  const [revoking, setRevoking] = useState<ApiKey | null>(null);
  const keys = useQuery({ queryKey: ["api-keys"], queryFn: () => api.listApiKeys() });
  const revoke = useMutation({
    mutationFn: (id: string) => api.revokeApiKey(id),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["api-keys"] });
      setRevoking(null);
    },
  });
  return (
    <Card title={t("dev.apiKeys")} actions={<button className="btn btn-primary" onClick={() => setCreating(true)}>{t("dev.newKey")}</button>}>
      <ErrorBanner error={keys.error} />
      {keys.isPending ? <Loading /> : keys.data?.length === 0 ? <Empty /> : (
        <table className="table">
          <thead>
            <tr>
              <th>{t("common.name")}</th><th>{t("dev.prefix")}</th><th>{t("dev.scopes")}</th><th>{t("dev.lastUsed")}</th>
              <th>{t("dev.expiresAt")}</th><th>{t("common.status")}</th><th><span className="sr-only">{t("common.actions")}</span></th>
            </tr>
          </thead>
          <tbody>
            {keys.data?.map((k) => (
              <tr key={k.id} className={k.revoked_at ? "row-muted" : ""}>
                <td>{k.name}</td>
                <td className="mono">{k.prefix}…</td>
                <td>{k.scopes.map((s) => <code key={s} className="tag">{s}</code>)}</td>
                <td>{k.last_used_at ? formatDateTime(k.last_used_at, lang) : t("common.never")}</td>
                <td>{k.expires_at ? formatDateTime(k.expires_at, lang) : "—"}</td>
                <td>{k.revoked_at ? <Badge tone="danger">{t("dev.revoked")}</Badge> : <Badge tone="success">{t("dev.active")}</Badge>}</td>
                <td>{!k.revoked_at && <button className="btn btn-small btn-danger-outline" onClick={() => setRevoking(k)}>{t("dev.revoke")}</button>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <NewKeyModal open={creating} onClose={() => setCreating(false)} />
      <Modal
        open={!!revoking}
        title={t("dev.revoke")}
        onClose={() => setRevoking(null)}
        footer={
          <>
            <button className="btn" onClick={() => setRevoking(null)}>{t("common.cancel")}</button>
            <button className="btn btn-danger" disabled={revoke.isPending} onClick={() => revoking && revoke.mutate(revoking.id)}>{t("dev.revoke")}</button>
          </>
        }
      >
        <ErrorBanner error={revoke.error} />
        <p>{t("dev.revokeConfirm", { name: revoking?.name ?? "" })}</p>
      </Modal>
    </Card>
  );
}

function NewKeyModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const api = useApi();
  const { t } = useI18n();
  const qc = useQueryClient();
  const [name, setName] = useState("");
  const [scopes, setScopes] = useState<ApiKeyScope[]>(["events:write"]);
  const [expires, setExpires] = useState("");
  const [created, setCreated] = useState<ApiKeyCreated | null>(null);
  const create = useMutation({
    mutationFn: (input: ApiKeyInput) => api.createApiKey(input),
    onSuccess: (k) => {
      setCreated(k);
      qc.invalidateQueries({ queryKey: ["api-keys"] });
    },
  });
  const close = () => {
    // Drop the secret from memory as soon as the dialog closes.
    setCreated(null);
    setName("");
    setExpires("");
    create.reset();
    onClose();
  };
  const submit = (e: FormEvent) => {
    e.preventDefault();
    create.mutate({ name, scopes, expires_at: expires ? new Date(`${expires}T23:59:59`).toISOString() : null });
  };
  return (
    <Modal
      open={open}
      title={t("dev.newKey")}
      onClose={close}
      footer={created ? <button className="btn btn-primary" onClick={close}>{t("common.close")}</button> : (
        <>
          <button className="btn" type="button" onClick={close}>{t("common.cancel")}</button>
          <button className="btn btn-primary" type="submit" form="key-form" disabled={create.isPending}>{t("common.create")}</button>
        </>
      )}
    >
      {created ? <SecretReveal label={t("dev.secretOnce")} value={created.secret} /> : (
        <form id="key-form" onSubmit={submit}>
          <ErrorBanner error={create.error} />
          <Field label={t("common.name")} error={fieldError(create.error, "name")}>
            {(id) => <input id={id} required value={name} onChange={(e) => setName(e.target.value)} placeholder="Backend (production)" />}
          </Field>
          <fieldset className="checks">
            <legend>{t("dev.scopes")}</legend>
            {SCOPES.map((s) => (
              <label key={s}>
                <input type="checkbox" checked={scopes.includes(s)}
                  onChange={(e) => setScopes(e.target.checked ? [...scopes, s] : scopes.filter((x) => x !== s))} />
                <code>{s}</code>
              </label>
            ))}
            {fieldError(create.error, "scopes") && <div className="field-error">{fieldError(create.error, "scopes")}</div>}
          </fieldset>
          <Field label={t("dev.expiresAt")} optional error={fieldError(create.error, "expires_at")}>
            {(id) => <input id={id} type="date" value={expires} onChange={(e) => setExpires(e.target.value)} />}
          </Field>
        </form>
      )}
    </Modal>
  );
}

function WebhooksCard() {
  const api = useApi();
  const { t, lang } = useI18n();
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const [url, setUrl] = useState("");
  const [description, setDescription] = useState("");
  const [events, setEvents] = useState<string[]>(["message.delivered", "message.failed"]);
  const [created, setCreated] = useState<WebhookEndpointCreated | null>(null);
  const list = useQuery({ queryKey: ["webhooks"], queryFn: () => api.listWebhookEndpoints() });
  const create = useMutation({
    mutationFn: (input: WebhookEndpointInput) => api.createWebhookEndpoint(input),
    onSuccess: (w) => {
      setCreated(w);
      qc.invalidateQueries({ queryKey: ["webhooks"] });
    },
  });
  const close = () => {
    setOpen(false);
    setCreated(null);
    setUrl("");
    setDescription("");
    create.reset();
  };
  return (
    <Card title={t("dev.webhooks")} actions={<button className="btn" onClick={() => setOpen(true)}>{t("dev.newWebhook")}</button>}>
      <ErrorBanner error={list.error} />
      {list.isPending ? <Loading /> : list.data?.length === 0 ? <Empty /> : (
        <table className="table">
          <thead><tr><th>URL</th><th>{t("dev.webhookEvents")}</th><th>{t("common.status")}</th><th>{t("common.createdAt")}</th></tr></thead>
          <tbody>
            {list.data?.map((w) => (
              <tr key={w.id}>
                <td><span className="mono small">{w.url}</span>{w.description && <div className="small muted">{w.description}</div>}</td>
                <td>{w.events.map((e) => <code key={e} className="tag">{e}</code>)}</td>
                <td><Badge tone={w.status === "active" ? "success" : "neutral"}>{w.status}</Badge></td>
                <td>{formatDateTime(w.created_at, lang)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <Modal
        open={open}
        title={t("dev.newWebhook")}
        onClose={close}
        footer={created ? <button className="btn btn-primary" onClick={close}>{t("common.close")}</button> : (
          <>
            <button className="btn" type="button" onClick={close}>{t("common.cancel")}</button>
            <button className="btn btn-primary" type="submit" form="webhook-form" disabled={create.isPending}>{t("common.create")}</button>
          </>
        )}
      >
        {created ? <SecretReveal label={t("dev.signingSecret")} value={created.signing_secret} /> : (
          <form id="webhook-form" onSubmit={(e) => { e.preventDefault(); create.mutate({ url: url.trim(), description: description.trim() || undefined, events }); }}>
            <ErrorBanner error={create.error} />
            <Field label={t("dev.url")} error={fieldError(create.error, "url")}>
              {(id) => <input id={id} type="url" required value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://example.uz/hooks/engageflow" />}
            </Field>
            <Field label={t("dev.description")} optional>
              {(id) => <input id={id} value={description} onChange={(e) => setDescription(e.target.value)} />}
            </Field>
            <fieldset className="checks">
              <legend>{t("dev.webhookEvents")}</legend>
              {WEBHOOK_EVENTS.map((ev) => (
                <label key={ev}>
                  <input type="checkbox" checked={events.includes(ev)}
                    onChange={(e) => setEvents(e.target.checked ? [...events, ev] : events.filter((x) => x !== ev))} />
                  <code>{ev}</code>
                </label>
              ))}
            </fieldset>
          </form>
        )}
      </Modal>
    </Card>
  );
}
