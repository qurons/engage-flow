import type { Money } from "../api/types";

const LOCALES: Record<string, string> = { uz: "uz-UZ", ru: "ru-RU" };

export function formatMoney(m: Money, lang: string): string {
  // UZS has 2 minor digits (tiyin) in ISO 4217; amounts are shown without fractions when whole.
  const value = m.amount_minor / 100;
  const whole = Number.isInteger(value);
  const n = new Intl.NumberFormat(LOCALES[lang] ?? lang, {
    minimumFractionDigits: whole ? 0 : 2,
    maximumFractionDigits: 2,
  }).format(value);
  return `${n} ${m.currency === "UZS" ? (lang === "ru" ? "сум" : "so'm") : m.currency}`;
}

export function formatNumber(n: number, lang: string): string {
  return new Intl.NumberFormat(LOCALES[lang] ?? lang).format(n);
}

/** Timestamps arrive in UTC; show them in the browser's time zone. */
export function formatDateTime(iso: string | null | undefined, lang: string): string {
  if (!iso) return "—";
  const d = new Date(iso);
  const pad = (x: number) => String(x).padStart(2, "0");
  // Intl's uz-UZ output is inconsistent across browsers, so build a stable dd.mm.yyyy hh:mm.
  void lang;
  return `${pad(d.getDate())}.${pad(d.getMonth() + 1)}.${d.getFullYear()} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function percent(part: number, total: number): string {
  if (total === 0) return "—";
  return `${Math.round((part / total) * 1000) / 10}%`;
}

export function newIdempotencyKey(prefix: string): string {
  return `${prefix}-${crypto.randomUUID()}`;
}
