import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { Link } from "react-router";
import { useApi } from "../api/context";
import type { EventInput } from "../api/types";
import { Card, Empty, ErrorBanner, Field, Loading, Modal, PageHeader, fieldError } from "../components/ui";
import { useI18n } from "../i18n";
import { formatDateTime } from "../lib/format";

export function EventsPage() {
  const api = useApi();
  const { t, lang } = useI18n();
  const [name, setName] = useState("");
  const [sending, setSending] = useState(false);
  const list = useInfiniteQuery({
    queryKey: ["events", { event_name: name }],
    queryFn: ({ pageParam }) => api.listEvents({ event_name: name || undefined, cursor: pageParam, limit: 25 }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next_cursor ?? undefined,
  });
  const rows = list.data?.pages.flatMap((p) => p.items) ?? [];
  return (
    <>
      <PageHeader title={t("events.title")} actions={<button className="btn btn-primary" onClick={() => setSending(true)}>{t("events.send")}</button>} />
      <Card>
        <div className="toolbar">
          <select aria-label={t("events.filterName")} value={name} onChange={(e) => setName(e.target.value)}>
            <option value="">{t("events.filterName")}</option>
            {["order.created", "order.paid", "cart.abandoned", "customer.signed_up"].map((n) => <option key={n} value={n}>{n}</option>)}
          </select>
        </div>
        <ErrorBanner error={list.error} />
        {list.isPending ? <Loading /> : rows.length === 0 ? <Empty /> : (
          <table className="table">
            <thead>
              <tr>
                <th>{t("events.name")}</th><th>{t("events.customer")}</th><th>{t("events.occurredAt")}</th>
                <th>{t("events.receivedAt")}</th><th>{t("events.properties")}</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((e) => (
                <tr key={e.id}>
                  <td className="mono" title={e.event_id}>{e.event_name}</td>
                  <td>{e.customer_id ? <Link to={`/customers/${e.customer_id}`}>{e.external_customer_id}</Link> : e.external_customer_id}</td>
                  <td>{formatDateTime(e.occurred_at, lang)}</td>
                  <td>{formatDateTime(e.received_at, lang)}</td>
                  <td className="mono small">{JSON.stringify(e.properties)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        {list.hasNextPage && <button className="btn" onClick={() => list.fetchNextPage()}>{t("common.loadMore")}</button>}
      </Card>
      <SendEventModal open={sending} onClose={() => setSending(false)} />
    </>
  );
}

function SendEventModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const api = useApi();
  const { t } = useI18n();
  const qc = useQueryClient();
  const [form, setForm] = useState(() => ({
    event_id: `order.created-ORD-${Math.floor(Math.random() * 90000 + 10000)}`,
    event_name: "order.created",
    external_customer_id: "customer-1001",
    properties: '{\n  "order_id": "ORD-1001",\n  "amount": 250000,\n  "currency": "UZS"\n}',
  }));
  const [jsonError, setJsonError] = useState<string | null>(null);
  const send = useMutation({
    mutationFn: (input: EventInput) => api.ingestEvent(input, input.event_id),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["events"] }),
  });
  const submit = (e: FormEvent) => {
    e.preventDefault();
    let properties: Record<string, unknown>;
    try {
      const parsed: unknown = JSON.parse(form.properties || "{}");
      if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) throw new Error();
      properties = parsed as Record<string, unknown>;
      setJsonError(null);
    } catch {
      setJsonError(t("events.invalidJson"));
      return;
    }
    send.mutate({
      event_id: form.event_id.trim(),
      event_name: form.event_name.trim(),
      external_customer_id: form.external_customer_id.trim(),
      occurred_at: new Date().toISOString(),
      properties,
    });
  };
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value });
  return (
    <Modal
      open={open}
      title={t("events.send")}
      onClose={() => { send.reset(); onClose(); }}
      footer={
        <>
          <button className="btn" type="button" onClick={() => { send.reset(); onClose(); }}>{t("common.close")}</button>
          <button className="btn btn-primary" type="submit" form="event-form" disabled={send.isPending}>{t("events.send")}</button>
        </>
      }
    >
      <form id="event-form" onSubmit={submit}>
        <p className="hint">{t("events.idempotencyHint")}</p>
        <ErrorBanner error={send.error} />
        {send.data && <div className="alert alert-success" role="status">{t("events.accepted", { id: send.data.id })}</div>}
        <Field label={t("events.eventId")} error={fieldError(send.error, "event_id")}>
          {(id) => <input id={id} className="mono" value={form.event_id} onChange={set("event_id")} />}
        </Field>
        <Field label={t("events.name")} error={fieldError(send.error, "event_name")}>
          {(id) => <input id={id} className="mono" value={form.event_name} onChange={set("event_name")} />}
        </Field>
        <Field label={t("events.customer")} error={fieldError(send.error, "external_customer_id")}>
          {(id) => <input id={id} value={form.external_customer_id} onChange={set("external_customer_id")} />}
        </Field>
        <Field label={t("events.properties")} error={jsonError ?? undefined}>
          {(id) => <textarea id={id} className="mono" rows={6} value={form.properties} onChange={set("properties")} />}
        </Field>
      </form>
    </Modal>
  );
}
