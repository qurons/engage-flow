import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { useApi } from "../api/context";
import type { Channel, TemplateInput } from "../api/types";
import { Badge, Card, Empty, ErrorBanner, Field, Loading, Modal, PageHeader, fieldError } from "../components/ui";
import { useI18n } from "../i18n";
import { smsSegments, templateVariables } from "../lib/domain";
import { formatDateTime } from "../lib/format";

export function TemplatesPage() {
  const api = useApi();
  const { t, lang } = useI18n();
  const [creating, setCreating] = useState(false);
  const list = useQuery({ queryKey: ["templates"], queryFn: () => api.listTemplates({ limit: 100 }) });
  return (
    <>
      <PageHeader title={t("templates.title")} actions={<button className="btn btn-primary" onClick={() => setCreating(true)}>{t("templates.new")}</button>} />
      <Card>
        <ErrorBanner error={list.error} />
        {list.isPending ? <Loading /> : list.data?.items.length === 0 ? <Empty /> : (
          <table className="table">
            <thead>
              <tr>
                <th>{t("common.name")}</th><th>{t("common.channel")}</th><th>{t("common.locale")}</th>
                <th>{t("templates.content")}</th><th>{t("templates.version")}</th><th>{t("common.createdAt")}</th>
              </tr>
            </thead>
            <tbody>
              {list.data?.items.map((tpl) => (
                <tr key={tpl.id}>
                  <td>{tpl.name}</td>
                  <td><Badge>{t(`channel.${tpl.channel}`)}</Badge></td>
                  <td>{tpl.locale}</td>
                  <td className="small">{tpl.content}</td>
                  <td>v{tpl.version}</td>
                  <td>{formatDateTime(tpl.created_at, lang)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Card>
      <TemplateModal open={creating} onClose={() => setCreating(false)} />
    </>
  );
}

function TemplateModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const api = useApi();
  const { t } = useI18n();
  const qc = useQueryClient();
  const [form, setForm] = useState<TemplateInput>({ name: "", channel: "sms", locale: "uz", content: "" });
  const create = useMutation({
    mutationFn: (input: TemplateInput) => api.createTemplate(input),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["templates"] });
      setForm({ name: "", channel: "sms", locale: "uz", content: "" });
      onClose();
    },
  });
  const vars = templateVariables(form.content);
  const parts = smsSegments(form.content);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    create.mutate(form);
  };
  return (
    <Modal
      open={open}
      title={t("templates.new")}
      onClose={onClose}
      footer={
        <>
          <button className="btn" type="button" onClick={onClose}>{t("common.cancel")}</button>
          <button className="btn btn-primary" type="submit" form="template-form" disabled={create.isPending}>{t("common.create")}</button>
        </>
      }
    >
      <form id="template-form" onSubmit={submit}>
        <ErrorBanner error={create.error} />
        <Field label={t("common.name")} error={fieldError(create.error, "name")}>
          {(id) => <input id={id} required value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />}
        </Field>
        <div className="row">
          <Field label={t("common.channel")}>
            {(id) => (
              <select id={id} value={form.channel} onChange={(e) => setForm({ ...form, channel: e.target.value as Channel })}>
                <option value="sms">SMS</option>
                <option value="telegram">Telegram</option>
              </select>
            )}
          </Field>
          <Field label={t("common.locale")}>
            {(id) => (
              <select id={id} value={form.locale} onChange={(e) => setForm({ ...form, locale: e.target.value })}>
                <option value="uz">{t("locale.uz")}</option>
                <option value="ru">{t("locale.ru")}</option>
              </select>
            )}
          </Field>
        </div>
        <Field label={t("templates.content")} hint={t("templates.contentHint")} error={fieldError(create.error, "content")}>
          {(id) => <textarea id={id} required rows={5} value={form.content} onChange={(e) => setForm({ ...form, content: e.target.value })} />}
        </Field>
        <div className="muted small">
          {form.channel === "sms" && <div>{t("templates.smsParts", { encoding: parts.encoding, units: parts.units, segments: parts.segments })}</div>}
          {vars.length > 0 && <div>{t("templates.variables")}: {vars.map((v) => <code key={v} className="tag">{v}</code>)}</div>}
        </div>
      </form>
    </Modal>
  );
}
