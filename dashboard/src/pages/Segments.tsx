import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { useApi } from "../api/context";
import type { Segment, SegmentCondition, SegmentDefinition, SegmentInput, SegmentOperator } from "../api/types";
import { Card, Empty, ErrorBanner, Field, Loading, Modal, PageHeader, fieldError } from "../components/ui";
import { useI18n, type TFn } from "../i18n";
import { isGroup } from "../lib/domain";
import { formatDateTime } from "../lib/format";

/** Fields and operators the builder offers; the API accepts more (nested groups, events, dates). */
const OPS_BY_FIELD: Record<string, SegmentOperator[]> = {
  "attributes.city": ["eq", "neq", "contains", "exists", "not_exists"],
  "attributes.first_name": ["eq", "neq", "contains", "exists", "not_exists"],
  "attributes.orders_count": ["gt", "gte", "lt", "lte", "eq", "exists"],
  locale: ["eq", "neq"],
  tag: ["has", "not_has"],
  external_id: ["exists", "not_exists"],
};
const FIELDS = Object.keys(OPS_BY_FIELD);
const NO_VALUE: SegmentOperator[] = ["exists", "not_exists"];
const NUMERIC: SegmentOperator[] = ["gt", "gte", "lt", "lte"];

export function describeSegment(def: SegmentDefinition, t: TFn, nested = false): string {
  if (def.conditions.length === 0) return t("segments.noConditions");
  const join = (def.match ?? "all") === "all" ? " ∧ " : " ∨ ";
  const text = def.conditions
    .map((c) => {
      if (isGroup(c)) return describeSegment(c, t, true);
      const value = NO_VALUE.includes(c.op) ? "" : ` ${JSON.stringify(c.value ?? "")}`;
      const days = c.within_days ? ` (${t("segments.withinDays", { days: c.within_days })})` : "";
      return `${c.field} ${t(`segments.op.${c.op}`)}${value}${days}`;
    })
    .join(join);
  return nested ? `(${text})` : text;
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
            <thead><tr><th>{t("common.name")}</th><th>{t("segments.conditions")}</th><th>{t("segments.version")}</th><th>{t("common.createdAt")}</th></tr></thead>
            <tbody>
              {list.data?.items.map((s) => (
                <tr key={s.id}>
                  <td>{s.name}</td>
                  <td className="mono small">{describeSegment(s.definition, t)}</td>
                  <td>v{s.version}</td>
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
  const [conds, setConds] = useState<{ field: string; op: SegmentOperator; value: string }[]>([
    { field: "attributes.city", op: "eq", value: "" },
  ]);
  const create = useMutation({
    mutationFn: (input: SegmentInput) => api.createSegment(input),
    onSuccess: (s) => {
      qc.invalidateQueries({ queryKey: ["segments"] });
      onCreated?.(s);
      onClose();
    },
  });
  const update = (i: number, patch: Partial<(typeof conds)[number]>) =>
    setConds(conds.map((c, j) => {
      if (j !== i) return c;
      const next = { ...c, ...patch };
      if (patch.field && !OPS_BY_FIELD[patch.field]!.includes(next.op)) next.op = OPS_BY_FIELD[patch.field]![0]!;
      return next;
    }));
  const toCondition = (c: (typeof conds)[number]): SegmentCondition => {
    if (NO_VALUE.includes(c.op)) return { field: c.field, op: c.op };
    const v = c.value.trim();
    return { field: c.field, op: c.op, value: NUMERIC.includes(c.op) && v !== "" && !Number.isNaN(Number(v)) ? Number(v) : v };
  };
  const submit = (e: FormEvent) => {
    e.preventDefault();
    create.mutate({
      name,
      definition: { match, conditions: conds.map(toCondition) },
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
              {OPS_BY_FIELD[c.field]!.map((o) => <option key={o} value={o}>{t(`segments.op.${o}`)}</option>)}
            </select>
            {!NO_VALUE.includes(c.op) && (
              <input aria-label={t("segments.value")} inputMode={NUMERIC.includes(c.op) ? "numeric" : undefined}
                value={c.value} onChange={(e) => update(i, { value: e.target.value })} />
            )}
            <button type="button" className="btn btn-small" onClick={() => setConds(conds.filter((_, j) => j !== i))}>{t("segments.remove")}</button>
          </div>
        ))}
        <button type="button" className="btn btn-small" onClick={() => setConds([...conds, { field: "tag", op: "has", value: "" }])}>
          + {t("segments.addCondition")}
        </button>
      </form>
    </Modal>
  );
}
