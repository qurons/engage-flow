// Wire types for the EngageFlow REST API (/v1), mirroring docs/08_API_SPECIFICATION.md.
// Field names are snake_case to match the JSON on the wire.

/** Messaging channels in the MVP. */
export type Channel = "sms" | "telegram";
/** Consent can also be recorded for channels the MVP does not send on yet. */
export type ConsentChannel = Channel | "email" | "push";
export type ConsentPurpose = "marketing" | "transactional";
export type ConsentStatus = "granted" | "revoked";

export interface Meta {
  request_id: string;
  next_cursor?: string | null;
}

export interface Envelope<T> {
  data: T;
  meta: Meta;
}

export type ErrorCode =
  | "VALIDATION_ERROR"
  | "AUTHENTICATION_REQUIRED"
  | "PERMISSION_DENIED"
  | "TENANT_NOT_FOUND"
  | "RESOURCE_NOT_FOUND"
  | "IDEMPOTENCY_CONFLICT"
  | "RATE_LIMITED"
  | "CONSENT_REQUIRED"
  | "PROVIDER_UNAVAILABLE"
  | "QUOTA_EXCEEDED"
  | "INTERNAL_ERROR";

export interface ErrorDetail {
  field?: string;
  reason: string;
}

export interface ErrorEnvelope {
  error: { code: ErrorCode; message: string; details?: ErrorDetail[] };
  meta: Meta;
}

export interface Page<T> {
  items: T[];
  next_cursor: string | null;
}

export interface PageParams {
  cursor?: string;
  limit?: number;
}

/** Money is always integer minor units plus ISO currency (09_DATABASE_DESIGN §1). */
export interface Money {
  amount_minor: number;
  currency: string;
}

// ---- Customers and consent ----

export interface Customer {
  id: string;
  external_id: string | null;
  phone_e164: string | null;
  telegram_chat_id: string | null;
  locale: string | null;
  attributes: Record<string, string | number | boolean>;
  tags: string[];
  created_at: string;
  updated_at: string;
}

export interface CustomerInput {
  external_id?: string;
  phone_e164?: string;
  telegram_chat_id?: string;
  locale?: string;
  attributes?: Record<string, string | number | boolean>;
  tags?: string[];
}

export interface ConsentRecord {
  id: string;
  channel: ConsentChannel;
  purpose: ConsentPurpose;
  status: ConsentStatus;
  source: string;
  evidence_ref: string | null;
  recorded_at: string;
}

export interface ConsentInput {
  channel: ConsentChannel;
  purpose: ConsentPurpose;
  status: ConsentStatus;
  source: string;
  evidence_ref?: string;
  recorded_at?: string;
}

// ---- Events ----

export interface EventInput {
  event_id: string;
  event_name: string;
  external_customer_id: string;
  occurred_at: string;
  properties: Record<string, unknown>;
}

export interface EventRecord extends EventInput {
  id: string;
  customer_id: string | null;
  received_at: string;
}

export interface EventAccepted {
  id: string;
  status: "accepted";
}

// ---- Templates and segments ----

export interface Template {
  id: string;
  name: string;
  channel: Channel;
  locale: string;
  status: "active" | "archived";
  version: number;
  content: string;
  variables: string[];
  created_at: string;
}

export interface TemplateInput {
  name: string;
  channel: Channel;
  locale: string;
  content: string;
}

export type SegmentOperator = "eq" | "neq" | "contains" | "exists";

export interface SegmentCondition {
  /** `locale`, `tags`, or `attributes.<key>` */
  field: string;
  op: SegmentOperator;
  value?: string;
}

export interface SegmentDefinition {
  match: "all" | "any";
  conditions: SegmentCondition[];
}

export interface Segment {
  id: string;
  name: string;
  definition: SegmentDefinition;
  created_at: string;
}

export interface SegmentInput {
  name: string;
  definition: SegmentDefinition;
}

// ---- Campaigns and messages ----

export type CampaignStatus = "draft" | "scheduled" | "running" | "completed" | "cancelled";

export interface MessageStats {
  total: number;
  queued: number;
  accepted: number;
  delivered: number;
  failed: number;
  unknown: number;
}

export interface Campaign {
  id: string;
  name: string;
  channel: Channel;
  purpose: ConsentPurpose;
  segment_id: string;
  template_id: string;
  locale: string;
  status: CampaignStatus;
  scheduled_at: string | null;
  launched_at: string | null;
  execution_id: string | null;
  recipient_count: number | null;
  stats: MessageStats;
  created_at: string;
}

export interface CampaignInput {
  name: string;
  channel: Channel;
  purpose: ConsentPurpose;
  segment_id: string;
  template_id: string;
  locale: string;
  scheduled_at?: string | null;
}

export interface PreviewSample {
  customer_id: string;
  recipient_masked: string;
  rendered: string;
  missing_variables: string[];
}

export interface CampaignPreview {
  matched_count: number;
  recipient_count: number;
  excluded_no_consent: number;
  excluded_suppressed: number;
  excluded_no_address: number;
  estimated_messages: number;
  estimated_cost: Money;
  sample: PreviewSample[];
}

export interface CampaignLaunch {
  campaign_id: string;
  execution_id: string;
  status: CampaignStatus;
}

/** Message state model, 05_SRS.md §4. ACCEPTED_BY_PROVIDER is never shown as delivered. */
export type MessageStatus =
  | "CREATED"
  | "VALIDATED"
  | "POLICY_APPROVED"
  | "QUEUED"
  | "PROCESSING"
  | "ACCEPTED_BY_PROVIDER"
  | "DELIVERED"
  | "REJECTED_POLICY"
  | "FAILED_PERMANENT"
  | "RETRY_SCHEDULED"
  | "DELIVERY_UNKNOWN"
  | "EXPIRED"
  | "CANCELLED";

export interface MessageAttempt {
  attempt: number;
  status: MessageStatus;
  provider: string;
  provider_message_id: string | null;
  error_code: string | null;
  at: string;
}

export interface Message {
  id: string;
  campaign_id: string | null;
  customer_id: string;
  channel: Channel;
  status: MessageStatus;
  recipient_masked: string;
  error_code: string | null;
  error_message: string | null;
  attempts: MessageAttempt[];
  created_at: string;
  updated_at: string;
}

// ---- Usage, channels, developer platform ----

export interface UsageLine {
  usage_type: string;
  unit: string;
  quantity: number;
  included: number;
  amount: Money;
}

export interface Usage {
  period_start: string;
  period_end: string;
  plan: { code: string; name: string };
  lines: UsageLine[];
  total: Money;
}

export interface ProviderAccount {
  id: string;
  channel: Channel;
  provider: string;
  display_name: string;
  status: "active" | "pending" | "disabled";
  created_at: string;
}

export type ApiKeyScope =
  | "events:write"
  | "customers:read"
  | "customers:write"
  | "campaigns:read"
  | "campaigns:write"
  | "messages:read";

export interface ApiKey {
  id: string;
  name: string;
  prefix: string;
  scopes: ApiKeyScope[];
  created_at: string;
  expires_at: string | null;
  last_used_at: string | null;
  revoked_at: string | null;
}

export interface ApiKeyCreated extends ApiKey {
  /** Plain secret, returned exactly once. */
  secret: string;
}

export interface ApiKeyInput {
  name: string;
  scopes: ApiKeyScope[];
  expires_at?: string | null;
}

export interface WebhookEndpoint {
  id: string;
  url: string;
  events: string[];
  status: "active" | "disabled";
  created_at: string;
}

export interface WebhookEndpointCreated extends WebhookEndpoint {
  /** HMAC-SHA256 signing secret, returned exactly once. */
  signing_secret: string;
}

export interface WebhookEndpointInput {
  url: string;
  events: string[];
}

export type Role = "owner" | "admin" | "developer" | "marketer" | "analyst" | "read_only";

/** An organization the signed-in user belongs to (GET /v1/organizations). */
export interface Organization {
  id: string;
  name: string;
  slug: string;
  role: Role;
}
