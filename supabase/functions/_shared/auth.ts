import { createClient, type SupabaseClient } from "npm:@supabase/supabase-js@2";

export const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

export function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

/** Service-role client. Server-side only; bypasses RLS. */
export function adminClient(): SupabaseClient {
  return createClient(
    Deno.env.get("SUPABASE_URL")!,
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
    { auth: { persistSession: false, autoRefreshToken: false } },
  );
}

/** Validates the caller's bearer JWT with Supabase Auth and returns the user id, or null. */
export async function authenticate(req: Request, admin: SupabaseClient): Promise<string | null> {
  const match = (req.headers.get("Authorization") ?? "").match(/^Bearer\s+(.+)$/i);
  if (!match) return null;
  const { data, error } = await admin.auth.getUser(match[1]);
  if (error || !data?.user) return null;
  return data.user.id;
}

/**
 * Fixed-window rate limit backed by public.rate_limit_hit (migration 0008).
 * Returns false when the caller is over budget. Any other failure throws, so a broken limiter
 * fails closed (HTTP 500) rather than silently disabling abuse protection.
 */
export async function rateLimit(
  admin: SupabaseClient,
  userId: string,
  bucket: string,
  max: number,
  windowSeconds: number,
): Promise<boolean> {
  const { error } = await admin.rpc("rate_limit_hit", {
    p_user: userId,
    p_bucket: bucket,
    p_max: max,
    p_window_seconds: windowSeconds,
  });
  if (!error) return true;
  if (error.code === "PT429") return false;
  throw error;
}

export const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * Re-authentication for destructive actions: checks the caller's password against Supabase Auth.
 * Returns false only when the password is wrong; any other failure (rate limit, outage, banned or
 * unconfirmed account) throws, so the action fails closed instead of proceeding unverified.
 * The sign-in uses a throwaway anon client and its session is discarded.
 */
export async function passwordMatches(admin: SupabaseClient, userId: string, password: string): Promise<boolean> {
  const { data, error } = await admin.auth.admin.getUserById(userId);
  const email = data?.user?.email;
  if (error || !email) throw error ?? new Error("user has no email");
  const anon = createClient(
    Deno.env.get("SUPABASE_URL")!,
    Deno.env.get("SUPABASE_ANON_KEY")!,
    { auth: { persistSession: false, autoRefreshToken: false } },
  );
  const { error: sErr } = await anon.auth.signInWithPassword({ email, password });
  if (!sErr) return true;
  if (sErr.code === "invalid_credentials") return false;
  throw sErr;
}
