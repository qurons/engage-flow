/// <reference types="vite/client" />
interface ImportMetaEnv {
  readonly VITE_API_MODE?: "mock" | "http";
}
interface ImportMeta {
  readonly env: ImportMetaEnv;
}
interface ImportMetaEnv {
  readonly VITE_OIDC_ISSUER?: string;
  readonly VITE_OIDC_CLIENT_ID?: string;
}
