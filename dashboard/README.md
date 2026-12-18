# EngageFlow dashboard

React 19 + TypeScript + Vite. Uzbek and Russian UI (NFR-009), keyboard-operable forms and dialogs (NFR-010).

```bash
cd dashboard
npm ci
npm run dev        # http://localhost:5173, mock API (no backend needed)
npm test           # vitest: domain rules, mock contract, HTTP client, UI flows
npm run build      # typecheck + production build into dist/
```

## API modes

| `VITE_API_MODE` | What it talks to |
| --- | --- |
| `mock` (default) | `src/api/mock/MockApiClient.ts`: in-browser fake with seed data. Resets on reload. |
| `http` | The real API under `/v1`. The dev server proxies `/v1` to `ENGAGEFLOW_API_URL` (default `http://localhost:8080`). |

Both implement the same `ApiClient` interface (`src/api/client.ts`), so pages never know which one
they use. The mock enforces the rules the backend must enforce, so the UI's error paths get exercised:
field-level `VALIDATION_ERROR`s, `Idempotency-Key` replay and `IDEMPOTENCY_CONFLICT`, upsert by
`external_id`, append-only consent, consent and STOP suppression at preview and launch, state checks on
launch, API key and webhook secrets returned only once. After launch it simulates
`QUEUED → ACCEPTED_BY_PROVIDER → DELIVERED / FAILED_PERMANENT / DELIVERY_UNKNOWN` over a few seconds.

### Sign-in (http mode)

OIDC Authorization Code + PKCE (S256) against the dev Keycloak from `infra/docker/compose.yaml`
(`VITE_OIDC_ISSUER`, `VITE_OIDC_CLIENT_ID`; see `.env.example`). The callback is
`<origin>/auth/callback`. Every request sends `Authorization: Bearer <access token>` and
`X-Organization-Id` (the first organization from `GET /v1/organizations`, remembered per browser).
No cookies are used. Tokens live in `sessionStorage`; there is no refresh yet, so a 401 or an expired
token sends the user back to sign-in.

## Contract

Envelopes, error codes and conventions follow `docs/08_API_SPECIFICATION.md` and `docs/05_SRS.md`:
`{data, meta}` / `{error, meta}`, `meta.next_cursor` with `?limit=&cursor=`, prefixed ids, ISO-8601 UTC,
snake_case, money as `{amount_minor, currency}`.

Endpoints the dashboard calls, and the backend PR that provides each (#1 core platform, #3 messaging,
#4 templates/segments/campaigns/billing/webhooks). ➕ = **proposed by the dashboard**, not built yet:

| Method | Path | |
| --- | --- | --- |
| GET | `/v1/organizations` | #1 (user token only) |
| GET, POST | `/v1/customers` (`?q=` search ➕) | #1 |
| GET, PATCH | `/v1/customers/{id}` | #1 |
| GET, POST | `/v1/customers/{id}/consents` | #1 |
| GET, POST | `/v1/api-keys`; DELETE `/v1/api-keys/{id}` revokes | #1 |
| POST | `/v1/events` (Idempotency-Key) | #3 |
| GET | `/v1/events?customer_id=&event_name=` | #3 |
| GET | `/v1/messages?campaign_id=`, `/v1/messages/{id}` | #3 |
| GET | `/v1/provider-accounts` | #3 |
| GET, POST | `/v1/templates`; POST `/v1/templates/{id}/versions`, `/v1/templates/{id}/archive` | #4 |
| GET, POST | `/v1/segments` | #4 |
| GET, POST | `/v1/campaigns`; GET `/v1/campaigns/{id}` | #4 |
| POST | `/v1/campaigns/{id}/preview`, `/launch` (Idempotency-Key, 202), `/cancel` | #4 |
| GET | `/v1/usage` | #4 |
| GET, POST | `/v1/webhook-endpoints` | #4 |

Model notes that matter for the UI:

- **Templates** are multi-locale and versioned: each version has `default_locale` + `contents`
  (`{locale: body}`); edits create a new immutable version and launched campaigns keep the version they
  pinned. Campaigns have no locale: each recipient gets the body for their locale, falling back to the
  default. Placeholders are logic-free `{{ attributes.x }}` / `{{ customer.external_id }}` with optional
  `| default: "…"`; `src/lib/domain.ts` mirrors the backend grammar for live previews.
- **Template purpose** (marketing / transactional) must match the campaign's purpose.
- **Segments** are a JSON rule tree (`all`/`any`, nesting, `tag has`, numeric comparisons, events). The
  builder offers a subset; any definition from the API is displayed.
- **Campaign counters** are not on the campaign resource. The results view derives them from
  `GET /v1/messages?campaign_id=` (first 100 messages, flagged in the UI when there are more). A
  per-campaign stats endpoint would be a good addition ➕. The mock still sends `stats`.

## Layout