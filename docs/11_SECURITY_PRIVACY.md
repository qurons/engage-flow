# Security, Privacy and Compliance Baseline

**Version:** 0.1 \| **Status:** Mandatory design baseline; local legal
review required

## 1. Security objectives

Confidentiality, integrity, availability, tenant isolation, auditability
and abuse prevention.

## 2. Identity and access

-   Use a proven OIDC/OAuth2 identity provider where practical.
-   Enforce MFA for platform administrators and privileged organization
    roles.
-   Apply least-privilege RBAC and scoped API keys.
-   Store API key hashes, not raw keys.
-   Support key rotation, expiry and immediate revocation.
-   Use secure, HttpOnly, SameSite cookies for browser sessions where
    applicable.

## 3. Tenant isolation

-   Derive tenant identity from authenticated principal/API key.
-   Never trust tenant_id supplied by the client as authorization.
-   Apply tenant filters in repositories.
-   Consider PostgreSQL RLS as defense in depth.
-   Test cross-tenant access for every resource type.
-   Include tenant identity in cache keys and object-storage paths.

## 4. Secrets and encryption

-   TLS for all external and internal sensitive traffic.
-   Encrypt provider credentials and webhook secrets using managed
    KMS/envelope encryption.
-   Keep secrets out of source control, logs and error responses.
-   Rotate secrets and document emergency revocation.
-   Encrypt backups and restrict access.

## 5. Consent and messaging safety

-   Record consent by channel and purpose, including source and
    timestamp.
-   Maintain suppression/opt-out state.
-   Recheck policy immediately before dispatch.
-   Separate transactional and marketing purposes.
-   Respect provider-specific rules and user preferences.
-   Prevent frequency abuse and support tenant-level caps.
-   Do not use unofficial scraping or unauthorized messaging methods.

## 6. Application security

-   Validate and normalize input.
-   Protect against injection, SSRF, CSRF, XSS and insecure
    deserialization.
-   Use output encoding and safe template rendering.
-   Apply request size and rate limits.
-   Verify webhook signatures and replay windows.
-   Restrict outbound network access.
-   Run dependency and container vulnerability scans.

## 7. Privacy operations

Define and document: - Data inventory and purpose. - Data
minimization. - Retention schedule. - Export and deletion workflow. -
Processor/subprocessor list. - Incident notification process. - Data
residency requirements. - Customer contract and DPA terms.

Obtain qualified local legal review for Uzbekistan and each expansion
country before production. This document is not legal advice.

## 8. Audit

Audit: - Login and privileged access. - Role and API key changes. -
Provider credential changes. - Campaign approvals and launches. -
Consent changes. - Billing adjustments. - Data export and deletion. -
Administrative impersonation, if supported.

## 9. Security release gate

No production release with unresolved critical/high vulnerabilities,
untested tenant isolation, exposed secrets, bypassable consent checks or
unverified backup restore.
