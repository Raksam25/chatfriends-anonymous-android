/**
 * Age-verification provider adapter. The backend is vendor-neutral: to add a vendor (Yoti, Veriff,
 * Persona, Stripe Identity, ...) implement AgeVerificationProvider and register it in `providers`.
 * Nothing but the outcome is stored: never ID documents, images, or the date of birth.
 *
 * Selecting the provider: env AGE_VERIFICATION_PROVIDER (unset => verification is unavailable and
 * start-age-verification answers 501). The `mock` provider exists for local testing only and also
 * requires AGE_VERIFICATION_ALLOW_MOCK=true, so it cannot be switched on by accident in production.
 */

export interface StartedSession {
  /** The provider's id for this attempt; the webhook refers to it. */
  providerRef: string;
  /** Where the user completes the check (opened in the browser). */
  url: string | null;
}

export interface Verdict {
  providerRef: string;
  result: "verified" | "rejected";
  reason?: string;
}

export interface AgeVerificationProvider {
  readonly name: string;
  start(userId: string): Promise<StartedSession>;
  /** Authenticates the webhook (signature, timestamp) and parses it. Throws WebhookAuthError if invalid. */
  parseWebhook(rawBody: string, headers: Headers): Promise<Verdict>;
}

export class WebhookAuthError extends Error {}

const enc = new TextEncoder();
const hex = (b: ArrayBuffer) => [...new Uint8Array(b)].map((x) => x.toString(16).padStart(2, "0")).join("");
const fromHex = (s: string): Uint8Array | null =>
  /^[0-9a-f]+$/i.test(s) && s.length % 2 === 0
    ? Uint8Array.from(s.match(/../g)!.map((h) => parseInt(h, 16)))
    : null;

async function hmacKey(secret: string, usage: KeyUsage[]): Promise<CryptoKey> {
  return crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, usage);
}

export async function signWebhook(secret: string, timestamp: string, body: string): Promise<string> {
  return hex(await crypto.subtle.sign("HMAC", await hmacKey(secret, ["sign"]), enc.encode(`${timestamp}.${body}`)));
}

/**
 * Verifies `x-signature` = hex(HMAC-SHA256(secret, `${x-timestamp}.${body}`)) using a constant-time
 * compare, and rejects timestamps more than `toleranceSeconds` from now (replay protection).
 */
export async function verifySignedWebhook(
  secret: string, rawBody: string, headers: Headers, toleranceSeconds = 300, now = Date.now(),
): Promise<void> {
  const ts = headers.get("x-timestamp") ?? "";
  const sig = fromHex(headers.get("x-signature") ?? "");
  const age = Math.abs(now / 1000 - Number(ts));
  if (!sig || !/^\d+$/.test(ts) || !(age <= toleranceSeconds)) throw new WebhookAuthError("bad timestamp or signature");
  const ok = await crypto.subtle.verify("HMAC", await hmacKey(secret, ["verify"]), sig, enc.encode(`${ts}.${rawBody}`));
  if (!ok) throw new WebhookAuthError("signature mismatch");
}

export function parseVerdict(rawBody: string): Verdict {
  let b: { ref?: unknown; result?: unknown; reason?: unknown };
  try { b = JSON.parse(rawBody); } catch { throw new WebhookAuthError("invalid json"); }
  if (typeof b.ref !== "string" || b.ref.length < 1 || b.ref.length > 200) throw new WebhookAuthError("invalid ref");
  if (b.result !== "verified" && b.result !== "rejected") throw new WebhookAuthError("invalid result");
  return { providerRef: b.ref, result: b.result, reason: typeof b.reason === "string" ? b.reason.slice(0, 200) : undefined };
}

/** Local-testing provider: the "vendor" is a script that POSTs a signed verdict. */
function mockProvider(): AgeVerificationProvider {
  if (Deno.env.get("AGE_VERIFICATION_ALLOW_MOCK") !== "true") {
    throw new Error("mock age-verification provider is disabled (set AGE_VERIFICATION_ALLOW_MOCK=true for local testing only)");
  }
  const secret = () => {
    const s = Deno.env.get("AGE_VERIFICATION_WEBHOOK_SECRET");
    if (!s || s.length < 16) throw new Error("AGE_VERIFICATION_WEBHOOK_SECRET missing or too short");
    return s;
  };
  return {
    name: "mock",
    start: (_userId) => Promise.resolve({ providerRef: crypto.randomUUID(), url: null }),
    async parseWebhook(rawBody, headers) {
      await verifySignedWebhook(secret(), rawBody, headers);
      return parseVerdict(rawBody);
    },
  };
}

const providers: Record<string, () => AgeVerificationProvider> = {
  mock: mockProvider,
  // yoti: () => yotiProvider(),   // <- plug a real vendor in here
};

/** The configured provider, or null when verification is not set up. Throws on misconfiguration. */
export function configuredProvider(): AgeVerificationProvider | null {
  const name = Deno.env.get("AGE_VERIFICATION_PROVIDER");
  if (!name) return null;
  const make = providers[name];
  if (!make) throw new Error(`unknown AGE_VERIFICATION_PROVIDER "${name}"`);
  return make();
}
