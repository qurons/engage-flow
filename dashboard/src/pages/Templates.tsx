import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { useApi } from "../api/context";
import type { Channel, ConsentPurpose, Template, TemplateInput } from "../api/types";
import { Badge, Card, Empty, ErrorBanner, Field, Loading, Modal, PageHeader, fieldError } from "../components/ui";
import { useI18n } from "../i18n";
import { invalidVariableRoots, smsSegments, templateVariables } from "../lib/domain";
import { formatDateTime } from "../lib/format";

const LOCALES = ["uz", "ru"] as const;

export function TemplatesPage() {
  const api = useApi();
  const { t, lang } = useI18n();
  const qc = useQueryClient();
  const [editing, setEditing] = useState<Template | "new" | null>(null);
  const [archiving, setArchiving] = useState<Template | null>(null);
  const list = useQuery({ queryKey: ["templates"], queryFn: () => api.listTemplates({ limit: 100 }) });
  const archive = useMutation({
    mutationFn: (id: string) => api.archiveTemplate(id),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["templates"] });
      setArchiving(null);
    },
  });
  return (
    <>
      <PageHeader title={t("templates.title")} actions={<button className="btn btn-primary" onClick={() => setEditing("new")}>{t("templates.new")}</button>} />
      <Card>
        <ErrorBanner error={list.error} />
        {list.isPending ? <Loading /> : list.data?.items.length === 0 ? <Empty /> : (
          <table className="table">
            <thead>
              <tr>
                <th>{t("common.name")}</th><th>{t("common.channel")}</th><th>{t("campaigns.wizard.type")}</th>
                <th>{t("templates.locales")}</th><th>{t("templates.content")}</th><th>{t("templates.version")}</th>
                <th>{t("common.createdAt")}</th><th><span className="sr-only">{t("common.actions")}</span></th>
              </tr>
            </thead>
            <tbody>
              {list.data?.items.map((tpl) => {
                const locales = Object.keys(tpl.current?.contents ?? {});
                return (
                  <tr key={tpl.id}>
                    <td>{tpl.name}</td>
                    <td><Badge>{t(`channel.${tpl.channel}`)}</Badge></td>
                    <td>{t(`purpose.${tpl.purpose}`)}</td>
                    <td>{locales.map((l) => <span key={l} className="tag">{l === tpl.current?.default_locale ? <strong>{l}</strong> : l}</span>)}</td>
                    <td className="small">{tpl.content}</td>
                    <td>v{tpl.version}</td>
                    <td>{formatDateTime(tpl.created_at, lang)}</td>
                    <td className="nowrap">
                      <button className="btn btn-small" onClick={() => setEditing(tpl)}>{t("templates.newVersion")}</button>{" "}
                      <button className="btn btn-small btn-danger-outline" onClick={() => setArchiving(tpl)}>{t("templates.archive")}</button>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </Card>
      {editing && <TemplateModal template={editing === "new" ? null : editing} onClose={() => setEditing(null)} />}
      <Modal
        open={!!archiving}
        title={t("templates.archive")}
        onClose={() => setArchiving(null)}
        footer={
          <>
            <button className="btn" onClick={() => setArchiving(null)}>{t("common.cancel")}</button>
            <button className="btn btn-danger" disabled={archive.isPending} onClick={() => archiving && archive.mutate(archiving.id)}>{t("templates.archive")}</button>
          </>
        }
      >
        <ErrorBanner error={archive.error} />
        <p>{t("templates.archiveConfirm", { name: archiving?.name ?? "" })}</p>
      </Modal>
    </>
  );
}

/** Creates a template, or (with `template`) a new immutable version of it. */
function TemplateModal({ template, onClose }: { template: Template | null; onClose: () => void }) {
  const api = useApi();
  const { t } = useI18n();
  const qc = useQueryClient();
  const [name, setName] = useState(template?.name ?? "");
  const [channel, setChannel] = useState<Channel>(template?.channel ?? "sms");
  const [purpose, setPurpose] = useState<ConsentPurpose>(template?.purpose ?? "marketing");
  const [defaultLocale, setDefaultLocale] = useState(template?.current?.default_locale ?? "uz");
  const [contents, setContents] = useState<Record<string, string>>(() => ({ uz: "", ru: "", ...(template?.current?.contents ?? {}) }));
  const save = useMutation({
    mutationFn: (input: TemplateInput) =>
      template
        ? api.addTemplateVersion(template.id, { default_locale: input.default_locale, contents: input.contents })
        : api.createTemplate(input),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["templates"] });
      onClose();
    },
  });
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const filled = Object.fromEntries(Object.entries(contents).filter(([, body]) => body.trim() !== ""));
    save.mutate({ name, channel, purpose, default_locale: defaultLocale, contents: filled });
  };
  const title = template ? `${t("templates.newVersion")}: ${template.name} (v${template.latest_version + 1})` : t("templates.new");
  return (
    <Modal
      open
      title={title}
      onClose={onClose}
      footer={
        <>
          <button className="btn" type="button" onClick={onClose}>{t("common.cancel")}</button>
          <button className="btn btn-primary" type="submit" form="template-form" disabled={save.isPending}>{t("common.save")}</button>
        </>
      }
    >
      <form id="template-form" onSubmit={submit}>
        {template && <p className="hint">{t("templates.newVersionHint")}</p>}
        <ErrorBanner error={save.error} />
        {!template && (
          <>
            <Field label={t("common.name")} error={fieldError(save.error, "name")}>
              {(id) => <input id={id} required value={name} onChange={(e) => setName(e.target.value)} />}
            </Field>
            <div className="row">
              <Field label={t("common.channel")}>
                {(id) => (
                  <select id={id} value={channel} onChange={(e) => setChannel(e.target.value as Channel)}>
                    <option value="sms">SMS</option>
                    <option value="telegram">Telegram</option>
                  </select>
                )}
              </Field>
              <Field label={t("campaigns.wizard.type")} hint={t("templates.purposeHint")}>
                {(id) => (
                  <select id={id} value={purpose} onChange={(e) => setPurpose(e.target.value as ConsentPurpose)}>
                    <option value="marketing">{t("purpose.marketing")}</option>
                    <option value="transactional">{t("purpose.transactional")}</option>
                  </select>
                )}
              </Field>
            </div>
          </>
        )}
        <Field label={t("templates.defaultLocale")} hint={t("templates.defaultLocaleHint")} error={fieldError(save.error, "default_locale")}>
          {(id) => (
            <select id={id} value={defaultLocale} onChange={(e) => setDefaultLocale(e.target.value)}>
              {LOCALES.map((l) => <option key={l} value={l}>{t(`locale.${l}`)}</option>)}
            </select>
          )}
        </Field>
        <p className="hint">{t("templates.contentHint")}</p>
        {LOCALES.map((l) => {
          const body = contents[l] ?? "";
          const parts = smsSegments(body);
          const vars = templateVariables(body);
          const bad = invalidVariableRoots(body);
          return (
            <Field key={l} label={t("templates.contentFor", { locale: t(`locale.${l}`) })} optional={l !== defaultLocale}
              error={fieldError(save.error, `contents.${l}`) ?? (bad.length ? t("templates.badRoot", { vars: bad.join(", ") }) : undefined)}>
              {(id) => (
                <>
                  <textarea id={id} rows={4} required={l === defaultLocale} value={body}
                    onChange={(e) => setContents({ ...contents, [l]: e.target.value })} />
                  {body && (
                    <div className="muted small">
                      {channel === "sms" && <span>{t("templates.smsParts", { encoding: parts.encoding, units: parts.units, segments: parts.segments })} </span>}
                      {vars.length > 0 && <span>· {vars.map((v) => <code key={v} className="tag">{v}</code>)}</span>}
                    </div>
                  )}
                </>
              )}
            </Field>
          );
        })}
        {fieldError(save.error, "contents") && <div className="field-error">{fieldError(save.error, "contents")}</div>}
      </form>
    </Modal>
  );
}
