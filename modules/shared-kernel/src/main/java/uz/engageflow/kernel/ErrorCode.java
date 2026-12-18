package uz.engageflow.kernel;

/**
 * Stable, machine-readable error codes (SRS section 6).
 * The REST layer maps each code to an HTTP status; codes themselves never change meaning.
 */
public enum ErrorCode {
    VALIDATION_ERROR,
    AUTHENTICATION_REQUIRED,
    PERMISSION_DENIED,
    TENANT_NOT_FOUND,
    RESOURCE_NOT_FOUND,
    IDEMPOTENCY_CONFLICT,
    RATE_LIMITED,
    CONSENT_REQUIRED,
    PROVIDER_UNAVAILABLE,
    QUOTA_EXCEEDED,
    INTERNAL_ERROR
}
