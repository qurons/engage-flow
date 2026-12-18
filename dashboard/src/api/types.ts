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

/** An immutable template version: one body per locale, with a default-locale fallback. */
export interface TemplateVersion {
  id: string;
  version: number;
  default_locale: string;
  contents: Record<string, string>;
  variables: string[];
  created_at: string;
}

export interface Template {
  id: string;
  name: string;
  channel: Channel;
  purpose: ConsentPurpose;
  status: "active" | "archived";
  latest_version: number;
  /** Summary of the current version's default locale. */
  version: number;
  locale: string | null;
  content: string | null;
  variables: string[] | null;
  current: TemplateVersion | null;
  created_at: string;
  updated_at: string;
}

export interface TemplateInput {
  name: string;
  channel: Channel;
  purpose: ConsentPurpose;
  default_locale: string;
  contents: Record<string, string>;
}

export interface TemplateVersionInput {
  default_locale: string;
  contents: Record<string, string>;
}

export type SegmentOperator =
  | "eq" | "neq" | "in" | "contains" | "exists" | "not_exists" | "gt" | "gte" | "lt" | "lte"
  | "has" | "not_has" | "after" | "before" | "performed" | "not_performed";

export interface SegmentCondition {
  /** `attributes.<key>`, `tag`/`tags`, `locale`, `external_id`, `created_at` or `event` */
  field: string;
  op: SegmentOperator;
  value?: string | number | string[];
  within_days?: number;
}

/** JSON rule tree (max depth 3, 50 conditions); an empty list matches every customer. */
export interface SegmentDefinition {
  match?: "all" | "any";
  conditions: (SegmentCondition | SegmentDefinition)[];
}

export interface Segment {
  id: string;
  name: string;
  definition: SegmentDefinition;
  version: number;
  status: "active" | "archived";
  /** Only with GET /v1/segments/{id}?count=true. */
  customer_count: number | null;
  created_at: string;
  updated_at: string;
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

/** The immutable audience snapshot taken at launch; its id is the execution id. */
export interface CampaignExecution {
  id: string;
  template_version_id: string;
  segment_version: number;
  recipient_count: number;
  estimated_units: number;
  estimated_amount_minor: number;
  currency: string;
  dispatch_at: string;
  created_at: string;
}

/** Recipients get the template body for their own locale, falling back to the template's default. */
export interface Campaign {
  id: string;
  name: string;
  channel: Channel;
  purpose: ConsentPurpose;
  segment_id: string;
  template_id: string;
  status: CampaignStatus;
  scheduled_at: string | null;
  launched_at: string | null;
  execution_id: string | null;
  recipient_count: number | null;
  execution: CampaignExecution | null;
  /** Not on the API's campaign resource; the dashboard derives it from GET /v1/messages?campaign_id=. */
  stats?: MessageStats;
  created_at: string;
  updated_at: string;
}

export interface CampaignInput {
  name: string;
  channel: Channel;
  purpose: ConsentPurpose;
  segment_id: string;
  template_id: string;
  scheduled_at?: string | null;
}

export interface PreviewSample {
  customer_id: string;
  recipient_masked: string;
  locale: string;
  rendered: string;
  missing_variables: string[];
  sms_segments: number | null;
}

export interface CostEstimate {
  units: number;
  unit: string;
  provider_cost_minor: number;
  platform_fee_minor: number;
  total_minor: number;
  currency: string;
}

export interface QuotaCheck {
  allowed: boolean;
  reason: string | null;
  messages_used: number;
  messages_limit: number | null;
  recipients_per_campaign_limit: number | null;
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
  estimate?: CostEstimate;
  quota?: QuotaCheck;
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
  /** Present on GET /v1/messages/{id}; list rows omit it. */
  attempts: MessageAttempt[];
  purpose?: ConsentPurpose;
  provider?: string | null;
  accepted_at?: string | null;
  delivered_at?: string | null;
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
  /** Amount split, e.g. provider_cost / platform_fee / credit (minor units). */
  components?: Record<string, number>;
}

export interface Plan {
  code: string;
  name: string;
  currency?: string;
  monthly_fee_minor?: number;
  limits?: Record<string, number>;
}

export interface Usage {
  period_start: string;
  period_end: string;
  plan: Plan;
  lines: UsageLine[];
  total: Money;
  messages_used?: number;
  messages_limit?: number | null;
}

export interface ProviderAccount {
  id: string;
  channel: Channel;
  provider: string;
  display_name: string;
  status: "active" | "pending" | "disabled";
  platform_default?: boolean;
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
  description?: string | null;
  events: string[];
  status: "active" | "disabled";
  created_at: string;
  updated_at?: string;
}

export interface WebhookEndpointCreated extends WebhookEndpoint {
  /** HMAC-SHA256 signing secret, returned exactly once. */
  signing_secret: string;
}

export interface WebhookEndpointInput {
  url: string;
  description?: string;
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
