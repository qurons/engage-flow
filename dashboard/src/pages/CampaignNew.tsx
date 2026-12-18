import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Link, useNavigate } from "react-router";
import { useApi } from "../api/context";
import type { CampaignInput, Channel, ConsentPurpose } from "../api/types";
import { Card, ErrorBanner, Field, Loading, PageHeader, fieldError } from "../components/ui";
import { useI18n, type MessageKey } from "../i18n";
import { describeSegment, SegmentModal } from "./Segments";

const STEPS: MessageKey[] = [
  "campaigns.wizard.type", "campaigns.wizard.channel", "campaigns.wizard.audience",
  "campaigns.wizard.template", "campaigns.wizard.schedule",
];

/**
 * Campaign creation flow from 03_PRD §8 (steps 1–4 and 8). It ends in a draft; preview,
 * consent review, cost and launch (steps 5–7, 9) happen on the campaign page.
 */
export function CampaignNewPage() {
  const api = useApi();
  const { t } = useI18n();
  const qc = useQueryClient();
  const navigate = useNavigate();
  const [step, setStep] = useState(0);
  const [newSegment, setNewSegment] = useState(false);
  const [name, setName] = useState("");
  const [purpose, setPurpose] = useState<ConsentPurpose>("marketing");
  const [channel, setChannel] = useState<Channel>("sms");
  const [segmentId, setSegmentId] = useState("");
  const [locale, setLocale] = useState("uz");
  const [templateId, setTemplateId] = useState("");
  const [when, setWhen] = useState<"now" | "later">("now");
  const [scheduledAt, setScheduledAt] = useState("");

  const segments = useQuery({ queryKey: ["segments"], queryFn: () => api.listSegments({ limit: 100 }) });
  const templates = useQuery({ queryKey: ["templates"], queryFn: () => api.listTemplates({ limit: 100 }) });
  const matchingTemplates = (templates.data?.items ?? []).filter((x) => x.channel === channel && x.locale === locale && x.status === "active");
  const template = matchingTemplates.find((x) => x.id === templateId);

  const create = useMutation({
    mutationFn: (input: CampaignInput) => api.createCampaign(input),
    onSuccess: (c) => {
      qc.invalidateQueries({ queryKey: ["campaigns"] });
      navigate(`/campaigns/${c.id}`);
    },
  });

  const canNext = [
    name.trim().length > 0,
    true,
    segmentId !== "",
    template !== undefined,
    when === "now" || scheduledAt !== "",
  ][step];

  const submit = () =>
    create.mutate({
      name: name.trim(), purpose, channel, segment_id: segmentId, template_id: templateId, locale,
      scheduled_at: when === "later" && scheduledAt ? new Date(scheduledAt).toISOString() : null,
    });

  return (
    <>
      <div className="crumbs"><Link to="/campaigns">{t("campaigns.title")}</Link> /</div>
      <PageHeader title={t("campaigns.new")} />
      <ol className="steps" aria-label={t("campaigns.new")}>
        {STEPS.map((s, i) => (
          <li key={s} className={i === step ? "current" : i < step ? "done" : ""} aria-current={i === step ? "step" : undefined}>
            <span className="step-n">{i + 1}</span> {t(s)}
          </li>
        ))}
      </ol>
      <Card>
        <form onSubmit={(e) => { e.preventDefault(); if (!canNext) return; if (step < STEPS.length - 1) setStep(step + 1); else submit(); }}>
          <ErrorBanner error={create.error} />
          {step === 0 && (
            <>
              <Field label={t("common.name")} error={fieldError(create.error, "name")}>
                {(id) => <input id={id} autoFocus required value={name} onChange={(e) => setName(e.target.value)} />}
              </Field>
              <fieldset className="radios">
                <legend>{t("campaigns.wizard.type")}</legend>
                {(["marketing", "transactional"] as const).map((p) => (
                  <label key={p}><input type="radio" name="purpose" checked={purpose === p} onChange={() => setPurpose(p)} /> {t(`purpose.${p}`)}</label>
                ))}
                <p className="hint">{t("campaigns.purposeHint")}</p>
              </fieldset>
            </>
          )}
          {step === 1 && (
            <fieldset className="radios">
              <legend>{t("common.channel")}</legend>
              {(["sms", "telegram"] as const).map((c) => (
                <label key={c}><input type="radio" name="channel" checked={channel === c} onChange={() => { setChannel(c); setTemplateId(""); }} /> {t(`channel.${c}`)}</label>
              ))}
            </fieldset>
          )}
          {step === 2 && (
            segments.isPending ? <Loading /> : (
              <fieldset className="radios">
                <legend>{t("campaigns.segment")}</legend>
                {segments.data?.items.map((s) => (
                  <label key={s.id} className="option-card">
                    <input type="radio" name="segment" checked={segmentId === s.id} onChange={() => setSegmentId(s.id)} />
                    <span><strong>{s.name}</strong><br /><span className="mono small muted">{describeSegment(s.definition, t)}</span></span>
                  </label>
                ))}
                <button type="button" className="btn btn-small" onClick={() => setNewSegment(true)}>+ {t("segments.new")}</button>
              </fieldset>
            )
          )}
          {step === 3 && (
            <>
              <Field label={t("common.locale")}>
                {(id) => (
                  <select id={id} value={locale} onChange={(e) => { setLocale(e.target.value); setTemplateId(""); }}>
                    <option value="uz">{t("locale.uz")}</option>
                    <option value="ru">{t("locale.ru")}</option>
                  </select>
                )}
              </Field>
              {templates.isPending ? <Loading /> : matchingTemplates.length === 0 ? (
                <p className="alert alert-warning">{t("campaigns.noTemplates")} <Link to="/templates">{t("nav.templates")}</Link></p>
              ) : (
                <fieldset className="radios">
                  <legend>{t("campaigns.wizard.template")}</legend>
                  {matchingTemplates.map((x) => (
                    <label key={x.id} className="option-card">
                      <input type="radio" name="template" checked={templateId === x.id} onChange={() => setTemplateId(x.id)} />
                      <span><strong>{x.name}</strong><br /><span className="small">{x.content}</span></span>
                    </label>
                  ))}
                </fieldset>
              )}
            </>
          )}
          {step === 4 && (
            <fieldset className="radios">
              <legend>{t("campaigns.wizard.schedule")}</legend>
              <label><input type="radio" name="when" checked={when === "now"} onChange={() => setWhen("now")} /> {t("campaigns.sendNow")}</label>
              <label><input type="radio" name="when" checked={when === "later"} onChange={() => setWhen("later")} /> {t("campaigns.scheduleAt")}</label>
              {when === "later" && (
                <Field label={t("campaigns.scheduledAt")} error={fieldError(create.error, "scheduled_at")}>
                  {(id) => <input id={id} type="datetime-local" value={scheduledAt} onChange={(e) => setScheduledAt(e.target.value)} />}
                </Field>
              )}
            </fieldset>
          )}
          <div className="form-actions">
            {step > 0 && <button type="button" className="btn" onClick={() => setStep(step - 1)}>{t("common.back")}</button>}
            <button type="submit" className="btn btn-primary" disabled={!canNext || create.isPending}>
              {step < STEPS.length - 1 ? t("common.next") : t("campaigns.createDraft")}
            </button>
          </div>
        </form>
      </Card>
      <SegmentModal open={newSegment} onClose={() => setNewSegment(false)} onCreated={(s) => setSegmentId(s.id)} />
    </>
  );
}
