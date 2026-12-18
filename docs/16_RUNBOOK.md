# Operations Runbook

**Version:** 0.1 \| **Status:** Initial operational checklist

## 1. Incident severity

-   SEV-1: broad outage, data exposure, cross-tenant access or
    uncontrolled message dispatch.
-   SEV-2: major channel outage, queue backlog affecting many tenants,
    billing corruption.
-   SEV-3: limited feature degradation or isolated tenant issue.
-   SEV-4: minor defect or support request.

## 2. First response

1.  Open incident record and assign incident commander.
2.  Record start time, symptoms and affected tenants/channels.
3.  Check dashboard, traces, queue age and provider health.
4.  Preserve evidence; avoid destructive manual changes.
5.  Communicate status using approved customer channels.
6.  Mitigate safely and record every action.
7.  After recovery, reconcile messages and billing.
8.  Publish post-incident review for SEV-1/SEV-2.

## 3. Provider outage

-   Check provider status and recent error codes.
-   Pause or rate-limit affected dispatch if needed.
-   Switch provider only if failover is contractually and technically
    supported.
-   Avoid duplicate sends when prior submission outcome is unknown.
-   Reconcile uncertain messages with provider reports.
-   Inform affected tenants.

## 4. Queue backlog

-   Inspect oldest message age and consumer lag.
-   Check provider throttling and worker errors.
-   Scale workers only within provider rate limits.
-   Inspect DLQ before replay.
-   Replay in bounded batches with idempotency safeguards.

## 5. Suspected credential compromise

-   Revoke affected API key/provider credential.
-   Rotate secrets through approved secret manager.
-   Review audit logs and access patterns.
-   Pause affected integration if needed.
-   Assess data exposure and notification obligations with responsible
    security/legal contacts.

## 6. Backup restore

-   Restore to isolated environment first.
-   Verify schema and row counts.
-   Validate tenant data and recent transactions.
-   Measure achieved RPO/RTO.
-   Only promote after explicit incident approval.

## 7. Message state reconciliation

Never mark messages delivered manually without authoritative evidence.
For unknown outcomes, query provider status/report where supported;
otherwise preserve `DELIVERY_UNKNOWN` and apply documented
customer-support handling.

## 8. Post-incident review

Include timeline, customer impact, root cause, contributing factors,
detection gap, corrective actions, owners and due dates.
