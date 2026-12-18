# EngageFlow --- Documentation Pack

**Product:** AI-powered omnichannel customer engagement platform\
**Initial market:** Uzbekistan, then Central Asia\
**Working name:** EngageFlow (provisional; trademark/domain clearance
pending)\
**Document status:** Initial engineering baseline, v0.1\
**Date:** 2026-12-18

## 1. What is EngageFlow?

EngageFlow is a multi-tenant SaaS platform that helps businesses manage
customer profiles, events, campaigns, messaging channels, automation,
analytics, and developer integrations from one place.

The product strategy is **Uzbekistan-first, all-in-one, hybrid
monetization**: - Subscription plans for platform capabilities. -
Usage-based billing for billable communication and platform
consumption. - Initial channels: SMS and Telegram. - Later channels:
mobile push, email, web push, WhatsApp Business, and approved
integrations.

## 2. Documentation map

  -----------------------------------------------------------------------
  File                                Purpose
  ----------------------------------- -----------------------------------
  `01_PRODUCT_STRATEGY.md`            Vision, positioning, market entry,
                                      business model

  `02_COMPETITIVE_STRATEGY.md`        Competitor positioning and
                                      differentiation

  `03_PRD.md`                         Product requirements and MVP scope

  `04_TZ.md`                          Formal technical assignment / terms
                                      of reference

  `05_SRS.md`                         Functional and non-functional
                                      software requirements

  `06_SDD.md`                         Software design and module
                                      boundaries

  `07_TAD.md`                         Technical architecture and
                                      deployment topology

  `08_API_SPECIFICATION.md`           API conventions and initial
                                      endpoint contract

  `09_DATABASE_DESIGN.md`             Logical schema, key tables, indexes
                                      and tenancy

  `10_AGENT_ARCHITECTURE.md`          AI agent responsibilities, tools
                                      and guardrails

  `11_SECURITY_PRIVACY.md`            Security, privacy, consent and
                                      abuse prevention

  `12_TEST_STRATEGY.md`               Testing levels, quality gates and
                                      acceptance

  `13_DEVOPS_OBSERVABILITY.md`        CI/CD, environments, monitoring and
                                      operations

  `14_DEVELOPMENT_ROADMAP.md`         Phases, milestones and team
                                      allocation

  `15_ADR.md`                         Architecture decision records

  `16_RUNBOOK.md`                     Operational procedures and incident
                                      response

  `17_CONTRIBUTING.md`                Development workflow and coding
                                      standards

  `18_GLOSSARY.md`                    Shared product and engineering
                                      terminology
  -----------------------------------------------------------------------

## 3. Source of truth and precedence

When documents conflict, use this order: 1. Approved ADRs for
architecture decisions. 2. SRS for externally observable system
requirements. 3. PRD for product scope and user value. 4. SDD/TAD for
implementation design. 5. API and database specifications for
interface/data contracts.

Any material change must update the affected documents in the same pull
request.

## 4. MVP boundary

MVP includes: - Tenant, organization, user and role management. -
Customer profiles and consent records. - Event ingestion with
idempotency. - SMS and Telegram provider adapters. - Templates,
campaigns and basic segmentation. - Message lifecycle and delivery
receipts. - Usage metering, basic billing ledger and audit logs. -
Public REST API, API keys and webhooks. - Admin dashboard and developer
documentation.

MVP excludes: - Full visual journey builder. - Autonomous AI campaign
sending. - Advanced predictive churn models. - Full unified
human-support inbox. - WhatsApp/Instagram integrations until official
access and policy requirements are verified. - Multi-region
active-active deployment.

## 5. How to start

1.  Read Product Strategy, PRD, TZ and SRS.
2.  Approve ADR-001 through ADR-006.
3.  Create the repository and CI pipeline.
4.  Implement tenant isolation and identity before messaging.
5.  Implement event ingestion and the outbox pattern.
6.  Integrate one SMS provider and Telegram Bot API behind adapters.
7.  Complete security, load and recovery tests before pilot launch.

## 6. Important assumptions

Provider pricing, sender-ID rules, local telecom requirements, Telegram
platform rules, payment-provider access and applicable privacy/legal
obligations must be verified before production. This pack is an
engineering baseline, not legal advice or proof of provider
availability.
