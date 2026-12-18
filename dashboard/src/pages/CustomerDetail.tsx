import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { Link, useParams } from "react-router";
import { useApi } from "../api/context";
import { ApiError } from "../api/errors";
import type { ConsentChannel, ConsentInput, ConsentPurpose, ConsentRecord, ConsentStatus } from "../api/types";
import { Badge, Card, Empty, ErrorBanner, Field, Loading, PageHeader, fieldError } from "../components/ui";
import { useI18n } from "../i18n";
import { formatDateTime } from "../lib/format";

const CHANNELS: ConsentChannel[] = ["sms", "telegram", "email", "push"];
const PURPOSES: ConsentPurpose[] = ["marketing", "transactional"];

/** The newest record per (channel, purpose) is the current state; history stays untouched. */
export function currentConsent(records: ConsentRecord[]): Map<string, ConsentRecord> {
  const out = new Map<string, ConsentRecord>();
  const sorted = [...records].sort((a, b) => b.recorded_at.localeCompare(a.recorded_at));
  for (const r of sorted) {
    const k = `${r.channel}:${r.purpose}`;
    if (!out.has(k)) out.set(k, r);
  }
  return out;
}

export function CustomerDetailPage() {
  const { id = "" } = useParams();
  const api = useApi();
  const { t, lang } = useI18n();
  const customer = useQuery({ queryKey: ["customer", id], queryFn: () => api.getCustomer(id) });
  const consents = useQuery({ queryKey: ["customer", id, "consents"], queryFn: () => api.listConsents(id) });
  const events = useQuery({ queryKey: ["events", { customer_id: id }], queryFn: () => api.listEvents({ customer_id: id, limit: 10 }) });

  if (customer.isPending) return <Loading />;
  if (customer.error) {
    const nf = customer.error instanceof ApiError && customer.error.code === "RESOURCE_NOT_FOUND";
    return nf ? <Empty>{t("customers.notFound")}</Empty> : <ErrorBanner error={customer.error} />;
  }
  const c = customer.data;
  const current = currentConsent(consents.data ?? []);

  return (
    <>
      <div className="crumbs"><Link to="/customers">{t("customers.title")}</Link> /</div>
      <PageHeader title={String(c.attributes.first_name ?? c.external_id ?? c.id)} />
      <div className="grid-2">
        <Card title={t("customers.profile")}>
          <dl className="dl">
            <dt>ID</dt><dd className="mono">{c.id}</dd>
            <dt>{t("customers.externalId")}</dt><dd>{c.external_id ?? "—"}</dd>
            <dt>{t("customers.phone")}</dt><dd className="mono">{c.phone_e164 ?? "—"}</dd>
            <dt>{t("customers.telegram")}</dt><dd className="mono">{c.telegram_chat_id ?? "—"}</dd>
            <dt>{t("common.locale")}</dt><dd>{c.locale ?? "—"}</dd>
            <dt>{t("customers.tags")}</dt><dd>{c.tags.length ? c.tags.map((tag) => <span key={tag} className="tag">{tag}</span>) : "—"}</dd>
            <dt>{t("common.createdAt")}</dt><dd>{formatDateTime(c.created_at, lang)}</dd>
          </dl>
          <h3>{t("customers.attributes")}</h3>
          <dl className="dl">
            {Object.entries(c.attributes).map(([k, v]) => (
              <div key={k} className="dl-row"><dt className="mono">{k}</dt><dd>{String(v)}</dd></div>
            ))}
          </dl>
        </Card>
        <Card title={t("customers.consentCurrent")}>
          {consents.isPending ? <Loading /> : (
            <table className="table">
              <thead>
                <tr><th>{t("common.channel")}</th>{PURPOSES.map((p) => <th key={p}>{t(`purpose.${p}`)}</th>)}</tr>
              </thead>
              <tbody>
                {CHANNELS.map((ch) => (
                  <tr key={ch}>
                    <th scope="row">{t(`channel.${ch}`)}</th>
                    {PURPOSES.map((p) => {
                      const r = current.get(`${ch}:${p}`);
                      return (
                        <td key={p}>
                          {r ? <Badge tone={r.status === "granted" ? "success" : "danger"}>{t(`consent.${r.status}`)}</Badge>
                            : <span className="muted">{t("customers.noConsent")}</span>}
                        </td>
                      );
                    })}
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          <RecordConsentForm customerId={id} />
        </Card>
      </div>
      <Card title={t("customers.consentHistory")}>
        <ErrorBanner error={consents.error} />
        {(consents.data ?? []).length === 0 ? <Empty /> : (
          <table className="table">
            <thead>
              <tr>
                <th>{t("customers.recordedAt")}</th><th>{t("common.channel")}</th><th>{t("customers.consent")}</th>
                <th>{t("common.status")}</th><th>{t("customers.consentSource")}</th><th>{t("customers.evidence")}</th>
              </tr>
            </thead>
            <tbody>
              {consents.data?.map((r) => (
                <tr key={r.id}>
                  <td>{formatDateTime(r.recorded_at, lang)}</td>
                  <td>{t(`channel.${r.channel}`)}</td>
                  <td>{t(`purpose.${r.purpose}`)}</td>
                  <td><Badge tone={r.status === "granted" ? "success" : "danger"}>{t(`consent.${r.status}`)}</Badge></td>
                  <td className="mono">{r.source}</td>
                  <td className="mono">{r.evidence_ref ?? "—"}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Card>
      <Card title={t("customers.events")}>
        {events.isPending ? <Loading /> : (events.data?.items.length ?? 0) === 0 ? <Empty /> : (
          <table className="table">
            <thead><tr><th>{t("events.name")}</th><th>{t("events.occurredAt")}</th><th>{t("events.properties")}</th></tr></thead>
            <tbody>
              {events.data?.items.map((e) => (
                <tr key={e.id}>
                  <td className="mono">{e.event_name}</td>
                  <td>{formatDateTime(e.occurred_at, lang)}</td>
                  <td className="mono small">{JSON.stringify(e.properties)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Card>
    </>
  );
}

function RecordConsentForm({ customerId }: { customerId: string }) {
  const api = useApi();
  const { t } = useI18n();
  const qc = useQueryClient();
  const [form, setForm] = useState<{ channel: ConsentChannel; purpose: ConsentPurpose; status: ConsentStatus; source: string; evidence_ref: string }>(
    { channel: "sms", purpose: "marketing", status: "granted", source: "", evidence_ref: "" },
  );
  const record = useMutation({
    mutationFn: (input: ConsentInput) => api.recordConsent(customerId, input),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["customer", customerId, "consents"] });
      setForm((f) => ({ ...f, source: "", evidence_ref: "" }));
    },
  });
  const submit = (e: FormEvent) => {
    e.preventDefault();
    record.mutate({ ...form, source: form.source.trim(), evidence_ref: form.evidence_ref.trim() || undefined });
  };
  return (
    <form className="subform" onSubmit={submit}>
      <h3>{t("customers.recordConsent")}</h3>
      <ErrorBanner error={record.error} />
      <div className="row">
        <Field label={t("common.channel")}>
          {(id) => (
            <select id={id} value={form.channel} onChange={(e) => setForm({ ...form, channel: e.target.value as ConsentChannel })}>
              {CHANNELS.map((c) => <option key={c} value={c}>{t(`channel.${c}`)}</option>)}
            </select>
          )}
        </Field>
        <Field label={t("customers.consent")}>
          {(id) => (
            <select id={id} value={form.purpose} onChange={(e) => setForm({ ...form, purpose: e.target.value as ConsentPurpose })}>
              {PURPOSES.map((p) => <option key={p} value={p}>{t(`purpose.${p}`)}</option>)}
            </select>
          )}
        </Field>
        <Field label={t("common.status")}>
          {(id) => (
            <select id={id} value={form.status} onChange={(e) => setForm({ ...form, status: e.target.value as ConsentStatus })}>
              <option value="granted">{t("consent.granted")}</option>
              <option value="revoked">{t("consent.revoked")}</option>
            </select>
          )}
        </Field>
      </div>
      <div className="row">
        <Field label={t("customers.consentSource")} hint={t("customers.consentSourceHint")} error={fieldError(record.error, "source")}>
          {(id) => <input id={id} required value={form.source} onChange={(e) => setForm({ ...form, source: e.target.value })} />}
        </Field>
        <Field label={t("customers.evidence")} optional>
          {(id) => <input id={id} value={form.evidence_ref} onChange={(e) => setForm({ ...form, evidence_ref: e.target.value })} />}
        </Field>
      </div>
      <button className="btn btn-primary" type="submit" disabled={record.isPending}>{t("customers.recordConsent")}</button>
    </form>
  );
}
