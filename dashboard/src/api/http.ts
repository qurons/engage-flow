import type { ApiClient } from "./client";
import { ApiError } from "./errors";
import type { Envelope, ErrorEnvelope, Page } from "./types";

export interface HttpClientOptions {
  baseUrl?: string;
  /** OIDC access token for the signed-in user (Authorization: Bearer …). */
  getAccessToken?: () => string | null;
  /** Active organization; the API derives tenant context from principal + X-Organization-Id. */
  getOrganizationId?: () => string | null;
  fetchImpl?: typeof fetch;
  /** Called on 401 so the app can drop the token and ask the user to sign in again. */
  onUnauthorized?: () => void;
}

type Query = object;

function qs(params: Query | undefined): string {
  if (!params) return "";
  const s = new URLSearchParams();
  for (const [k, v] of Object.entries(params) as [string, unknown][]) if (v !== undefined && v !== null && v !== "") s.set(k, String(v));
  const out = s.toString();
  return out ? `?${out}` : "";
}

/** Talks to the real EngageFlow API and unwraps {data, meta} / {error, meta} envelopes. */
export class HttpApiClient implements ApiClient {
  private readonly baseUrl: string;
  private readonly opts: HttpClientOptions;

  constructor(opts: HttpClientOptions = {}) {
    this.baseUrl = opts.baseUrl ?? "/v1";
    this.opts = opts;
  }

  private async request<T>(
    method: string,
    path: string,
    init: { body?: unknown; query?: Query; idempotencyKey?: string } = {},
  ): Promise<Envelope<T>> {
    const headers: Record<string, string> = { Accept: "application/json" };
    if (init.body !== undefined) headers["Content-Type"] = "application/json";
    if (init.idempotencyKey) headers["Idempotency-Key"] = init.idempotencyKey;
    const token = this.opts.getAccessToken?.();
    if (token) headers["Authorization"] = `Bearer ${token}`;
    const org = this.opts.getOrganizationId?.();
    if (org) headers["X-Organization-Id"] = org;

    const doFetch = this.opts.fetchImpl ?? fetch;
    let res: Response;
    try {
      res = await doFetch(`${this.baseUrl}${path}${qs(init.query)}`, {
        method,
        headers,
        credentials: "omit", // bearer token auth only, no cookies (so no CSRF surface)
        body: init.body === undefined ? undefined : JSON.stringify(init.body),
      });
    } catch {
      throw new ApiError({ code: "PROVIDER_UNAVAILABLE", message: "Network error", status: 0 });
    }

    const requestId = res.headers.get("X-Request-Id");
    const text = await res.text();
    let json: unknown = null;
    if (text) {
      try {
        json = JSON.parse(text);
      } catch {
        json = null;
      }
    }

    if (!res.ok) {
      if (res.status === 401) this.opts.onUnauthorized?.();
      const env = json as Partial<ErrorEnvelope> | null;
      const retry = res.headers.get("Retry-After");
      throw new ApiError({
        code: env?.error?.code ?? (res.status === 401 ? "AUTHENTICATION_REQUIRED" : "INTERNAL_ERROR"),
        message: env?.error?.message ?? res.statusText ?? "Request failed",
        status: res.status,
        details: env?.error?.details,
        requestId: env?.meta?.request_id ?? requestId,
        retryAfterSeconds: retry && /^\d+$/.test(retry) ? Number(retry) : null,
      });
    }
    return (json ?? { data: undefined, meta: { request_id: requestId ?? "" } }) as Envelope<T>;
  }

  private async get<T>(path: string, query?: Query): Promise<T> {
    return (await this.request<T>("GET", path, { query })).data;
  }

  private async page<T>(path: string, query?: Query): Promise<Page<T>> {
    const env = await this.request<T[]>("GET", path, { query });
    return { items: env.data, next_cursor: env.meta.next_cursor ?? null };
  }

  private async send<T>(method: string, path: string, body?: unknown, idempotencyKey?: string): Promise<T> {
    return (await this.request<T>(method, path, { body, idempotencyKey })).data;
  }

  listOrganizations: ApiClient["listOrganizations"] = () => this.get("/organizations");

  listCustomers: ApiClient["listCustomers"] = (p) => this.page("/customers", p);
  getCustomer: ApiClient["getCustomer"] = (id) => this.get(`/customers/${encodeURIComponent(id)}`);
  createCustomer: ApiClient["createCustomer"] = (input) => this.send("POST", "/customers", input);
  updateCustomer: ApiClient["updateCustomer"] = (id, patch) =>
    this.send("PATCH", `/customers/${encodeURIComponent(id)}`, patch);
  listConsents: ApiClient["listConsents"] = (id) => this.get(`/customers/${encodeURIComponent(id)}/consents`);
  recordConsent: ApiClient["recordConsent"] = (id, input) =>
    this.send("POST", `/customers/${encodeURIComponent(id)}/consents`, input);

  listEvents: ApiClient["listEvents"] = (p) => this.page("/events", p);
  ingestEvent: ApiClient["ingestEvent"] = (input, key) => this.send("POST", "/events", input, key);

  listTemplates: ApiClient["listTemplates"] = (p) => this.page("/templates", p);
  createTemplate: ApiClient["createTemplate"] = (input) => this.send("POST", "/templates", input);
  addTemplateVersion: ApiClient["addTemplateVersion"] = (id, input) =>
    this.send("POST", `/templates/${encodeURIComponent(id)}/versions`, input);
  archiveTemplate: ApiClient["archiveTemplate"] = (id) =>
    this.send("POST", `/templates/${encodeURIComponent(id)}/archive`);

  listSegments: ApiClient["listSegments"] = (p) => this.page("/segments", p);
  createSegment: ApiClient["createSegment"] = (input) => this.send("POST", "/segments", input);

  listCampaigns: ApiClient["listCampaigns"] = (p) => this.page("/campaigns", p);
  getCampaign: ApiClient["getCampaign"] = (id) => this.get(`/campaigns/${encodeURIComponent(id)}`);
  createCampaign: ApiClient["createCampaign"] = (input) => this.send("POST", "/campaigns", input);
  previewCampaign: ApiClient["previewCampaign"] = (id) =>
    this.send("POST", `/campaigns/${encodeURIComponent(id)}/preview`);
  launchCampaign: ApiClient["launchCampaign"] = (id, key) =>
    this.send("POST", `/campaigns/${encodeURIComponent(id)}/launch`, undefined, key);
  cancelCampaign: ApiClient["cancelCampaign"] = (id) =>
    this.send("POST", `/campaigns/${encodeURIComponent(id)}/cancel`);
  listCampaignMessages: ApiClient["listCampaignMessages"] = (id, p) =>
    this.page("/messages", { ...p, campaign_id: id });
  getMessage: ApiClient["getMessage"] = (id) => this.get(`/messages/${encodeURIComponent(id)}`);

  getUsage: ApiClient["getUsage"] = () => this.get("/usage");
  listProviderAccounts: ApiClient["listProviderAccounts"] = () => this.get("/provider-accounts");

  listApiKeys: ApiClient["listApiKeys"] = () => this.get("/api-keys");
  createApiKey: ApiClient["createApiKey"] = (input) => this.send("POST", "/api-keys", input);
  revokeApiKey: ApiClient["revokeApiKey"] = async (id) => {
    await this.send<unknown>("DELETE", `/api-keys/${encodeURIComponent(id)}`);
  };

  listWebhookEndpoints: ApiClient["listWebhookEndpoints"] = () => this.get("/webhook-endpoints");
  createWebhookEndpoint: ApiClient["createWebhookEndpoint"] = (input) =>
    this.send("POST", "/webhook-endpoints", input);
}
