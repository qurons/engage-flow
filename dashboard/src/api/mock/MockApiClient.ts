import type { ApiClient } from "../client";
import { ApiError } from "../errors";
import type {
  ApiKey, ApiKeyCreated, Campaign, CampaignLaunch, CampaignPreview, Channel, ConsentRecord, Customer,
  ErrorDetail, EventAccepted, Message, MessageStats, MessageStatus, Organization, Page, PageParams, Template,
  Usage, UsageLine, WebhookEndpointCreated,
} from "../types";
import {
  E164_RE, maskPhone, maskTelegram, matchesSegment, renderTemplate, smsSegments, templateVariables,
} from "../../lib/domain";
import { hashUnit, publicId } from "./ids";
import { seedDb, type MockDb } from "./seed";

export interface MockOptions {
  /** Simulated network latency in ms (0 in tests). */
  latencyMs?: number;
  now?: () => number;
}

/** Mock price list, minor units of UZS: one SMS part, one Telegram message. */
export const MOCK_PRICES: Record<Channel, number> = { sms: 15_000, telegram: 1_000 };
const INCLUDED: Record<Channel, number> = { sms: 1_000, telegram: 5_000 };

interface Execution {
  campaignId: string;
  executionId: string;
  launchedAtMs: number;
  messages: Message[];
}

const clone = <T>(v: T): T => structuredClone(v);

function validation(details: ErrorDetail[], message = "Request validation failed"): ApiError {
  return new ApiError({ code: "VALIDATION_ERROR", message, status: 422, details });
}

function notFound(what: string): ApiError {
  return new ApiError({ code: "RESOURCE_NOT_FOUND", message: `${what} not found`, status: 404 });
}

function paginate<T>(all: T[], params: PageParams = {}): Page<T> {
  const limit = Math.min(Math.max(params.limit ?? 20, 1), 100);
  const offset = params.cursor ? Number(atob(params.cursor)) : 0;
  const items = all.slice(offset, offset + limit);
  const next = offset + limit < all.length ? btoa(String(offset + limit)) : null;
  return { items, next_cursor: next };
}

/**
 * In-browser implementation of the API contract, for building the dashboard before the backend exists.
 * It keeps the same rules the real API must enforce (validation, idempotency, consent at preview/launch,
 * state checks) so UI error handling is exercised, and simulates asynchronous delivery after launch.
 */
export class MockApiClient implements ApiClient {
  private db: MockDb;
  private readonly latency: number;
  private readonly now: () => number;
  private readonly idempotency = new Map<string, { fingerprint: string; result: unknown }>();
  private readonly executions = new Map<string, Execution>();
  private readonly ledger: { channel: Channel; quantity: number; at: number }[] = [];

  constructor(opts: MockOptions = {}) {
    this.latency = opts.latencyMs ?? 250;
    this.now = opts.now ?? Date.now;
    this.db = seedDb(this.now());
    this.seedCompletedCampaign();
  }

  private async respond<T>(fn: () => T): Promise<T> {
    if (this.latency > 0) await new Promise((r) => setTimeout(r, this.latency));
    return clone(fn());
  }

  private iso(): string {
    return new Date(this.now()).toISOString();
  }

  private id(prefix: string): string {
    return publicId(prefix, this.now());
  }

  /** Same key + same payload returns the stored result; same key + different payload is a conflict. */
  private idempotent<T>(scope: string, key: string, payload: unknown, run: () => T): T {
    if (!key) throw validation([{ field: "Idempotency-Key", reason: "required" }]);
    const k = `${scope}:${key}`;
    const fingerprint = JSON.stringify(payload);
    const prev = this.idempotency.get(k);
    if (prev) {
      if (prev.fingerprint !== fingerprint) {
        throw new ApiError({ code: "IDEMPOTENCY_CONFLICT", message: "Idempotency key reused with a different request", status: 409 });
      }
      return prev.result as T;
    }
    const result = run();
    this.idempotency.set(k, { fingerprint, result });
    return result;
  }

  // ---------- organizations ----------

  listOrganizations() {
    return this.respond<Organization[]>(() => [
      { id: "org_01jfdemo0000000000000000000", name: "Demo Savdo", slug: "demo-savdo", role: "owner" },
    ]);
  }

  // ---------- customers ----------

  private findCustomer(id: string): Customer {
    const c = this.db.customers.find((x) => x.id === id);
    if (!c) throw notFound("Customer");
    return c;
  }

  listCustomers(params: PageParams & { q?: string } = {}) {
    return this.respond(() => {
      const q = params.q?.trim().toLowerCase();
      const rows = q
        ? this.db.customers.filter((c) =>
            [c.external_id, c.phone_e164, String(c.attributes.first_name ?? ""), c.id]
              .some((v) => v?.toLowerCase().includes(q)))
        : this.db.customers;
      return paginate(rows, params);
    });
  }

  getCustomer(id: string) {
    return this.respond(() => this.findCustomer(id));
  }

  private validateCustomer(input: { phone_e164?: string; locale?: string }): void {
    const details: ErrorDetail[] = [];
    if (input.phone_e164 && !E164_RE.test(input.phone_e164)) details.push({ field: "phone_e164", reason: "invalid_e164" });
    if (input.locale && !/^[a-z]{2}(-[A-Z]{2})?$/.test(input.locale)) details.push({ field: "locale", reason: "invalid_locale" });
    if (details.length) throw validation(details);
  }

  createCustomer(input: Parameters<ApiClient["createCustomer"]>[0]) {
    return this.respond(() => {
      this.validateCustomer(input);
      if (!input.external_id && !input.phone_e164) {
        throw validation([{ field: "external_id", reason: "external_id_or_phone_required" }]);
      }
      // POST upserts by external_id (same behaviour as the backend).
      const existing = input.external_id ? this.db.customers.find((c) => c.external_id === input.external_id) : undefined;
      if (existing) {
        Object.assign(existing, {
          ...input,
          attributes: { ...existing.attributes, ...(input.attributes ?? {}) },
          tags: input.tags ?? existing.tags,
          updated_at: this.iso(),
        });
        return existing;
      }
      const c: Customer = {
        id: this.id("cus"),
        external_id: input.external_id ?? null,
        phone_e164: input.phone_e164 ?? null,
        telegram_chat_id: input.telegram_chat_id ?? null,
        locale: input.locale ?? null,
        attributes: input.attributes ?? {},
        tags: input.tags ?? [],
        created_at: this.iso(),
        updated_at: this.iso(),
      };
      this.db.customers.unshift(c);
      this.db.consents.set(c.id, []);
      return c;
    });
  }

  updateCustomer(id: string, patch: Parameters<ApiClient["updateCustomer"]>[1]) {
    return this.respond(() => {
      const c = this.findCustomer(id);
      this.validateCustomer(patch);
      if (patch.external_id && this.db.customers.some((x) => x.id !== id && x.external_id === patch.external_id)) {
        throw validation([{ field: "external_id", reason: "already_exists" }]);
      }
      Object.assign(c, {
        ...patch,
        attributes: patch.attributes ? { ...c.attributes, ...patch.attributes } : c.attributes,
        updated_at: this.iso(),
      });
      return c;
    });
  }

  listConsents(customerId: string) {
    return this.respond(() => {
      this.findCustomer(customerId);
      return this.db.consents.get(customerId) ?? [];
    });
  }

  recordConsent(customerId: string, input: Parameters<ApiClient["recordConsent"]>[1]) {
    return this.respond(() => {
      this.findCustomer(customerId);
      if (!input.source.trim()) throw validation([{ field: "source", reason: "required" }]);
      const rec: ConsentRecord = {
        id: this.id("cns"),
        channel: input.channel,
        purpose: input.purpose,
        status: input.status,
        source: input.source.trim(),
        evidence_ref: input.evidence_ref?.trim() || null,
        recorded_at: input.recorded_at ?? this.iso(),
      };
      // Append-only: history is never edited, the newest record wins.
      const list = this.db.consents.get(customerId) ?? [];
      list.unshift(rec);
      this.db.consents.set(customerId, list);
      return rec;
    });
  }

  /** Latest consent status per (channel, purpose). Transactional messages do not need marketing consent. */
  private hasConsent(customerId: string, channel: Channel, purpose: Campaign["purpose"]): boolean {
    if (purpose === "transactional") return true;
    const latest = (this.db.consents.get(customerId) ?? []).find((r) => r.channel === channel && r.purpose === purpose);
    return latest?.status === "granted";
  }

  private isSuppressed(customerId: string, channel: Channel): boolean {
    // Any revoked record from a STOP keyword acts as a channel-level suppression.
    return (this.db.consents.get(customerId) ?? []).some(
      (r) => r.channel === channel && r.status === "revoked" && r.source.includes("stop"),
    );
  }

  // ---------- events ----------

  listEvents(params: PageParams & { customer_id?: string; event_name?: string } = {}) {
    return this.respond(() => {
      const rows = this.db.events.filter(
        (e) => (!params.customer_id || e.customer_id === params.customer_id) &&
          (!params.event_name || e.event_name === params.event_name),
      );
      return paginate(rows, params);
    });
  }

  ingestEvent(input: Parameters<ApiClient["ingestEvent"]>[0], idempotencyKey: string) {
    return this.respond(() => {
      const details: ErrorDetail[] = [];
      if (!input.event_id?.trim()) details.push({ field: "event_id", reason: "required" });
      if (!input.event_name?.trim()) details.push({ field: "event_name", reason: "required" });
      else if (!/^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$/.test(input.event_name)) details.push({ field: "event_name", reason: "invalid_format" });
      if (!input.external_customer_id?.trim()) details.push({ field: "external_customer_id", reason: "required" });
      if (!input.occurred_at || Number.isNaN(Date.parse(input.occurred_at))) details.push({ field: "occurred_at", reason: "invalid_timestamp" });
      if (details.length) throw validation(details);

      return this.idempotent<EventAccepted>("events", idempotencyKey, input, () => {
        const dup = this.db.events.find((e) => e.event_id === input.event_id);
        if (dup) return { id: dup.id, status: "accepted" };
        const customer = this.db.customers.find((c) => c.external_id === input.external_customer_id);
        const rec = { ...input, id: this.id("evt"), customer_id: customer?.id ?? null, received_at: this.iso() };
        this.db.events.unshift(rec);
        return { id: rec.id, status: "accepted" };
      });
    });
  }

  // ---------- templates & segments ----------

  listTemplates(params?: PageParams) {
    return this.respond(() => paginate(this.db.templates, params));
  }

  createTemplate(input: Parameters<ApiClient["createTemplate"]>[0]) {
    return this.respond(() => {
      const details: ErrorDetail[] = [];
      if (!input.name.trim()) details.push({ field: "name", reason: "required" });
      if (!input.content.trim()) details.push({ field: "content", reason: "required" });
      if (input.channel === "telegram" && input.content.length > 4096) details.push({ field: "content", reason: "too_long" });
      if (details.length) throw validation(details);
      const t: Template = {
        id: this.id("tpl"), name: input.name.trim(), channel: input.channel, locale: input.locale, status: "active",
        version: 1, content: input.content, variables: templateVariables(input.content), created_at: this.iso(),
      };
      this.db.templates.unshift(t);
      return t;
    });
  }

  listSegments(params?: PageParams) {
    return this.respond(() => paginate(this.db.segments, params));
  }

  createSegment(input: Parameters<ApiClient["createSegment"]>[0]) {
    return this.respond(() => {
      if (!input.name.trim()) throw validation([{ field: "name", reason: "required" }]);
      const s = { id: this.id("seg"), name: input.name.trim(), definition: input.definition, created_at: this.iso() };
      this.db.segments.unshift(s);
      return s;
    });
  }

  // ---------- campaigns ----------

  private findCampaign(id: string): Campaign {
    const c = this.db.campaigns.find((x) => x.id === id);
    if (!c) throw notFound("Campaign");
    return c;
  }

  listCampaigns(params?: PageParams) {
    return this.respond(() => {
      this.db.campaigns.forEach((c) => this.advance(c));
      return paginate(this.db.campaigns, params);
    });
  }

  getCampaign(id: string) {
    return this.respond(() => this.advance(this.findCampaign(id)));
  }

  createCampaign(input: Parameters<ApiClient["createCampaign"]>[0]) {
    return this.respond(() => {
      const details: ErrorDetail[] = [];
      if (!input.name.trim()) details.push({ field: "name", reason: "required" });
      const tpl = this.db.templates.find((t) => t.id === input.template_id);
      if (!tpl) details.push({ field: "template_id", reason: "not_found" });
      else if (tpl.channel !== input.channel) details.push({ field: "template_id", reason: "channel_mismatch" });
      if (!this.db.segments.some((s) => s.id === input.segment_id)) details.push({ field: "segment_id", reason: "not_found" });
      if (input.scheduled_at && Date.parse(input.scheduled_at) <= this.now()) details.push({ field: "scheduled_at", reason: "must_be_future" });
      if (details.length) throw validation(details);
      const c: Campaign = {
        id: this.id("cmp"), name: input.name.trim(), channel: input.channel, purpose: input.purpose,
        segment_id: input.segment_id, template_id: input.template_id, locale: input.locale, status: "draft",
        scheduled_at: input.scheduled_at ?? null, launched_at: null, execution_id: null, recipient_count: null,
        stats: { total: 0, queued: 0, accepted: 0, delivered: 0, failed: 0, unknown: 0 }, created_at: this.iso(),
      };
      this.db.campaigns.unshift(c);
      return c;
    });
  }

  /** Audience resolution shared by preview and launch, so both apply the same consent rules. */
  private resolveAudience(c: Campaign) {
    const seg = this.db.segments.find((s) => s.id === c.segment_id);
    const tpl = this.db.templates.find((t) => t.id === c.template_id);
    if (!seg || !tpl) throw notFound(seg ? "Template" : "Segment");
    const matched = this.db.customers.filter((cu) => matchesSegment(cu, seg.definition));
    const recipients: Customer[] = [];
    let noAddress = 0, noConsent = 0, suppressed = 0;
    for (const cu of matched) {
      const address = c.channel === "sms" ? cu.phone_e164 : cu.telegram_chat_id;
      if (!address) noAddress++;
      else if (this.isSuppressed(cu.id, c.channel)) suppressed++;
      else if (!this.hasConsent(cu.id, c.channel, c.purpose)) noConsent++;
      else recipients.push(cu);
    }
    return { tpl, matched, recipients, noAddress, noConsent, suppressed };
  }

  private units(channel: Channel, text: string): number {
    return channel === "sms" ? Math.max(1, smsSegments(text).segments) : 1;
  }

  private mask(c: Customer, channel: Channel): string {
    return channel === "sms" ? maskPhone(c.phone_e164) : maskTelegram(c.telegram_chat_id);
  }

  previewCampaign(id: string) {
    return this.respond<CampaignPreview>(() => {
      const c = this.findCampaign(id);
      const a = this.resolveAudience(c);
      let messages = 0;
      for (const r of a.recipients) messages += this.units(c.channel, renderTemplate(a.tpl.content, r).text);
      return {
        matched_count: a.matched.length,
        recipient_count: a.recipients.length,
        excluded_no_consent: a.noConsent,
        excluded_suppressed: a.suppressed,
        excluded_no_address: a.noAddress,
        estimated_messages: messages,
        estimated_cost: { amount_minor: messages * MOCK_PRICES[c.channel], currency: "UZS" },
        sample: a.recipients.slice(0, 3).map((r) => {
          const out = renderTemplate(a.tpl.content, r);
          return { customer_id: r.id, recipient_masked: this.mask(r, c.channel), rendered: out.text, missing_variables: out.missing };
        }),
      };
    });
  }

  launchCampaign(id: string, idempotencyKey: string) {
    return this.respond<CampaignLaunch>(() =>
      this.idempotent("launch", idempotencyKey, { id }, () => {
        const c = this.findCampaign(id);
        if (c.status !== "draft") {
          throw validation([{ field: "status", reason: `campaign_is_${c.status}` }], "Campaign cannot be launched in its current state");
        }
        const a = this.resolveAudience(c);
        if (a.recipients.length === 0) throw new ApiError({ code: "CONSENT_REQUIRED", message: "No recipients with valid consent", status: 422 });
        return this.startExecution(c, a.recipients, a.tpl, this.now());
      }),
    );
  }

  private startExecution(c: Campaign, recipients: Customer[], tpl: Template, atMs: number): CampaignLaunch {
    const executionId = publicId("exe", atMs);
    const at = new Date(atMs).toISOString();
    const messages: Message[] = recipients.map((r) => {
      const text = renderTemplate(tpl.content, r).text;
      this.ledger.push({ channel: c.channel, quantity: this.units(c.channel, text), at: atMs });
      return {
        id: publicId("msg", atMs), campaign_id: c.id, customer_id: r.id, channel: c.channel, status: "QUEUED",
        recipient_masked: this.mask(r, c.channel), error_code: null, error_message: null,
        attempts: [], created_at: at, updated_at: at,
      };
    });
    this.executions.set(c.id, { campaignId: c.id, executionId, launchedAtMs: atMs, messages });
    const scheduled = c.scheduled_at && Date.parse(c.scheduled_at) > atMs;
    Object.assign(c, {
      status: scheduled ? "scheduled" : "running", launched_at: at, execution_id: executionId,
      recipient_count: recipients.length,
    });
    this.advance(c);
    return { campaign_id: c.id, execution_id: executionId, status: c.status };
  }

  /** Simulated dispatch timeline: queued → accepted by provider → delivered / failed / unknown. */
  private advance(c: Campaign): Campaign {
    const ex = this.executions.get(c.id);
    if (!ex) return c;
    const start = c.scheduled_at ? Math.max(ex.launchedAtMs, Date.parse(c.scheduled_at)) : ex.launchedAtMs;
    const elapsed = this.now() - start;
    if (elapsed < 0) return c;
    const provider = c.channel === "sms" ? "sandbox_sms" : "telegram_bot";
    for (const m of ex.messages) {
      const roll = hashUnit(m.id + m.customer_id);
      const stepAt = (ms: number) => new Date(start + ms).toISOString();
      const target: MessageStatus =
        elapsed < 1500 ? "QUEUED"
        : elapsed < 4000 ? (roll < 0.05 ? "FAILED_PERMANENT" : "ACCEPTED_BY_PROVIDER")
        : roll < 0.05 ? "FAILED_PERMANENT"
        : roll < 0.09 && c.channel === "sms" ? "DELIVERY_UNKNOWN"
        : roll < 0.13 ? "ACCEPTED_BY_PROVIDER"
        : "DELIVERED";
      if (target === m.status) continue;
      if (m.attempts.length === 0 && target !== "QUEUED") {
        const failed = target === "FAILED_PERMANENT";
        m.attempts.push({
          attempt: 1, status: failed ? "FAILED_PERMANENT" : "ACCEPTED_BY_PROVIDER", provider,
          provider_message_id: failed ? null : `prv_${m.id.slice(-10)}`,
          error_code: failed ? (c.channel === "sms" ? "INVALID_DESTINATION" : "BOT_BLOCKED_BY_USER") : null,
          at: stepAt(1500),
        });
      }
      if (target === "FAILED_PERMANENT") {
        m.error_code = m.attempts[0]?.error_code ?? "UNKNOWN";
        m.error_message = c.channel === "sms" ? "Provider rejected the destination number" : "User has blocked the bot";
      }
      if (target === "DELIVERY_UNKNOWN") m.error_message = "No delivery receipt before timeout";
      m.status = target;
      m.updated_at = stepAt(elapsed < 4000 ? 1500 : 4000);
    }
    const s: MessageStats = { total: ex.messages.length, queued: 0, accepted: 0, delivered: 0, failed: 0, unknown: 0 };
    for (const m of ex.messages) {
      if (m.status === "DELIVERED") s.delivered++;
      else if (m.status === "ACCEPTED_BY_PROVIDER") s.accepted++;
      else if (m.status === "FAILED_PERMANENT" || m.status === "REJECTED_POLICY") s.failed++;
      else if (m.status === "DELIVERY_UNKNOWN") s.unknown++;
      else s.queued++;
    }
    c.stats = s;
    if (c.status === "scheduled") c.status = "running";
    if (elapsed >= 4000 && c.status === "running") c.status = "completed";
    return c;
  }

  listCampaignMessages(id: string, params?: PageParams) {
    return this.respond(() => {
      const c = this.advance(this.findCampaign(id));
      return paginate(this.executions.get(c.id)?.messages ?? [], params);
    });
  }

  getMessage(id: string) {
    return this.respond(() => {
      for (const ex of this.executions.values()) {
        const c = this.db.campaigns.find((x) => x.id === ex.campaignId);
        if (c) this.advance(c);
        const m = ex.messages.find((x) => x.id === id);
        if (m) return m;
      }
      throw notFound("Message");
    });
  }

  private seedCompletedCampaign(): void {
    const tpl = this.db.templates[2]!;
    const seg = this.db.segments[2]!;
    const atMs = this.now() - 6 * 86_400_000;
    const c: Campaign = {
      id: publicId("cmp", atMs - 3_600_000), name: "Savatcha eslatmasi (Telegram)", channel: "telegram",
      purpose: "marketing", segment_id: seg.id, template_id: tpl.id, locale: "uz", status: "draft",
      scheduled_at: null, launched_at: null, execution_id: null, recipient_count: null,
      stats: { total: 0, queued: 0, accepted: 0, delivered: 0, failed: 0, unknown: 0 },
      created_at: new Date(atMs - 3_600_000).toISOString(),
    };
    this.db.campaigns.push(c);
    const a = this.resolveAudience(c);
    this.startExecution(c, a.recipients, tpl, atMs);
  }

  // ---------- usage, channels ----------

  getUsage() {
    return this.respond<Usage>(() => {
      const d = new Date(this.now());
      const start = Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), 1);
      const end = Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + 1, 1);
      const lines: UsageLine[] = (["sms", "telegram"] as const).map((ch) => {
        const quantity = this.ledger.filter((l) => l.channel === ch && l.at >= start && l.at < end)
          .reduce((n, l) => n + l.quantity, 0);
        const billable = Math.max(0, quantity - INCLUDED[ch]);
        return {
          usage_type: ch === "sms" ? "sms.segment" : "telegram.message",
          unit: ch === "sms" ? "segment" : "message",
          quantity, included: INCLUDED[ch],
          amount: { amount_minor: billable * MOCK_PRICES[ch], currency: "UZS" },
        };
      });
      lines.push({ usage_type: "events.ingested", unit: "event", quantity: this.db.events.length, included: 100_000,
        amount: { amount_minor: 0, currency: "UZS" } });
      const base = 49_000_000; // Start plan: 490 000 UZS / month
      return {
        period_start: new Date(start).toISOString(), period_end: new Date(end).toISOString(),
        plan: { code: "start", name: "Start" }, lines,
        total: { amount_minor: base + lines.reduce((n, l) => n + l.amount.amount_minor, 0), currency: "UZS" },
      };
    });
  }

  listProviderAccounts() {
    return this.respond(() => this.db.providerAccounts);
  }

  // ---------- developer platform ----------

  listApiKeys() {
    return this.respond(() => this.db.apiKeys);
  }

  createApiKey(input: Parameters<ApiClient["createApiKey"]>[0]) {
    return this.respond<ApiKeyCreated>(() => {
      const details: ErrorDetail[] = [];
      if (!input.name.trim()) details.push({ field: "name", reason: "required" });
      if (input.scopes.length === 0) details.push({ field: "scopes", reason: "at_least_one" });
      if (input.expires_at && Date.parse(input.expires_at) <= this.now()) details.push({ field: "expires_at", reason: "must_be_future" });
      if (details.length) throw validation(details);
      const secretBody = Array.from(crypto.getRandomValues(new Uint8Array(24)), (b) => b.toString(16).padStart(2, "0")).join("");
      const secret = `ef_live_${secretBody}`;
      const key: ApiKey = {
        id: this.id("key"), name: input.name.trim(), prefix: secret.slice(0, 12), scopes: input.scopes,
        created_at: this.iso(), expires_at: input.expires_at ?? null, last_used_at: null, revoked_at: null,
      };
      this.db.apiKeys.unshift(key);
      // Only the prefix is stored; the secret leaves the server once.
      return { ...key, secret };
    });
  }

  revokeApiKey(id: string) {
    return this.respond<void>(() => {
      const k = this.db.apiKeys.find((x) => x.id === id);
      if (!k) throw notFound("API key");
      k.revoked_at ??= this.iso();
    });
  }

  listWebhookEndpoints() {
    return this.respond(() => this.db.webhooks);
  }

  createWebhookEndpoint(input: Parameters<ApiClient["createWebhookEndpoint"]>[0]) {
    return this.respond<WebhookEndpointCreated>(() => {
      const details: ErrorDetail[] = [];
      let url: URL | null = null;
      try {
        url = new URL(input.url);
      } catch {
        details.push({ field: "url", reason: "invalid_url" });
      }
      if (url && url.protocol !== "https:") details.push({ field: "url", reason: "https_required" });
      if (input.events.length === 0) details.push({ field: "events", reason: "at_least_one" });
      if (details.length) throw validation(details);
      const ep = { id: this.id("whe"), url: input.url, events: input.events, status: "active" as const, created_at: this.iso() };
      this.db.webhooks.unshift(ep);
      const secret = Array.from(crypto.getRandomValues(new Uint8Array(24)), (b) => b.toString(16).padStart(2, "0")).join("");
      return { ...ep, signing_secret: `whsec_${secret}` };
    });
  }
}
