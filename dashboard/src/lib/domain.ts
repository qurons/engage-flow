import type { Customer, SegmentCondition, SegmentDefinition } from "../api/types";

const VAR_RE = /\{\{\s*([a-zA-Z_][a-zA-Z0-9_.]*)\s*\}\}/g;

/** Variable names used by a template, in first-use order. */
export function templateVariables(content: string): string[] {
  const out: string[] = [];
  for (const m of content.matchAll(VAR_RE)) {
    const name = m[1]!;
    if (!out.includes(name)) out.push(name);
  }
  return out;
}

/**
 * Safe interpolation: only {{name}} lookups against customer attributes (plus `locale`, `external_id`),
 * no expressions. Missing values render as empty strings and are reported.
 */
export function renderTemplate(
  content: string,
  customer: Pick<Customer, "attributes" | "locale" | "external_id">,
): { text: string; missing: string[] } {
  const missing: string[] = [];
  const text = content.replace(VAR_RE, (_all, name: string) => {
    const key = name.startsWith("attributes.") ? name.slice("attributes.".length) : name;
    // Own properties only: `{{constructor}}` must not reach Object.prototype.
    let value: unknown = Object.hasOwn(customer.attributes, key) ? customer.attributes[key] : undefined;
    if (value === undefined && key === "locale") value = customer.locale;
    if (value === undefined && key === "external_id") value = customer.external_id;
    if (value === undefined || value === null || value === "") {
      if (!missing.includes(name)) missing.push(name);
      return "";
    }
    return String(value);
  });
  return { text, missing };
}

const GSM7 =
  "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà";
const GSM7_EXT = "^{}\\[~]|€";

/** SMS parts for a text: GSM-7 (160/153) or UCS-2 (70/67) when any character falls outside GSM-7. */
export function smsSegments(text: string): { encoding: "GSM-7" | "UCS-2"; units: number; segments: number } {
  let units = 0;
  let gsm = true;
  for (const ch of text) {
    if (GSM7.includes(ch)) units += 1;
    else if (GSM7_EXT.includes(ch)) units += 2;
    else {
      gsm = false;
      break;
    }
  }
  if (!gsm) {
    const len = [...text].length;
    return { encoding: "UCS-2", units: len, segments: len === 0 ? 0 : len <= 70 ? 1 : Math.ceil(len / 67) };
  }
  return { encoding: "GSM-7", units, segments: units === 0 ? 0 : units <= 160 ? 1 : Math.ceil(units / 153) };
}

function fieldValue(c: Customer, field: string): unknown {
  if (field === "locale") return c.locale;
  if (field === "tags") return c.tags;
  if (field === "external_id") return c.external_id;
  if (field.startsWith("attributes.")) {
    const key = field.slice("attributes.".length);
    return Object.hasOwn(c.attributes, key) ? c.attributes[key] : undefined;
  }
  return undefined;
}

function matchCondition(c: Customer, cond: SegmentCondition): boolean {
  const v = fieldValue(c, cond.field);
  const target = cond.value ?? "";
  switch (cond.op) {
    case "exists":
      return Array.isArray(v) ? v.length > 0 : v !== undefined && v !== null && v !== "";
    case "eq":
      return Array.isArray(v) ? v.includes(target) : v !== undefined && v !== null && String(v) === target;
    case "neq":
      return Array.isArray(v) ? !v.includes(target) : v === undefined || v === null || String(v) !== target;
    case "contains":
      return Array.isArray(v)
        ? v.includes(target)
        : typeof v === "string" && v.toLowerCase().includes(target.toLowerCase());
  }
}

export function matchesSegment(c: Customer, def: SegmentDefinition): boolean {
  if (def.conditions.length === 0) return true;
  return def.match === "all"
    ? def.conditions.every((cond) => matchCondition(c, cond))
    : def.conditions.some((cond) => matchCondition(c, cond));
}

/** +998901234567 -> +998 90 ***-**-67. Keeps personal data out of previews and lists. */
export function maskPhone(phone: string | null): string {
  if (!phone) return "—";
  if (phone.startsWith("+998") && phone.length === 13) return `+998 ${phone.slice(4, 6)} ***-**-${phone.slice(-2)}`;
  return phone.length > 4 ? `${phone.slice(0, 3)}${"*".repeat(phone.length - 5)}${phone.slice(-2)}` : "****";
}

export function maskTelegram(chatId: string | null): string {
  if (!chatId) return "—";
  return `tg:…${chatId.slice(-3)}`;
}

export const E164_RE = /^\+[1-9]\d{7,14}$/;
