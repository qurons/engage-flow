import { ApiError } from "./errors";
import { HttpApiClient } from "./http";

function fakeFetch(status: number, body: unknown, headers: Record<string, string> = {}) {
  return vi.fn(async (_url: string, _init?: RequestInit) =>
    new Response(body === undefined ? null : JSON.stringify(body), { status, headers }));
}

describe("HttpApiClient", () => {
  it("sends bearer token, organization and idempotency headers, and unwraps the data envelope", async () => {
    const f = fakeFetch(202, { data: { id: "evt_1", status: "accepted" }, meta: { request_id: "req_1" } });
    const api = new HttpApiClient({ fetchImpl: f as unknown as typeof fetch, getAccessToken: () => "tok", getOrganizationId: () => "org_1" });
    const res = await api.ingestEvent(
      { event_id: "e1", event_name: "order.created", external_customer_id: "c1", occurred_at: "2026-12-18T10:00:00Z", properties: {} },
      "order-created-1",
    );
    expect(res).toEqual({ id: "evt_1", status: "accepted" });
    const [url, init] = f.mock.calls[0]!;
    expect(url).toBe("/v1/events");
    const h = init!.headers as Record<string, string>;
    expect(h["Authorization"]).toBe("Bearer tok");
    expect(h["X-Organization-Id"]).toBe("org_1");
    expect(h["Idempotency-Key"]).toBe("order-created-1");
    expect(init!.credentials).toBe("omit");
  });

  it("maps list responses with meta.next_cursor to a page and passes cursor/limit as query", async () => {
    const f = fakeFetch(200, { data: [{ id: "cus_1" }], meta: { request_id: "r", next_cursor: "abc" } });
    const api = new HttpApiClient({ fetchImpl: f as unknown as typeof fetch });
    const page = await api.listCustomers({ limit: 20, cursor: "xyz", q: "" });
    expect(page).toEqual({ items: [{ id: "cus_1" }], next_cursor: "abc" });
    expect(f.mock.calls[0]![0]).toBe("/v1/customers?limit=20&cursor=xyz");
  });

  it("throws ApiError with code, field details, request id and Retry-After", async () => {
    const f = fakeFetch(
      429,
      { error: { code: "RATE_LIMITED", message: "Slow down", details: [{ field: "x", reason: "y" }] }, meta: { request_id: "req_9" } },
      { "Retry-After": "30" },
    );
    const api = new HttpApiClient({ fetchImpl: f as unknown as typeof fetch });
    const err = await api.getUsage().catch((e: unknown) => e);
    expect(err).toBeInstanceOf(ApiError);
    const e = err as ApiError;
    expect([e.code, e.status, e.requestId, e.retryAfterSeconds, e.fieldError("x")]).toEqual(["RATE_LIMITED", 429, "req_9", 30, "y"]);
  });

  it("revokes an API key with DELETE and tolerates an empty 204", async () => {
    const f = fakeFetch(204, undefined);
    const api = new HttpApiClient({ fetchImpl: f as unknown as typeof fetch });
    await expect(api.revokeApiKey("key_1")).resolves.toBeUndefined();
    expect(f.mock.calls[0]![0]).toBe("/v1/api-keys/key_1");
    expect(f.mock.calls[0]![1]!.method).toBe("DELETE");
  });

  it("treats a network failure as PROVIDER_UNAVAILABLE", async () => {
    const api = new HttpApiClient({ fetchImpl: (async () => { throw new TypeError("offline"); }) as typeof fetch });
    await expect(api.getUsage()).rejects.toMatchObject({ code: "PROVIDER_UNAVAILABLE" });
  });
});

it("calls onUnauthorized on 401", async () => {
  const onUnauthorized = vi.fn();
  const f = fakeFetch(401, { error: { code: "AUTHENTICATION_REQUIRED", message: "x" }, meta: { request_id: "r" } });
  const api = new HttpApiClient({ fetchImpl: f as unknown as typeof fetch, onUnauthorized });
  await expect(api.getUsage()).rejects.toMatchObject({ code: "AUTHENTICATION_REQUIRED", status: 401 });
  expect(onUnauthorized).toHaveBeenCalledOnce();
});

it("lists a campaign's messages through /v1/messages?campaign_id=", async () => {
  const f = fakeFetch(200, { data: [], meta: { request_id: "r" } });
  const api = new HttpApiClient({ fetchImpl: f as unknown as typeof fetch });
  await api.listCampaignMessages("cmp_1", { limit: 100 });
  expect(f.mock.calls[0]![0]).toBe("/v1/messages?limit=100&campaign_id=cmp_1");
});
