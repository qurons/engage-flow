import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { Link, useNavigate } from "react-router";
import { useApi } from "../api/context";
import type { CustomerInput } from "../api/types";
import { Card, Empty, ErrorBanner, Field, Loading, Modal, PageHeader, fieldError } from "../components/ui";
import { useI18n } from "../i18n";
import { maskPhone } from "../lib/domain";
import { formatDateTime } from "../lib/format";

export function CustomersPage() {
  const api = useApi();
  const { t, lang } = useI18n();
  const [q, setQ] = useState("");
  const [search, setSearch] = useState("");
  const [creating, setCreating] = useState(false);
  const list = useInfiniteQuery({
    queryKey: ["customers", search],
    queryFn: ({ pageParam }) => api.listCustomers({ q: search, cursor: pageParam, limit: 20 }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next_cursor ?? undefined,
  });
  const rows = list.data?.pages.flatMap((p) => p.items) ?? [];

  return (
    <>
      <PageHeader
        title={t("customers.title")}
        actions={<button className="btn btn-primary" onClick={() => setCreating(true)}>{t("customers.new")}</button>}
      />
      <Card>
        <form className="toolbar" role="search" onSubmit={(e) => { e.preventDefault(); setSearch(q.trim()); }}>
          <input
            type="search"
            aria-label={t("common.search")}
            placeholder={t("customers.searchPlaceholder")}
            value={q}
            onChange={(e) => setQ(e.target.value)}
          />
          <button className="btn" type="submit">{t("common.search")}</button>
        </form>
        <ErrorBanner error={list.error} />
        {list.isPending ? <Loading /> : rows.length === 0 ? <Empty /> : (
          <table className="table">
            <thead>
              <tr>
                <th>{t("customers.externalId")}</th>
                <th>{t("customers.firstName")}</th>
                <th>{t("customers.phone")}</th>
                <th>{t("common.locale")}</th>
                <th>{t("customers.tags")}</th>
                <th>{t("common.createdAt")}</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((c) => (
                <tr key={c.id}>
                  <td><Link to={`/customers/${c.id}`}>{c.external_id ?? c.id}</Link></td>
                  <td>{String(c.attributes.first_name ?? "—")}</td>
                  <td className="mono">{maskPhone(c.phone_e164)}</td>
                  <td>{c.locale ?? "—"}</td>
                  <td>{c.tags.map((tag) => <span key={tag} className="tag">{tag}</span>)}</td>
                  <td>{formatDateTime(c.created_at, lang)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        {list.hasNextPage && (
          <button className="btn" disabled={list.isFetchingNextPage} onClick={() => list.fetchNextPage()}>
            {t("common.loadMore")}
          </button>
        )}
      </Card>
      <NewCustomerModal open={creating} onClose={() => setCreating(false)} />
    </>
  );
}

export function parseTags(s: string): string[] {
  return [...new Set(s.split(",").map((x) => x.trim()).filter(Boolean))];
}

function NewCustomerModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const api = useApi();
  const { t } = useI18n();
  const qc = useQueryClient();
  const navigate = useNavigate();
  const [form, setForm] = useState({ external_id: "", phone_e164: "", telegram_chat_id: "", locale: "uz", first_name: "", city: "", tags: "" });
  const create = useMutation({
    mutationFn: (input: CustomerInput) => api.createCustomer(input),
    onSuccess: (c) => {
      qc.invalidateQueries({ queryKey: ["customers"] });
      onClose();
      navigate(`/customers/${c.id}`);
    },
  });
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value });

  const submit = (e: FormEvent) => {
    e.preventDefault();
    const attributes: Record<string, string> = {};
    if (form.first_name.trim()) attributes.first_name = form.first_name.trim();
    if (form.city.trim()) attributes.city = form.city.trim();
    create.mutate({
      external_id: form.external_id.trim() || undefined,
      phone_e164: form.phone_e164.replace(/[\s()-]/g, "") || undefined,
      telegram_chat_id: form.telegram_chat_id.trim() || undefined,
      locale: form.locale,
      attributes,
      tags: parseTags(form.tags),
    });
  };

  return (
    <Modal
      open={open}
      title={t("customers.new")}
      onClose={onClose}
      footer={
        <>
          <button className="btn" type="button" onClick={onClose}>{t("common.cancel")}</button>
          <button className="btn btn-primary" type="submit" form="new-customer" disabled={create.isPending}>{t("common.create")}</button>
        </>
      }
    >
      <form id="new-customer" onSubmit={submit}>
        <ErrorBanner error={create.error} />
        <Field label={t("customers.externalId")} error={fieldError(create.error, "external_id")}>
          {(id) => <input id={id} value={form.external_id} onChange={set("external_id")} placeholder="customer-1001" />}
        </Field>
        <Field label={t("customers.phone")} hint="+998901234567" error={fieldError(create.error, "phone_e164")}>
          {(id) => <input id={id} type="tel" value={form.phone_e164} onChange={set("phone_e164")} placeholder="+998901234567" />}
        </Field>
        <Field label={t("customers.telegram")} optional>
          {(id) => <input id={id} value={form.telegram_chat_id} onChange={set("telegram_chat_id")} />}
        </Field>
        <div className="row">
          <Field label={t("customers.firstName")} optional>
            {(id) => <input id={id} value={form.first_name} onChange={set("first_name")} />}
          </Field>
          <Field label={t("customers.city")} optional>
            {(id) => <input id={id} value={form.city} onChange={set("city")} />}
          </Field>
        </div>
        <div className="row">
          <Field label={t("common.locale")}>
            {(id) => (
              <select id={id} value={form.locale} onChange={set("locale")}>
                <option value="uz">{t("locale.uz")}</option>
                <option value="ru">{t("locale.ru")}</option>
              </select>
            )}
          </Field>
          <Field label={t("customers.tags")} hint={t("customers.tagsHint")} optional>
            {(id) => <input id={id} value={form.tags} onChange={set("tags")} placeholder="vip, new" />}
          </Field>
        </div>
      </form>
    </Modal>
  );
}
