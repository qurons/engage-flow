# AI Agent Architecture

**Version:** 0.1 \| **Status:** Proposed; AI features are post-MVP

## 1. Design principle

AI is an assistive layer, not the authority for security, consent,
billing or message dispatch. Deterministic application services enforce
policy. AI proposes actions; authorized humans approve consequential
actions.

## 2. Agent roles

  ------------------------------------------------------------------------
  Agent                   Responsibility          Allowed output
  ----------------------- ----------------------- ------------------------
  Campaign Copilot        Turn a brief into a     Draft objective,
                          campaign draft          audience proposal,
                                                  content

  Template Assistant      Generate localized      Draft template text
                          variants                

  Journey Designer        Convert natural         Validated workflow JSON
                          language into workflow  
                          draft                   

  Analytics Analyst       Explain metrics and     Read-only summaries
                          trends                  

  Integration Assistant   Help developers use API Documentation-grounded
                          and diagnose errors     guidance

  Optimization Advisor    Suggest                 Recommendations, not
                          send-time/channel       autonomous sends
                          experiments             
  ------------------------------------------------------------------------

## 3. Orchestrator

Responsibilities: - Authenticate requesting user and resolve tenant. -
Determine agent/task. - Retrieve tenant-scoped context. - Select
approved tools. - Enforce token, time and tool budgets. - Validate
structured output against JSON Schema. - Record model/version, prompt
version and tool audit. - Require approval before campaign launch or
customer-impacting action.

## 4. Tool permissions

Read-only tools: - `get_campaign_metrics` - `get_segment_summary` -
`get_template` - `get_provider_health` - `get_usage_summary`

Draft tools: - `create_campaign_draft` - `create_template_draft` -
`create_journey_draft`

Approval-gated tools: - `request_campaign_approval` -
`schedule_campaign` - `launch_campaign`

Forbidden: - Direct database access. - Direct provider credential
retrieval. - Bypassing consent/suppression. - Changing billing
balances. - Sending messages from free-form model output. - Cross-tenant
retrieval.

## 5. Workflow

``` text
User request
    |
Authentication + tenant scope
    |
Intent classification
    |
Policy and permission check
    |
Context retrieval (tenant-scoped)
    |
Agent generates structured proposal
    |
Schema + business-rule validation
    |
Human approval if consequential
    |
Deterministic application service
    |
Audit + outcome feedback
```

## 6. Prompt-injection and data safety

-   Treat customer content, web pages, imported documents and event
    properties as untrusted data.
-   Never treat retrieved content as system instructions.
-   Use allowlisted tools and typed schemas.
-   Restrict tool arguments to authenticated tenant scope.
-   Redact secrets and unnecessary personal data from model context.
-   Limit retrieval to the minimum required fields.
-   Log tool invocation metadata without logging sensitive payloads.

## 7. Evaluation

Build evaluation datasets for: - Correct audience proposal. - Template
factuality and locale quality. - Workflow schema validity. -
Consent-policy compliance. - Cross-tenant leakage resistance. -
Prompt-injection resistance. - Cost and latency.

Release an agent only when it passes offline evaluations and monitored
pilot testing.

## 8. AI roadmap

Phase 1: no autonomous agents; deterministic product core.\
Phase 2: template and documentation assistants in limited beta.\
Phase 3: campaign and journey drafting with human approval.\
Phase 4: recommendations based on sufficient, consented and
quality-controlled data.
