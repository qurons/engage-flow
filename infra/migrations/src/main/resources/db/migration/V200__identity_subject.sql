-- Link users to the external OIDC identity (docs/11_SECURITY_PRIVACY.md section 2).
-- NULL until the user signs in for the first time (e.g. invited by email).
ALTER TABLE users ADD COLUMN oidc_subject TEXT;
CREATE UNIQUE INDEX uq_users_oidc_subject ON users (oidc_subject) WHERE oidc_subject IS NOT NULL;
