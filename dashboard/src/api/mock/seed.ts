import type {
  ApiKey, Campaign, ConsentRecord, Customer, EventRecord, ProviderAccount, Segment, Template,
  WebhookEndpoint,
} from "../types";
import { templateVariables } from "../../lib/domain";
import { publicId, seededRandom } from "./ids";

export interface MockDb {
  customers: Customer[];
  consents: Map<string, ConsentRecord[]>;
  events: EventRecord[];
  templates: Template[];
  segments: Segment[];
  campaigns: Campaign[];
  providerAccounts: ProviderAccount[];
  apiKeys: ApiKey[];
  webhooks: WebhookEndpoint[];
}

const FIRST = ["Aziz", "Dilnoza", "Jasur", "Malika", "Sardor", "Nilufar", "Bekzod", "Gulnora", "Otabek", "Kamola",
  "Rustam", "Shahzoda", "Timur", "Zarina", "Ulugbek", "Madina", "Farrux", "Sevara", "Anvar", "Lola"];
const CITIES = ["Toshkent", "Samarqand", "Buxoro", "Namangan", "Andijon"];
const TAGS = ["vip", "new", "loyal", "b2b"];

export function seedDb(nowMs: number): MockDb {
  const rand = seededRandom(20261218);
  const iso = (msAgo: number) => new Date(nowMs - msAgo).toISOString();
  const day = 86_400_000;
  const id = (p: string, msAgo: number) => publicId(p, nowMs - msAgo, rand);

  const customers: Customer[] = [];
  const consents = new Map<string, ConsentRecord[]>();
  for (let i = 0; i < 48; i++) {
    const ago = Math.floor(rand() * 90 * day);
    const phone = `+99890${String(1000000 + Math.floor(rand() * 8999999)).padStart(7, "0")}`;
    const hasTelegram = rand() < 0.55;
    const tags = TAGS.filter(() => rand() < 0.25);
    const c: Customer = {
      id: id("cus", ago),
      external_id: `customer-${1001 + i}`,
      phone_e164: rand() < 0.95 ? phone : null,
      telegram_chat_id: hasTelegram ? String(100000000 + Math.floor(rand() * 899999999)) : null,
      locale: rand() < 0.7 ? "uz" : "ru",
      attributes: {
        first_name: FIRST[i % FIRST.length]!,
        city: CITIES[Math.floor(rand() * CITIES.length)]!,
        orders_count: Math.floor(rand() * 20),
      },
      tags,
      created_at: iso(ago),
      updated_at: iso(Math.floor(ago / 2)),
    };
    customers.push(c);
    const recs: ConsentRecord[] = [];
    if (rand() < 0.8) {
      recs.push({ id: id("cns", ago), channel: "sms", purpose: "marketing", status: "granted",
        source: "checkout_form", evidence_ref: `form-${1001 + i}`, recorded_at: iso(ago) });
      if (rand() < 0.1) {
        recs.push({ id: id("cns", ago / 3), channel: "sms", purpose: "marketing", status: "revoked",
          source: "sms_stop_keyword", evidence_ref: null, recorded_at: iso(ago / 3) });
      }
    }
    if (hasTelegram && rand() < 0.85) {
      recs.push({ id: id("cns", ago), channel: "telegram", purpose: "marketing", status: "granted",
        source: "telegram_bot_start", evidence_ref: null, recorded_at: iso(ago) });
    }
    consents.set(c.id, recs.sort((a, b) => b.recorded_at.localeCompare(a.recorded_at)));
  }
  customers.sort((a, b) => b.created_at.localeCompare(a.created_at));

  const eventNames = ["order.created", "order.paid", "cart.abandoned", "customer.signed_up"];
  const events: EventRecord[] = [];
  for (let i = 0; i < 60; i++) {
    const c = customers[Math.floor(rand() * customers.length)]!;
    const ago = Math.floor(rand() * 14 * day);
    const name = eventNames[Math.floor(rand() * eventNames.length)]!;
    const order = `ORD-${2000 + i}`;
    events.push({
      id: id("evt", ago),
      event_id: `${name}-${order}`,
      event_name: name,
      external_customer_id: c.external_id!,
      customer_id: c.id,
      occurred_at: iso(ago + 1500),
      received_at: iso(ago),
      properties: name.startsWith("order") ? { order_id: order, amount: 50000 + Math.floor(rand() * 900000), currency: "UZS" } : {},
    });
  }
  events.sort((a, b) => b.received_at.localeCompare(a.received_at));

  const tpl = (name: string, channel: Template["channel"], contents: Record<string, string>, ago: number): Template => {
    const defaultLocale = Object.keys(contents)[0]!;
    const variables = [...new Set(Object.values(contents).flatMap(templateVariables))];
    return {
      id: id("tpl", ago), name, channel, purpose: "marketing", status: "active", latest_version: 1, version: 1,
      locale: defaultLocale, content: contents[defaultLocale]!, variables,
      current: { id: id("tplv", ago), version: 1, default_locale: defaultLocale, contents, variables, created_at: iso(ago) },
      created_at: iso(ago), updated_at: iso(ago),
    };
  };
  const templates: Template[] = [
    tpl("Yangi yil chegirmasi", "sms", {
      uz: "{{ attributes.first_name | default: \"Hurmatli mijoz\" }}, Yangi yil munosabati bilan barcha buyurtmalarga 20% chegirma! Kod: NY2027",
      ru: "{{ attributes.first_name | default: \"Уважаемый клиент\" }}, скидка 20% на все заказы к Новому году! Код: NY2027",
    }, 10 * day),
    tpl("Savatcha eslatmasi", "telegram", {
      uz: "Salom {{ attributes.first_name }}! Savatchangizda mahsulotlar qoldi. Buyurtmani yakunlaysizmi?",
      ru: "Здравствуйте, {{ attributes.first_name }}! В вашей корзине остались товары. Оформим заказ?",
    }, 20 * day),
  ];

  const seg = (name: string, definition: Segment["definition"], ago: number): Segment => ({
    id: id("seg", ago), name, definition, version: 1, status: "active", customer_count: null,
    created_at: iso(ago), updated_at: iso(ago),
  });
  const segments: Segment[] = [
    seg("Toshkent mijozlari", { match: "all", conditions: [{ field: "attributes.city", op: "eq", value: "Toshkent" }] }, 15 * day),
    seg("VIP (o'zbek tili)", { match: "all", conditions: [{ field: "tag", op: "has", value: "vip" }, { field: "locale", op: "eq", value: "uz" }] }, 12 * day),
    seg("Barcha mijozlar", { match: "all", conditions: [] }, 11 * day),
  ];

  const campaigns: Campaign[] = [
    {
      id: id("cmp", 2 * day), name: "Yangi yil aksiyasi — qoralama", channel: "sms", purpose: "marketing",
      segment_id: segments[0]!.id, template_id: templates[0]!.id, status: "draft",
      scheduled_at: null, launched_at: null, execution_id: null, recipient_count: null, execution: null,
      created_at: iso(2 * day), updated_at: iso(2 * day),
    },
  ];

  const providerAccounts: ProviderAccount[] = [
    { id: id("pra", 30 * day), channel: "sms", provider: "sandbox_sms", display_name: "SMS (sandbox)", status: "active", platform_default: true, created_at: iso(30 * day) },
    { id: id("pra", 25 * day), channel: "telegram", provider: "telegram_bot", display_name: "@demo_savdo_bot", status: "active", created_at: iso(25 * day) },
  ];

  const apiKeys: ApiKey[] = [
    { id: id("key", 28 * day), name: "Backend (production)", prefix: "ef_live_7Kq2", scopes: ["events:write", "customers:write"],
      created_at: iso(28 * day), expires_at: null, last_used_at: iso(3 * 60_000), revoked_at: null },
    { id: id("key", 40 * day), name: "Eski integratsiya", prefix: "ef_live_Zp91", scopes: ["events:write"],
      created_at: iso(40 * day), expires_at: null, last_used_at: iso(35 * day), revoked_at: iso(29 * day) },
  ];

  const webhooks: WebhookEndpoint[] = [
    { id: id("whe", 20 * day), url: "https://example.uz/hooks/engageflow", description: "CRM integratsiyasi",
      events: ["message.delivered", "message.failed"], status: "active", created_at: iso(20 * day), updated_at: iso(20 * day) },
  ];

  return { customers, consents, events, templates, segments, campaigns, providerAccounts, apiKeys, webhooks };
}
