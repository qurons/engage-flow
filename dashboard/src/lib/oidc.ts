import { session } from "./session";

/**
 * Minimal OIDC Authorization Code + PKCE (S256) for a public client, used in http mode.
 * Defaults match the dev Keycloak in infra/docker/compose.yaml (realm engageflow,
 * client engageflow-dashboard). Tokens live in sessionStorage only; no refresh token flow yet,
 * so an expired token sends the user through sign-in again.
 */
export const oidcConfig = {
  issuer: import.meta.env.VITE_OIDC_ISSUER ?? "http://localhost:8180/realms/engageflow",
  clientId: import.meta.env.VITE_OIDC_CLIENT_ID ?? "engageflow-dashboard",
  scope: "openid email profile",
};

const PKCE_KEY = "ef.oidc.pkce";
const CALLBACK_PATH = "/auth/callback";

interface Discovery {
  authorization_endpoint: string;
  token_endpoint: string;
  end_session_endpoint?: string;
}

async function discover(): Promise<Discovery> {
  const res = await fetch(`${oidcConfig.issuer}/.well-known/openid-configuration`);
  if (!res.ok) throw new Error(`OIDC discovery failed: ${res.status}`);
  return (await res.json()) as Discovery;
}

function base64url(bytes: Uint8Array): string {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export async function pkceChallenge(verifier: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier));
  return base64url(new Uint8Array(digest));
}

function redirectUri(): string {
  return `${window.location.origin}${CALLBACK_PATH}`;
}

export async function signIn(returnTo = window.location.pathname): Promise<void> {
  const d = await discover();
  const verifier = base64url(crypto.getRandomValues(new Uint8Array(32)));
  const state = base64url(crypto.getRandomValues(new Uint8Array(16)));
  sessionStorage.setItem(PKCE_KEY, JSON.stringify({ verifier, state, returnTo }));
  const url = new URL(d.authorization_endpoint);
  url.search = new URLSearchParams({
    response_type: "code",
    client_id: oidcConfig.clientId,
    redirect_uri: redirectUri(),
    scope: oidcConfig.scope,
    state,
    code_challenge: await pkceChallenge(verifier),
    code_challenge_method: "S256",
  }).toString();
  window.location.assign(url.toString());
}

/** Handles the redirect back from the identity provider; returns the path to continue to. */
export async function completeSignIn(search: string): Promise<string> {
  const params = new URLSearchParams(search);
  const saved = sessionStorage.getItem(PKCE_KEY);
  sessionStorage.removeItem(PKCE_KEY);
  if (params.get("error")) throw new Error(params.get("error_description") ?? params.get("error")!);
  if (!saved) throw new Error("Sign-in was not started from this tab");
  const { verifier, state, returnTo } = JSON.parse(saved) as { verifier: string; state: string; returnTo: string };
  if (params.get("state") !== state) throw new Error("State mismatch");
  const code = params.get("code");
  if (!code) throw new Error("Missing authorization code");

  const d = await discover();
  const res = await fetch(d.token_endpoint, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "authorization_code",
      client_id: oidcConfig.clientId,
      code,
      redirect_uri: redirectUri(),
      code_verifier: verifier,
    }),
  });
  if (!res.ok) throw new Error(`Token exchange failed: ${res.status}`);
  const tok = (await res.json()) as { access_token: string; id_token?: string; expires_in?: number };
  session.setAccessToken(tok.access_token, tok.expires_in, tok.id_token);
  return returnTo.startsWith("/") && !returnTo.startsWith("//") ? returnTo : "/";
}

export async function signOut(): Promise<void> {
  const idToken = session.getIdToken();
  session.setAccessToken(null);
  try {
    const d = await discover();
    if (d.end_session_endpoint) {
      const url = new URL(d.end_session_endpoint);
      url.search = new URLSearchParams({
        client_id: oidcConfig.clientId,
        post_logout_redirect_uri: window.location.origin + "/",
        ...(idToken ? { id_token_hint: idToken } : {}),
      }).toString();
      window.location.assign(url.toString());
      return;
    }
  } catch {
    /* fall through to a local sign-out */
  }
  window.location.assign("/");
}

export const OIDC_CALLBACK_PATH = CALLBACK_PATH;
