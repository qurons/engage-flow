import type { Customer } from "../api/types";
import {
  bodyFor, invalidVariableRoots, maskPhone, matchesSegment, renderTemplate, smsSegments, statsFromMessages, templateVariables,
} from "./domain";

const customer = (over: Partial<Customer> = {}): Customer => ({
  id: "cus_1", external_id: "c-1", phone_e164: "+998901234567", telegram_chat_id: null, locale: "uz",
  attributes: { first_name: "Aziz", city: "Toshkent" }, tags: ["vip"], created_at: "", updated_at: "", ...over,
});

describe("templates", () => {
  it("lists variable paths once, in order", () => {
    expect(templateVariables("{{attributes.a}} {{ customer.locale }} {{ attributes.a | default: \"x\" }}"))
      .toEqual(["attributes.a", "customer.locale"]);
  });

  it("interpolates like the backend: attributes, customer fields, defaults, no prototype lookups", () => {
    const out = renderTemplate(
      "Salom {{ attributes.first_name }} ({{attributes.city}}) {{ customer.external_id }} {{ attributes.discount | default: \"10%\" }} {{ attributes.constructor }}{{ attributes.x }}",
      customer(),
    );
    expect(out.text).toBe("Salom Aziz (Toshkent) c-1 10% ");
    expect(out.missing).toEqual(["attributes.constructor", "attributes.x"]);
  });

  it("flags variables outside the customer/attributes roots", () => {
    expect(invalidVariableRoots("{{ user.password }} {{ attributes.ok }}")).toEqual(["user.password"]);
  });

  it("picks the body for the recipient's locale, else the default locale", () => {
    expect(bodyFor({ uz: "U", ru: "R" }, "uz", "ru")).toEqual({ locale: "ru", body: "R" });
    expect(bodyFor({ uz: "U" }, "uz", "en")).toEqual({ locale: "uz", body: "U" });
  });
});

describe("smsSegments", () => {
  it("uses GSM-7 for latin text: 160 chars is one part, 161 is two", () => {
    expect(smsSegments("a".repeat(160))).toMatchObject({ encoding: "GSM-7", segments: 1 });
    expect(smsSegments("a".repeat(161))).toMatchObject({ encoding: "GSM-7", segments: 2 });
  });

  it("switches to UCS-2 for Cyrillic and Uzbek apostrophes outside GSM-7", () => {
    expect(smsSegments("Привет").encoding).toBe("UCS-2");
    expect(smsSegments("o‘zbek").encoding).toBe("UCS-2");
    expect(smsSegments("я".repeat(71)).segments).toBe(2);
  });

  it("counts extension characters as two units", () => {
    expect(smsSegments("€").units).toBe(2);
  });
});

describe("segments", () => {
  it("matches all/any over attributes, tags and locale", () => {
    const c = customer();
    expect(matchesSegment(c, { match: "all", conditions: [] })).toBe(true);
    expect(matchesSegment(c, { match: "all", conditions: [
      { field: "attributes.city", op: "eq", value: "Toshkent" }, { field: "tags", op: "contains", value: "vip" },
    ] })).toBe(true);
    expect(matchesSegment(c, { match: "all", conditions: [
      { field: "attributes.city", op: "eq", value: "Toshkent" }, { field: "locale", op: "eq", value: "ru" },
    ] })).toBe(false);
    expect(matchesSegment(c, { match: "any", conditions: [
      { field: "locale", op: "eq", value: "ru" }, { field: "tags", op: "contains", value: "vip" },
    ] })).toBe(true);
    expect(matchesSegment(c, { match: "all", conditions: [{ field: "attributes.orders", op: "exists" }] })).toBe(false);
    // backend grammar: tag has / not_has, numeric comparisons, nested groups
    expect(matchesSegment(c, { conditions: [{ field: "tag", op: "has", value: "vip" }] })).toBe(true);
    expect(matchesSegment(c, { conditions: [{ field: "tag", op: "not_has", value: "vip" }] })).toBe(false);
    expect(matchesSegment(customer({ attributes: { n: 5 } }), { conditions: [{ field: "attributes.n", op: "gt", value: 3 }] })).toBe(true);
    expect(matchesSegment(c, { match: "all", conditions: [
      { field: "attributes.city", op: "eq", value: "Toshkent" },
      { match: "any", conditions: [{ field: "locale", op: "in", value: ["ru", "uz"] }, { field: "tag", op: "has", value: "x" }] },
    ] })).toBe(true);
  });
});

it("never counts accepted-by-provider as delivered", () => {
  expect(statsFromMessages([{ status: "ACCEPTED_BY_PROVIDER" }, { status: "DELIVERED" }, { status: "QUEUED" }, { status: "DELIVERY_UNKNOWN" }]))
    .toEqual({ total: 4, queued: 1, accepted: 1, delivered: 1, failed: 0, unknown: 1 });
});

it("masks Uzbek phone numbers", () => {
  expect(maskPhone("+998901234567")).toBe("+998 90 ***-**-67");
  expect(maskPhone(null)).toBe("—");
});
