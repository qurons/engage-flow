# Product Requirements Document (PRD)

**Version:** 0.1 \| **Status:** Draft baseline

## 1. Product summary

EngageFlow is a multi-tenant B2B SaaS platform for customer profiles,
events, SMS/Telegram communication, campaigns, segmentation, delivery
tracking, usage and developer integrations.

## 2. Goals

-   A business can create an organization and invite team members.
-   A developer can integrate event ingestion using an API key.
-   A marketer can create and send an approved campaign to an eligible
    audience.
-   The platform can submit messages through SMS and Telegram adapters.
-   Delivery events and costs can be inspected.
-   Tenant data is isolated and auditable.

## 3. Non-goals for MVP

-   Autonomous AI sending.
-   Full CRM replacement.
-   Full support desk.
-   Advanced journey canvas.
-   Predictive churn or recommendation models.
-   Every channel and every regional provider.
-   Active-active multi-region architecture.

## 4. Personas and jobs

  -----------------------------------------------------------------------
  Persona                             Job
  ----------------------------------- -----------------------------------
  Organization owner                  Configure workspace, billing and
                                      access

  Developer                           Integrate API, events and webhooks

  Marketer                            Build audience and campaign

  Analyst                             Review delivery and conversion

  Support operator                    Inspect customer communication
                                      history (read-only MVP)
  -----------------------------------------------------------------------

## 5. MVP modules

1.  Identity, organizations, memberships and RBAC.
2.  Tenant context and isolation.
3.  Customer profiles, attributes, tags and consent.
4.  Event ingestion and schema validation.
5.  Templates and localization.
6.  Campaign lifecycle and audience snapshot.
7.  SMS and Telegram channel adapters.
8.  Message state machine and delivery receipts.
9.  Usage ledger and basic subscription plan.
10. API keys, webhooks and audit log.
11. Dashboard: customers, campaigns, messages, delivery and usage.

## 6. User stories

-   As an owner, I can create a workspace and invite members with roles.
-   As a developer, I can create a scoped API key and revoke it.
-   As a developer, I can submit an event with an idempotency key.
-   As a marketer, I can create a reusable localized template.
-   As a marketer, I can define an audience using customer attributes
    and event criteria.
-   As a marketer, I can preview a campaign and see estimated recipients
    and cost.
-   As an authorized marketer, I can submit a campaign for approval or
    launch it according to role policy.
-   As an operator, I can inspect message status and provider error
    details.
-   As an owner, I can view usage and invoices.

## 7. Functional requirements

See `05_SRS.md` for normative IDs and acceptance criteria.

## 8. UX requirements

Primary navigation: - Overview - Customers - Events - Campaigns -
Templates - Channels - Analytics - Developers - Billing - Settings

Campaign creation flow: 1. Select campaign type. 2. Select channel. 3.
Select audience. 4. Select template and locale. 5. Preview sample
recipients. 6. Review consent and suppression. 7. Estimate message count
and cost. 8. Schedule or request approval. 9. Monitor results.

## 9. Product analytics

Track: - Workspace created. - API key created. - First event accepted. -
First channel connected. - First template created. - First campaign
launched. - First confirmed delivery. - First paid invoice.

## 10. MVP release gates

-   Tenant isolation tests pass.
-   Provider credentials encrypted.
-   Consent/suppression checks cannot be bypassed.
-   Duplicate event and send tests pass.
-   Delivery states are accurate.
-   Billing ledger reconciles to provider usage.
-   Backup restore is tested.
-   Security review completed.
-   At least three pilot customers complete agreed workflows.
