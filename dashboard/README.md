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

Endpoints the dashboard calls. ✅ = in the step 2 backend PR, 📄 = in the 08 spec, ➕ = **proposed by
the dashboard**, to be confirmed when that module is built:

| Method | Path | |
| --- | --- | --- |
| GET | `/v1/organizations` | ✅ list mine, with `role` |
| GET, POST | `/v1/customers` (`?q=` search ➕) | ✅ |
| GET, PATCH | `/v1/customers/{id}` | ✅ |
| GET, POST | `/v1/customers/{id}/consents` | ✅ |
| GET, POST | `/v1/api-keys`; DELETE `/v1/api-keys/{id}` revokes | ✅ |
| POST | `/v1/events` (Idempotency-Key) | 📄 |
| GET | `/v1/events?customer_id=&event_name=` | ➕ |
| GET, POST | `/v1/templates` | 📄 |
| GET | `/v1/segments`; POST | ➕ / 📄 |
| GET | `/v1/campaigns` | ➕ |
| POST | `/v1/campaigns`, `/v1/campaigns/{id}/preview`, `/v1/campaigns/{id}/launch` (Idempotency-Key) | 📄 |
| GET | `/v1/campaigns/{id}` | 📄 |
| GET | `/v1/campaigns/{id}/messages` | ➕ |
| GET | `/v1/messages/{id}` | 📄 |
| GET | `/v1/usage` | 📄 |
| GET | `/v1/provider-accounts` | ➕ |
| GET | `/v1/webhook-endpoints`; POST | ➕ / 📄 |

Response shapes the dashboard expects are the types in `src/api/types.ts`. The proposed ones worth a
look from the backend side: `CampaignPreview` (matched count, exclusions by reason, estimated messages
and cost, masked samples), `Campaign.stats` (`queued/accepted/delivered/failed/unknown`; accepted by
the provider is never counted as delivered), `Message.attempts`, and `Usage.lines`.

## Layout

```text
src/api/          ApiClient interface, HttpApiClient, ApiError, wire types, mock/
src/lib/          template rendering, SMS part counting, segment matching, masking, OIDC, formatting
src/i18n/         uz (source of keys) and ru dictionaries; ru must define every uz key
src/components/   layout, auth gate, shared UI (dialog, field, badges, error banner)
src/pages/        one file per screen
```

Personal data: phone numbers and Telegram ids are masked in lists, previews and message views; the full
value appears only on the customer profile.

Not yet built: Analytics page, invoice history, member management UI, provider connection forms,
organization switcher (the first organization is used).
