import { useEffect, useRef, useState, type ReactNode } from "react";
import { useNavigate } from "react-router";
import { apiMode } from "../api";
import { useI18n } from "../i18n";
import { completeSignIn, signIn } from "../lib/oidc";
import { session } from "../lib/session";

/** In http mode, pages render only with a token; mock mode needs no sign-in. */
export function RequireAuth({ children }: { children: ReactNode }) {
  const { t } = useI18n();
  const [error, setError] = useState<string | null>(null);
  if (apiMode !== "http" || session.getAccessToken()) return <>{children}</>;
  return (
    <div className="signin">
      <div className="card">
        <h1>{t("app.name")}</h1>
        <p className="muted">{t("auth.prompt")}</p>
        {error && <div className="alert alert-error" role="alert">{error}</div>}
        <button className="btn btn-primary" onClick={() => signIn().catch((e: unknown) => setError(String(e)))}>
          {t("auth.signIn")}
        </button>
      </div>
    </div>
  );
}

export function AuthCallback() {
  const navigate = useNavigate();
  const { t } = useI18n();
  const [error, setError] = useState<string | null>(null);
  const started = useRef(false);
  useEffect(() => {
    if (started.current) return; // the code can be exchanged only once (StrictMode runs effects twice)
    started.current = true;
    completeSignIn(window.location.search)
      .then((to) => navigate(to, { replace: true }))
      .catch((e: unknown) => setError(e instanceof Error ? e.message : String(e)));
  }, [navigate]);
  return (
    <div className="signin">
      <div className="card">
        {error ? (
          <>
            <div className="alert alert-error" role="alert">{error}</div>
            <button className="btn btn-primary" onClick={() => signIn("/")}>{t("auth.signIn")}</button>
          </>
        ) : <p className="muted">{t("common.loading")}</p>}
      </div>
    </div>
  );
}
