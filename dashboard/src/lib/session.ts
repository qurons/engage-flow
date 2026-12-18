/**
 * Who the dashboard acts as. In http mode the access token comes from the OIDC sign-in (lib/oidc.ts)
 * and is kept in sessionStorage, so it does not outlive the browser tab. The active organization
 * id is sent as X-Organization-Id on tenant-scoped calls.
 */
const TOKEN_KEY = "ef.access_token";
const EXPIRES_KEY = "ef.access_token_expires_at";
const ID_TOKEN_KEY = "ef.id_token";
const ORG_KEY = "ef.organization_id";

function read(storage: Storage | undefined, key: string): string | null {
  try {
    return storage?.getItem(key) ?? null;
  } catch {
    return null;
  }
}

export const session = {
  getAccessToken: (): string | null => {
    const token = read(globalThis.sessionStorage, TOKEN_KEY);
    const exp = Number(read(globalThis.sessionStorage, EXPIRES_KEY) ?? 0);
    if (token && exp && Date.now() >= exp) return null;
    return token;
  },
  getIdToken: (): string | null => read(globalThis.sessionStorage, ID_TOKEN_KEY),
  setAccessToken: (token: string | null, expiresInSeconds?: number, idToken?: string) => {
    if (token) {
      sessionStorage.setItem(TOKEN_KEY, token);
      if (expiresInSeconds) sessionStorage.setItem(EXPIRES_KEY, String(Date.now() + (expiresInSeconds - 15) * 1000));
      else sessionStorage.removeItem(EXPIRES_KEY);
      if (idToken) sessionStorage.setItem(ID_TOKEN_KEY, idToken);
    } else {
      for (const k of [TOKEN_KEY, EXPIRES_KEY, ID_TOKEN_KEY]) sessionStorage.removeItem(k);
    }
  },
  getOrganizationId: (): string | null => read(globalThis.localStorage, ORG_KEY),
  setOrganizationId: (id: string) => localStorage.setItem(ORG_KEY, id),
};
