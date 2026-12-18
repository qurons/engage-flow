import { ApiError } from "../errors";
import { MockApiClient } from "./MockApiClient";

function setup() {
  let now = Date.parse("2026-12-18T10:00:00Z");
  const api = new MockApiClient({ latencyMs: 0, now: () => now });
  return { api, tick: (ms: number) => { now += ms; } };
}

async function rejects(p: Promise<unknown>): Promise<ApiError> {
  try {
    await p;
  } catch (e) {
    if (e instanceof ApiError) return e;
    throw e;
  }
  throw new Error("expected ApiError");
}

describe("MockApiClient", () => {
  it("paginates with an opaque cursor", async () => {
    const { api } = setup();
    const first = await api.listCustomers({ limit: 20 });
    expect(first.items).toHaveLength(20);
    expect(first.next_cursor).toBeTruthy();
    const second = await api.listCustomers({ limit: 20, cursor: first.next_cursor! });
    expect(second.items[0]!.id).not.toBe(first.items[0]!.id);
  });

  it("returns prefixed ids like the backend", async () => {
    const { api } = setup();
    const c = await api.createCustomer({ external_id: "x-1", phone_e164: "+998901112233" });
    expect(c.id).toMatch(/^cus_[0-9a-z]{26}$/);
  });

  it("rejects invalid phone numbers with a field-level VALIDATION_ERROR", async () => {
    const { api } = setup();
    const err = await rejects(api.createCustomer({ external_id: "x", phone_e164: "90 123" }));
    expect(err.code).toBe("VALIDATION_ERROR");
    expect(err.fieldError("phone_e164")).toBe("invalid_e164");
  });

  it("upserts customers by external_id", async () => {
    const { api } = setup();
    const a = await api.createCustomer({ external_id: "dup-1", locale: "uz" });
    const b = await api.createCustomer({ external_id: "dup-1", locale: "ru" });
    expect(b.id).toBe(a.id);
    expect(b.locale).toBe("ru");
  });

  it("does not create a second event for a replayed idempotency key, and rejects a key reused with another payload", async () => {
    const { api } = setup();
    const input = {
      event_id: "evt-1", event_name: "order.created", external_customer_id: "customer-1001",
      occurred_at: "2026-12-18T09:00:00Z", properties: { amount: 1 },
    };
    const before = (await api.listEvents({ limit: 100 })).items.length;
    const a = await api.ingestEvent(input, "k1");
    const b = await api.ingestEvent(input, "k1");
    expect(b.id).toBe(a.id);
    expect((await api.listEvents({ limit: 100 })).items.length).toBe(before + 1);
    const err = await rejects(api.ingestEvent({ ...input, properties: { amount: 2 } }, "k1"));
    expect(err.code).toBe("IDEMPOTENCY_CONFLICT");
  });

  it("keeps consent history append-only and excludes revoked customers from a marketing preview", async () => {
    const { api } = setup();
    const draft = (await api.listCampaigns()).items.find((c) => c.status === "draft")!;
    const before = await api.previewCampaign(draft.id);
    expect(before.recipient_count).toBeGreaterThan(0);
    expect(before.recipient_count + before.excluded_no_consent + before.excluded_suppressed + before.excluded_no_address)
      .toBe(before.matched_count);

    const target = before.sample[0]!.customer_id;
    const historyBefore = await api.listConsents(target);
    await api.recordConsent(target, { channel: "sms", purpose: "marketing", status: "revoked", source: "call_center" });
    const historyAfter = await api.listConsents(target);
    expect(historyAfter).toHaveLength(historyBefore.length + 1);
    expect(historyAfter.slice(1)).toEqual(historyBefore);

    const after = await api.previewCampaign(draft.id);
    expect(after.recipient_count).toBe(before.recipient_count - 1);
    expect(after.excluded_no_consent).toBe(before.excluded_no_consent + 1);
    expect(after.sample.every((s) => s.customer_id !== target)).toBe(true);
    expect(after.estimated_cost.currency).toBe("UZS");
  });

  it("launches once per idempotency key and simulates delivery without calling accepted 'delivered'", async () => {
    const { api, tick } = setup();
    const draft = (await api.listCampaigns()).items.find((c) => c.status === "draft")!;
    const l1 = await api.launchCampaign(draft.id, "launch-1");
    const l2 = await api.launchCampaign(draft.id, "launch-1");
    expect(l2.execution_id).toBe(l1.execution_id);
    const again = await rejects(api.launchCampaign(draft.id, "launch-2"));
    expect(again.code).toBe("VALIDATION_ERROR");

    let c = await api.getCampaign(draft.id);
    expect(c.status).toBe("running");
    expect(c.stats.queued).toBe(c.stats.total);

    tick(5000);
    c = await api.getCampaign(draft.id);
    expect(c.status).toBe("completed");
    const { total, queued, accepted, delivered, failed, unknown } = c.stats;
    expect(queued).toBe(0);
    expect(accepted + delivered + failed + unknown).toBe(total);
    const messages = (await api.listCampaignMessages(draft.id, { limit: 100 })).items;
    expect(messages.filter((m) => m.status === "DELIVERED")).toHaveLength(delivered);
    expect(messages.filter((m) => m.status === "ACCEPTED_BY_PROVIDER")).toHaveLength(accepted);
  });

  it("shows an API key secret only in the create response", async () => {
    const { api } = setup();
    const created = await api.createApiKey({ name: "ci", scopes: ["events:write"] });
    expect(created.secret).toMatch(/^ef_live_/);
    const listed = (await api.listApiKeys()).find((k) => k.id === created.id)!;
    expect(listed).not.toHaveProperty("secret");
    await api.revokeApiKey(created.id);
    expect((await api.listApiKeys()).find((k) => k.id === created.id)!.revoked_at).not.toBeNull();
  });

  it("requires https for webhook endpoints", async () => {
    const { api } = setup();
    const err = await rejects(api.createWebhookEndpoint({ url: "http://example.uz/h", events: ["message.delivered"] }));
    expect(err.fieldError("url")).toBe("https_required");
  });
});
