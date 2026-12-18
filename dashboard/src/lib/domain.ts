import type { Customer, Message, MessageStats, SegmentCondition, SegmentDefinition } from "../api/types";

// Same grammar as the backend's TemplateText: `{{ path }}` or `{{ path | default: "text" }}`,
// path rooted at `customer.` or `attributes.`. Logic-free: no loops, conditions or expressions.
const VAR_RE = /\{\{\s*([a-z_][a-z0-9_]*(?:\.[a-z0-9_]+)+)\s*(?:\|\s*default:\s*"([^"{}\\]{0,200})"\s*)?\}\}/g;
export const TEMPLATE_ROOTS = ["customer", "attributes"] as const;

/** Variable paths used by a template, in first-use order. */
export function templateVariables(content: string): string[] {
  const out: string[] = [];
  for (const m of content.matchAll(VAR_RE)) {
    const name = m[1]!;
    if (!out.includes(name)) out.push(name);
  }
  return out;
}

/** Paths whose root the backend rejects (`unknown_variable_root`). */
export function invalidVariableRoots(content: string): string[] {
  return templateVariables(content).filter((v) => !(TEMPLATE_ROOTS as readonly string[]).includes(v.split(".")[0]!));
}

function lookup(customer: Pick<Customer, "attributes" | "locale" | "external_id">, path: string): unknown {
  const [root, ...rest] = path.split(".");
  if (root === "customer") {
    if (rest.length !== 1) return undefined;
    if (rest[0] === "external_id") return customer.external_id;
    if (rest[0] === "locale") return customer.locale;
    return undefined;
  }
  if (root !== "attributes") return undefined;
  let cur: unknown = customer.attributes;
  for (const key of rest) {
    // Own properties only: `{{ attributes.constructor }}` must not reach Object.prototype.
    if (typeof cur !== "object" || cur === null || !Object.hasOwn(cur, key)) return undefined;
    cur = (cur as Record<string, unknown>)[key];
  }
  return cur;
}

/** Renders like the backend: missing values use the `default:` text if given, else empty, and are reported. */
export function renderTemplate(
  content: string,
  customer: Pick<Customer, "attributes" | "locale" | "external_id">,
): { text: string; missing: string[] } {
  const missing: string[] = [];
  const text = content.replace(VAR_RE, (_all, path: string, fallback: string | undefined) => {
    const value = lookup(customer, path);
    if (value === undefined || value === null || value === "" || typeof value === "object") {
      if (fallback !== undefined) return fallback;
      if (!missing.includes(path)) missing.push(path);
      return "";
    }
    // eslint-disable-next-line no-control-regex
    return String(value).replace(/[\u0000-\u0009\u000b-\u001f\u007f]/g, "");
  });
  return { text, missing };
}

/** Body for a recipient's locale, falling back to the version's default locale. */
export function bodyFor(contents: Record<string, string>, defaultLocale: string, locale: string | null): { locale: string; body: string } {
  if (locale && contents[locale] !== undefined) return { locale, body: contents[locale] };
  return { locale: defaultLocale, body: contents[defaultLocale] ?? "" };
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
  if (field === "tag" || field === "tags") return c.tags;
  if (field === "external_id") return c.external_id;
  if (field === "created_at") return c.created_at;
  if (field.startsWith("attributes.")) {
    const key = field.slice("attributes.".length);
    return Object.hasOwn(c.attributes, key) ? c.attributes[key] : undefined;
  }
  return undefined;
}

const present = (v: unknown) => (Array.isArray(v) ? v.length > 0 : v !== undefined && v !== null && v !== "");

function matchCondition(c: Customer, cond: SegmentCondition): boolean {
  // Event conditions need event history; the in-browser mock does not evaluate them.
  if (cond.field === "event") return false;
  const v = fieldValue(c, cond.field);
  const target = cond.value;
  const str = (x: unknown) => (x === undefined || x === null ? "" : String(x));
  switch (cond.op) {
    case "exists":
      return present(v);
    case "not_exists":
      return !present(v);
    case "has":
    case "contains":
      if (Array.isArray(v)) return v.includes(str(target));
      return typeof v === "string" && v.toLowerCase().includes(str(target).toLowerCase());
    case "not_has":
      return Array.isArray(v) ? !v.includes(str(target)) : true;
    case "eq":
      return present(v) && str(v) === str(target);
    case "neq":
      return !present(v) || str(v) !== str(target);
    case "in":
      return present(v) && (Array.isArray(target) ? target.map(String) : [str(target)]).includes(str(v));
    case "gt":
    case "gte":
    case "lt":
    case "lte": {
      const a = Number(v), b = Number(target);
      if (!present(v) || Number.isNaN(a) || Number.isNaN(b)) return false;
      return cond.op === "gt" ? a > b : cond.op === "gte" ? a >= b : cond.op === "lt" ? a < b : a <= b;
    }
    case "after":
      return present(v) && str(v) > str(target);
    case "before":
      return present(v) && str(v) < str(target);
    default:
      return false;
  }
}

export function isGroup(node: SegmentCondition | SegmentDefinition): node is SegmentDefinition {
  return Array.isArray((node as SegmentDefinition).conditions);
}

export function matchesSegment(c: Customer, def: SegmentDefinition): boolean {
  if (def.conditions.length === 0) return true;
  const test = (n: SegmentCondition | SegmentDefinition) => (isGroup(n) ? matchesSegment(c, n) : matchCondition(c, n));
  return (def.match ?? "all") === "all" ? def.conditions.every(test) : def.conditions.some(test);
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

/** Groups message states into the dashboard's buckets. Accepted by the provider is never "delivered". */
export function statsFromMessages(messages: Pick<Message, "status">[]): MessageStats {
  const s: MessageStats = { total: messages.length, queued: 0, accepted: 0, delivered: 0, failed: 0, unknown: 0 };
  for (const m of messages) {
    switch (m.status) {
      case "DELIVERED": s.delivered++; break;
      case "ACCEPTED_BY_PROVIDER": s.accepted++; break;
      case "FAILED_PERMANENT": case "REJECTED_POLICY": case "EXPIRED": case "CANCELLED": s.failed++; break;
      case "DELIVERY_UNKNOWN": s.unknown++; break;
      default: s.queued++;
    }
  }
  return s;
}
