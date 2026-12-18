import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { ApiError } from "../api/errors";
import type { CampaignStatus, MessageStatus } from "../api/types";
import { useI18n } from "../i18n";

export function PageHeader({ title, actions }: { title: string; actions?: ReactNode }) {
  return (
    <header className="page-header">
      <h1>{title}</h1>
      {actions && <div className="page-actions">{actions}</div>}
    </header>
  );
}

export function Card({ title, children, actions }: { title?: string; children: ReactNode; actions?: ReactNode }) {
  return (
    <section className="card">
      {(title || actions) && (
        <div className="card-head">
          {title && <h2>{title}</h2>}
          {actions}
        </div>
      )}
      {children}
    </section>
  );
}

export function Loading() {
  const { t } = useI18n();
  return <p className="muted" role="status">{t("common.loading")}</p>;
}

export function Empty({ children }: { children?: ReactNode }) {
  const { t } = useI18n();
  return <p className="empty">{children ?? t("common.empty")}</p>;
}

/** Maps an error to a localized message by its stable code; shows the request id for support. */
export function ErrorBanner({ error }: { error: unknown }) {
  const { t } = useI18n();
  if (!error) return null;
  const api = error instanceof ApiError ? error : null;
  const fieldDetails = api?.details.filter((d) => d.field) ?? [];
  return (
    <div className="alert alert-error" role="alert">
      <strong>{api ? t(`error.${api.code}`) : t("error.INTERNAL_ERROR")}</strong>
      {api?.retryAfterSeconds != null && <span> {t("error.retryAfter", { seconds: api.retryAfterSeconds })}</span>}
      {fieldDetails.length > 0 && (
        <ul>
          {fieldDetails.map((d) => (
            <li key={`${d.field}-${d.reason}`}>
              <code>{d.field}</code>: {d.reason}
            </li>
          ))}
        </ul>
      )}
      {api?.requestId && (
        <div className="muted small">
          {t("common.requestId")}: <code>{api.requestId}</code>
        </div>
      )}
    </div>
  );
}

type Tone = "neutral" | "info" | "success" | "warning" | "danger";

export function Badge({ tone = "neutral", children, title }: { tone?: Tone; children: ReactNode; title?: string }) {
  return <span className={`badge badge-${tone}`} title={title}>{children}</span>;
}

const MESSAGE_TONE: Partial<Record<MessageStatus, Tone>> = {
  DELIVERED: "success",
  ACCEPTED_BY_PROVIDER: "info",
  FAILED_PERMANENT: "danger",
  REJECTED_POLICY: "danger",
  DELIVERY_UNKNOWN: "warning",
  RETRY_SCHEDULED: "warning",
  EXPIRED: "warning",
};

export function MessageStatusBadge({ status }: { status: MessageStatus }) {
  const { t } = useI18n();
  return <Badge tone={MESSAGE_TONE[status] ?? "neutral"}>{t(`message.status.${status}`)}</Badge>;
}

const CAMPAIGN_TONE: Record<CampaignStatus, Tone> = {
  draft: "neutral", scheduled: "info", running: "warning", completed: "success", cancelled: "danger",
};

export function CampaignStatusBadge({ status }: { status: CampaignStatus }) {
  const { t } = useI18n();
  return <Badge tone={CAMPAIGN_TONE[status]}>{t(`campaigns.status.${status}`)}</Badge>;
}

export function Field({
  label, hint, error, children, optional,
}: { label: string; hint?: string; error?: string; children: (id: string) => ReactNode; optional?: boolean }) {
  const id = useId();
  const { t } = useI18n();
  return (
    <div className={`field${error ? " field-invalid" : ""}`}>
      <label htmlFor={id}>
        {label} {optional && <span className="muted small">({t("common.optional")})</span>}
      </label>
      {children(id)}
      {hint && !error && <div className="hint">{hint}</div>}
      {error && <div className="field-error">{error}</div>}
    </div>
  );
}

/** Native <dialog>: focus trapping, Esc to close and inert background come from the browser. */
export function Modal({
  open, title, onClose, children, footer,
}: { open: boolean; title: string; onClose: () => void; children: ReactNode; footer?: ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  useEffect(() => {
    const d = ref.current;
    if (!d) return;
    if (open && !d.open) {
      if (typeof d.showModal === "function") d.showModal();
      else d.setAttribute("open", "");
    } else if (!open && d.open) {
      if (typeof d.close === "function") d.close();
      else d.removeAttribute("open");
    }
  }, [open]);
  if (!open) return null;
  return (
    <dialog ref={ref} className="modal" aria-labelledby={titleId} onCancel={(e) => { e.preventDefault(); onClose(); }}>
      <div className="modal-head">
        <h2 id={titleId}>{title}</h2>
        <button type="button" className="btn-icon" aria-label="×" onClick={onClose}>×</button>
      </div>
      <div className="modal-body">{children}</div>
      {footer && <div className="modal-foot">{footer}</div>}
    </dialog>
  );
}

export function CopyButton({ value }: { value: string }) {
  const { t } = useI18n();
  const [done, setDone] = useState(false);
  return (
    <button
      type="button"
      className="btn btn-small"
      onClick={async () => {
        try {
          await navigator.clipboard.writeText(value);
          setDone(true);
          setTimeout(() => setDone(false), 1500);
        } catch {
          /* clipboard blocked; the value is still selectable */
        }
      }}
    >
      {done ? t("common.copied") : t("common.copy")}
    </button>
  );
}

export function SecretReveal({ label, value }: { label: string; value: string }) {
  return (
    <div className="alert alert-warning">
      <p>{label}</p>
      <div className="secret">
        <code>{value}</code>
        <CopyButton value={value} />
      </div>
    </div>
  );
}

export function Stat({ label, value, hint }: { label: string; value: ReactNode; hint?: string }) {
  return (
    <div className="stat" title={hint}>
      <div className="stat-label">{label}</div>
      <div className="stat-value">{value}</div>
      {hint && <div className="hint">{hint}</div>}
    </div>
  );
}

/** Reads the reason for a field from a validation error, for inline form errors. */
export function fieldError(error: unknown, field: string): string | undefined {
  return error instanceof ApiError ? error.fieldError(field) : undefined;
}
