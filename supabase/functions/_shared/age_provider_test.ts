import { assertEquals, assertRejects, assertThrows } from "jsr:@std/assert@1";
import { parseVerdict, signWebhook, verifySignedWebhook, WebhookAuthError } from "./age_provider.ts";

const SECRET = "0123456789abcdef-secret";
const NOW = 1_800_000_000_000;
const TS = String(NOW / 1000);
const body = JSON.stringify({ ref: "r1", result: "verified" });
const headers = async (ts: string, b = body, secret = SECRET) =>
  new Headers({ "x-timestamp": ts, "x-signature": await signWebhook(secret, ts, b) });

Deno.test("accepts a correctly signed, fresh webhook", async () => {
  await verifySignedWebhook(SECRET, body, await headers(TS), 300, NOW);
});
Deno.test("rejects a signature made with another secret", async () => {
  const h = await headers(TS, body, "other-secret-value-xx");
  await assertRejects(() => verifySignedWebhook(SECRET, body, h, 300, NOW), WebhookAuthError);
});
Deno.test("rejects a tampered body", async () => {
  const h = await headers(TS);
  await assertRejects(() => verifySignedWebhook(SECRET, body.replace("verified", "rejected"), h, 300, NOW), WebhookAuthError);
});
Deno.test("rejects a tampered result when the attacker flips rejected to verified", async () => {
  const rejected = JSON.stringify({ ref: "r1", result: "rejected" });
  const h = await headers(TS, rejected);
  await assertRejects(() => verifySignedWebhook(SECRET, body, h, 300, NOW), WebhookAuthError);
});
Deno.test("rejects a replay outside the tolerance window (both directions)", async () => {
  for (const ts of [String(NOW / 1000 - 301), String(NOW / 1000 + 301)]) {
    const h = await headers(ts);
    await assertRejects(() => verifySignedWebhook(SECRET, body, h, 300, NOW), WebhookAuthError);
  }
});
Deno.test("rejects missing, malformed, or non-hex headers", async () => {
  for (const h of [
    new Headers(),
    new Headers({ "x-timestamp": TS }),
    new Headers({ "x-signature": "abcd" }),
    new Headers({ "x-timestamp": "abc", "x-signature": "abcd" }),
    new Headers({ "x-timestamp": TS, "x-signature": "zz" }),
    new Headers({ "x-timestamp": TS, "x-signature": "abc" }),
  ]) {
    await assertRejects(() => verifySignedWebhook(SECRET, body, h, 300, NOW), WebhookAuthError);
  }
});
Deno.test("parseVerdict accepts verified/rejected and caps the reason", () => {
  assertEquals(parseVerdict(body), { providerRef: "r1", result: "verified", reason: undefined });
  assertEquals(parseVerdict(JSON.stringify({ ref: "r", result: "rejected", reason: "x".repeat(500) })).reason?.length, 200);
});
Deno.test("parseVerdict refuses anything else", () => {
  for (const b of ["not json", "{}", JSON.stringify({ ref: "r", result: "approved" }), JSON.stringify({ ref: "", result: "verified" }), JSON.stringify({ result: "verified" })]) {
    assertThrows(() => parseVerdict(b), WebhookAuthError);
  }
});

