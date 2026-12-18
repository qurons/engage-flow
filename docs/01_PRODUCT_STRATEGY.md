# Product Strategy

**Version:** 0.1 \| **Status:** Draft for validation

## 1. Vision

Give businesses in Uzbekistan and Central Asia one reliable platform to
orchestrate customer communication across channels, automate customer
journeys, and measure business outcomes.

## 2. Mission

Reduce the operational complexity and cost of customer communication
while improving timely, consent-aware engagement.

## 3. Positioning

**Category:** All-in-one Customer Engagement Platform (CEP), with a
regional-first delivery and integration layer.

**Positioning statement:** For businesses that communicate with
customers through fragmented tools, EngageFlow provides one API and
workspace for customer data, messaging, automation and measurement, with
local provider integrations and transparent usage billing.

## 4. Strategic choices

-   Geography: Uzbekistan first; expand to Kazakhstan, Kyrgyzstan,
    Tajikistan and other markets only after local validation.
-   Product: all-in-one, but shipped incrementally.
-   Monetization: hybrid subscription + usage.
-   Differentiation: local integrations, developer experience, workflow
    automation, AI assistance, cost and outcome analytics.
-   Team: 2--4 developers initially.

## 5. Target segments

Primary beachhead: 1. E-commerce and retail businesses. 2. Education
businesses with recurring student/parent communication. 3. Logistics and
delivery businesses.

Secondary: - Fintech, subject to stricter security and compliance
review. - SaaS and mobile-app companies. - Service businesses.

Do not target every industry equally in the MVP. Select one beachhead
based on interviews, pilot conversion, message volume, provider access
and willingness to pay.

## 6. Customer problems

-   Communication tools and customer data are fragmented.
-   Developers repeatedly build similar provider integrations.
-   Delivery status and cost are hard to compare.
-   Campaign execution is manual.
-   Teams cannot easily connect engagement to conversion or revenue.
-   Regional businesses need local language, billing and support.

## 7. Value propositions

-   Business owner: one view of communication activity and cost.
-   Marketer: audience, campaign and automation tools.
-   Developer: stable API, SDKs, webhooks and sandbox.
-   Support team: shared customer context and conversation capabilities
    in later phases.
-   Analyst: consistent event and campaign data.

## 8. North Star and metrics

North Star: **Monthly Successfully Engaged Customers (MSEC)** ---
distinct customer profiles receiving at least one policy-compliant,
provider-confirmed successful engagement in a month. Report
channel-specific definitions; do not count accepted-by-provider as
delivered.

Supporting metrics: - Active paying organizations. - Time to first
successful integration. - First campaign time. - Provider acceptance and
confirmed delivery rates. - Cost per successful engagement. - Campaign
conversion rate. - Journey completion rate. - Monthly recurring revenue
and net revenue retention. - API availability and p95 latency. - Support
tickets per 1,000 messages.

## 9. Business model

Hybrid: - Subscription: seats, workspaces, automation features,
analytics retention, support level and platform limits. - Usage: SMS
segments, paid provider charges, premium channels, event volume or other
explicitly metered units. - Enterprise: negotiated volume, support and
security terms.

Billing rules must be transparent. Distinguish provider pass-through
cost, platform fee, taxes and credits. Never charge for a delivery event
that the provider did not confirm unless the plan explicitly defines a
different billable event.

## 10. Go-to-market

1.  Conduct 20 structured customer interviews.
2.  Choose one beachhead segment.
3.  Recruit 5 design partners.
4.  Run controlled pilots with explicit success criteria.
5.  Convert at least 3 pilots to paid usage before broad feature
    expansion.
6.  Publish Uzbek and Russian onboarding, API quickstarts and templates.
7.  Build partnerships with SMS providers, agencies and software
    integrators.

## 11. Risks and validation

  -----------------------------------------------------------------------
  Risk                                Validation/action
  ----------------------------------- -----------------------------------
  Low willingness to pay              Paid pilot before broad build

  Provider dependency                 At least two qualified providers
                                      for critical channel where feasible

  Telegram limitations                Use official Bot API; validate
                                      opt-in and messaging constraints

  High SMS cost                       Transparent routing and cost
                                      estimation

  Feature sprawl                      Beachhead ICP and quarterly scope
                                      gates

  AI inaccuracies                     Human approval and deterministic
                                      policy engine

  Compliance uncertainty              Local legal review before
                                      production
  -----------------------------------------------------------------------

## 12. Product principles

-   API-first, dashboard-friendly.
-   Consent and privacy by design.
-   No silent message loss.
-   Clear delivery-state semantics.
-   Human approval for consequential AI actions.
-   Provider portability.
-   Ship a reliable narrow product before expanding.
