import type {
  ApiKey, ApiKeyCreated, ApiKeyInput, Campaign, CampaignInput, CampaignPreview,
  ConsentInput, ConsentRecord, Customer, CustomerInput, EventAccepted, EventInput,
  EventRecord, Message, Organization, Page, PageParams, ProviderAccount, Segment, SegmentInput, Template,
  TemplateInput, TemplateVersionInput, Usage, WebhookEndpoint, WebhookEndpointCreated, WebhookEndpointInput,
} from "./types";

/**
 * Everything the dashboard needs from the backend. Two implementations:
 * HttpApiClient (real /v1 API) and MockApiClient (in-browser, for building UI before the backend).
 * See dashboard/README.md for the endpoint each method maps to.
 */
export interface ApiClient {
  listOrganizations(): Promise<Organization[]>;

  listCustomers(params?: PageParams & { q?: string }): Promise<Page<Customer>>;
  getCustomer(id: string): Promise<Customer>;
  createCustomer(input: CustomerInput): Promise<Customer>;
  updateCustomer(id: string, patch: CustomerInput): Promise<Customer>;
  listConsents(customerId: string): Promise<ConsentRecord[]>;
  recordConsent(customerId: string, input: ConsentInput): Promise<ConsentRecord>;

  listEvents(params?: PageParams & { customer_id?: string; event_name?: string }): Promise<Page<EventRecord>>;
  ingestEvent(input: EventInput, idempotencyKey: string): Promise<EventAccepted>;

  listTemplates(params?: PageParams): Promise<Page<Template>>;
  createTemplate(input: TemplateInput): Promise<Template>;
  /** Edits are new immutable versions; launched campaigns keep the version they pinned. */
  addTemplateVersion(id: string, input: TemplateVersionInput): Promise<Template>;
  archiveTemplate(id: string): Promise<Template>;

  listSegments(params?: PageParams): Promise<Page<Segment>>;
  createSegment(input: SegmentInput): Promise<Segment>;

  listCampaigns(params?: PageParams): Promise<Page<Campaign>>;
  getCampaign(id: string): Promise<Campaign>;
  createCampaign(input: CampaignInput): Promise<Campaign>;
  previewCampaign(id: string): Promise<CampaignPreview>;
  /** 202: audience snapshot taken and dispatch queued; returns the campaign with its execution. */
  launchCampaign(id: string, idempotencyKey: string): Promise<Campaign>;
  /** Allowed for draft and scheduled campaigns. */
  cancelCampaign(id: string): Promise<Campaign>;
  listCampaignMessages(id: string, params?: PageParams): Promise<Page<Message>>;
  getMessage(id: string): Promise<Message>;

  getUsage(): Promise<Usage>;
  listProviderAccounts(): Promise<ProviderAccount[]>;

  listApiKeys(): Promise<ApiKey[]>;
  createApiKey(input: ApiKeyInput): Promise<ApiKeyCreated>;
  revokeApiKey(id: string): Promise<void>;

  listWebhookEndpoints(): Promise<WebhookEndpoint[]>;
  createWebhookEndpoint(input: WebhookEndpointInput): Promise<WebhookEndpointCreated>;
}
