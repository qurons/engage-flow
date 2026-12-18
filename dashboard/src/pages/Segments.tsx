import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { useApi } from "../api/context";
import type { Segment, SegmentCondition, SegmentDefinition, SegmentInput, SegmentOperator } from "../api/types";
import { Card, Empty, ErrorBanner, Field, Loading, Modal, PageHeader, fieldError } from "../components/ui";
import { useI18n, type TFn } from "../i18n";
import { formatDateTime } from "../lib/format";

const FIELDS = ["attributes.city", "attributes.first_name", "attributes.orders_count", "locale", "tags"];
const OPS: SegmentOperator[] = ["eq", "neq", "contains", "exists"];

export function describeSegment(def: SegmentDefinition, t: TFn): string {
  if (def.conditions.length === 0) return t("segments.noConditions");
  const join = def.match === "all" ? " ∧ " : " ∨ ";
  return def.conditions
    .map((c) => `${c.field} ${t(`segments.op.${c.op}`)}${c.op === "exists" ? "" : ` "${c.value ?? ""}"`}`)
    .join(join);
}

export function SegmentsPage() {
  const api = useApi();
  const { t, lang } = useI18n();
  const [creating, setCreating] = useState(false);
  const list = useQuery({ queryKey: ["segments"], queryFn: () => api.listSegments({ limit: 100 }) });
  return (
    <>
      <PageHeader title={t("segments.title")} actions={<button className="btn btn-primary" onClick={() => setCreating(true)}>{t("segments.new")}</button>} />
      <Card>
        <ErrorBanner error={list.error} />
        {list.isPending ? <Loading /> : list.data?.items.length === 0 ? <Empty /> : (
          <table className="table">
            <thead><tr><th>{t("common.name")}</th><th>{t("segments.conditions")}</th><th>{t("common.createdAt")}</th></tr></thead>
            <tbody>
              {list.data?.items.map((s) => (
                <tr key={s.id}>
                  <td>{s.name}</td>
                  <td className="mono small">{describeSegment(s.definition, t)}</td>
                  <td>{formatDateTime(s.created_at, lang)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Card>
      <SegmentModal open={creating} onClose={() => setCreating(false)} />
    </>
  );
}

export function SegmentModal({ open, onClose, onCreated }: { open: boolean; onClose: () => void; onCreated?: (s: Segment) => void }) {
  const api = useApi();
  const { t } = useI18n();
  const qc = useQueryClient();
  const [name, setName] = useState("");
  const [match, setMatch] = useState<"all" | "any">("all");
  const [conds, setConds] = useState<SegmentCondition[]>([{ field: "attributes.city", op: "eq", value: "" }]);
  const create = useMutation({
    mutationFn: (input: SegmentInput) => api.createSegment(input),
    onSuccess: (s) => {
      qc.invalidateQueries({ queryKey: ["segments"] });
      onCreated?.(s);
      onClose();
    },
  });
  const update = (i: number, patch: Partial<SegmentCondition>) =>
    setConds(conds.map((c, j) => (j === i ? { ...c, ...patch } : c)));
  const submit = (e: FormEvent) => {
    e.preventDefault();
    create.mutate({
      name,
      definition: { match, conditions: conds.map((c) => (c.op === "exists" ? { field: c.field, op: c.op } : { ...c, value: c.value?.trim() ?? "" })) },
    });
  };
  return (
    <Modal
      open={open}
      title={t("segments.new")}
      onClose={onClose}
      footer={
        <>
          <button className="btn" type="button" onClick={onClose}>{t("common.cancel")}</button>
          <button className="btn btn-primary" type="submit" form="segment-form" disabled={create.isPending}>{t("common.create")}</button>
        </>
      }
    >
      <form id="segment-form" onSubmit={submit}>
        <ErrorBanner error={create.error} />
        <Field label={t("common.name")} error={fieldError(create.error, "name")}>
          {(id) => <input id={id} required value={name} onChange={(e) => setName(e.target.value)} />}
        </Field>
        <fieldset className="radios">
          <legend>{t("segments.conditions")}</legend>
          <label><input type="radio" checked={match === "all"} onChange={() => setMatch("all")} /> {t("segments.matchAll")}</label>
          <label><input type="radio" checked={match === "any"} onChange={() => setMatch("any")} /> {t("segments.matchAny")}</label>
        </fieldset>
        {conds.length === 0 && <p className="muted">{t("segments.noConditions")}</p>}
        {conds.map((c, i) => (
          <div className="row cond" key={i}>
            <select aria-label={t("segments.field")} value={c.field} onChange={(e) => update(i, { field: e.target.value })}>
              {FIELDS.map((f) => <option key={f} value={f}>{f}</option>)}
            </select>
            <select aria-label={t("segments.op")} value={c.op} onChange={(e) => update(i, { op: e.target.value as SegmentOperator })}>
              {OPS.map((o) => <option key={o} value={o}>{t(`segments.op.${o}`)}</option>)}
            </select>
            {c.op !== "exists" && (
              <input aria-label={t("segments.value")} value={c.value ?? ""} onChange={(e) => update(i, { value: e.target.value })} />
            )}
            <button type="button" className="btn btn-small" onClick={() => setConds(conds.filter((_, j) => j !== i))}>{t("segments.remove")}</button>
          </div>
        ))}
        <button type="button" className="btn btn-small" onClick={() => setConds([...conds, { field: "tags", op: "contains", value: "" }])}>
          + {t("segments.addCondition")}
        </button>
      </form>
    </Modal>
  );
}
