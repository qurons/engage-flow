# API Specification

**Version:** 0.1 \| **Status:** Initial contract; generate final OpenAPI
3.1 YAML from approved schemas

## 1. Conventions

-   Base path: `/v1`
-   Transport: HTTPS only.
-   Request/response: JSON UTF-8.
-   Authentication: scoped API key for server-to-server integration;
    user session/OIDC for dashboard.
-   Tenant context: derived from authenticated principal/API key, never
    trusted from arbitrary request body.
-   Time: ISO-8601 UTC timestamps.
-   IDs: opaque UUID/ULID or prefixed identifiers; never expose
    sequential database IDs.
-   Pagination: cursor-based.
-   Idempotency: `Idempotency-Key` on event creation and operations that
    may be retried.

## 2. Standard success envelope

``` json
{
  "data": {
    "id": "msg_01...",
    "status": "queued"
  },
  "meta": {
    "request_id": "req_01..."
  }
}
```

## 3. Standard error envelope

``` json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Request validation failed",
    "details": [
      {"field": "event_name", "reason": "required"}
    ]
  },
  "meta": {
    "request_id": "req_01..."
  }
}
```

Do not include secrets or personal data in error details.

## 4. Initial endpoints

  ----------------------------------------------------------------------------------------
  Method                  Path                                     Purpose
  ----------------------- ---------------------------------------- -----------------------
  POST                    `/v1/events`                             Ingest customer event

  POST                    `/v1/customers`                          Create customer

  GET                     `/v1/customers/{customer_id}`            Retrieve customer

  PATCH                   `/v1/customers/{customer_id}`            Update customer

  POST                    `/v1/customers/{customer_id}/consents`   Record consent change

  POST                    `/v1/templates`                          Create template

  GET                     `/v1/templates`                          List templates

  POST                    `/v1/segments`                           Create segment

  POST                    `/v1/campaigns`                          Create campaign

  POST                    `/v1/campaigns/{id}/preview`             Preview audience and
                                                                   cost

  POST                    `/v1/campaigns/{id}/launch`              Launch with
                                                                   authorization

  GET                     `/v1/campaigns/{id}`                     Campaign status

  GET                     `/v1/messages/{id}`                      Message status

  GET                     `/v1/usage`                              Usage summary

  POST                    `/v1/webhook-endpoints`                  Register outbound
                                                                   webhook
  ----------------------------------------------------------------------------------------

## 5. Event ingestion example

Request:

``` http
POST /v1/events
Authorization: Bearer ef_live_xxx
Idempotency-Key: order-created-ORD-1001
Content-Type: application/json
```

``` json
{
  "event_id": "evt_01J...",
  "event_name": "order.created",
  "external_customer_id": "customer-1001",
  "occurred_at": "2026-12-18T10:00:00Z",
  "properties": {
    "order_id": "ORD-1001",
    "amount": 250000,
    "currency": "UZS"
  }
}
```

Response: `202 Accepted` after durable acceptance, not after message
delivery.

## 6. Campaign launch rules

Launch endpoint must: - Verify role and campaign state. - Re-evaluate
consent/suppression at dispatch time. - Validate channel and template. -
Enforce tenant quota and rate limits. - Require idempotency key. -
Return campaign execution ID. - Never block until all messages are
delivered.

## 7. Webhook security

-   Sign raw request body using HMAC-SHA256.
-   Include timestamp and unique delivery ID.
-   Enforce timestamp tolerance and replay protection.
-   Retry with bounded exponential backoff.
-   Provide delivery attempts and manual replay.
-   Rotate secrets without downtime.

## 8. Rate limiting

Apply limits by: - Tenant. - API key. - Endpoint class. -
Provider/channel. - IP for authentication-sensitive endpoints.

Return `429` with `Retry-After` where appropriate.

## 9. Versioning and compatibility

-   Additive optional fields are generally backward-compatible.
-   Breaking changes require a new API version or explicitly versioned
    contract.
-   Publish deprecation policy and changelog.
-   Keep generated OpenAPI and SDKs in CI sync with implementation.

## 10. Required next artifact

Create `contracts/openapi/openapi.yaml` with OpenAPI 3.1 schemas,
security schemes, examples, response codes and reusable error
definitions before public beta.
