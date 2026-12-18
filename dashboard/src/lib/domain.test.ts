import type { Customer } from "../api/types";
import { maskPhone, matchesSegment, renderTemplate, smsSegments, templateVariables } from "./domain";

const customer = (over: Partial<Customer> = {}): Customer => ({
  id: "cus_1", external_id: "c-1", phone_e164: "+998901234567", telegram_chat_id: null, locale: "uz",
  attributes: { first_name: "Aziz", city: "Toshkent" }, tags: ["vip"], created_at: "", updated_at: "", ...over,
});

describe("templates", () => {
  it("lists variables once, in order", () => {
    expect(templateVariables("{{a}} {{ b }} {{a}}")).toEqual(["a", "b"]);
  });

  it("interpolates attributes and reports missing ones without evaluating anything", () => {
    const out = renderTemplate("Salom {{first_name}} ({{city}}) {{discount}} {{constructor}}", customer());
    expect(out.text).toBe("Salom Aziz (Toshkent)  ");
    expect(out.missing).toEqual(["discount", "constructor"]);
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
  });
});

it("masks Uzbek phone numbers", () => {
  expect(maskPhone("+998901234567")).toBe("+998 90 ***-**-67");
  expect(maskPhone(null)).toBe("—");
});
