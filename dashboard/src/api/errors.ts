import type { ErrorCode, ErrorDetail } from "./types";

/** A failed API call, carrying the stable error code from the {error, meta} envelope. */
export class ApiError extends Error {
  readonly code: ErrorCode;
  readonly status: number;
  readonly details: ErrorDetail[];
  readonly requestId: string | null;
  readonly retryAfterSeconds: number | null;

  constructor(opts: {
    code: ErrorCode;
    message: string;
    status: number;
    details?: ErrorDetail[];
    requestId?: string | null;
    retryAfterSeconds?: number | null;
  }) {
    super(opts.message);
    this.name = "ApiError";
    this.code = opts.code;
    this.status = opts.status;
    this.details = opts.details ?? [];
    this.requestId = opts.requestId ?? null;
    this.retryAfterSeconds = opts.retryAfterSeconds ?? null;
  }

  fieldError(field: string): string | undefined {
    return this.details.find((d) => d.field === field)?.reason;
  }
}
