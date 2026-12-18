package uz.engageflow.platform.campaign;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ErrorCode;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.kernel.TenantId;
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.audience.AudienceQuery;
import uz.engageflow.platform.audience.Segment;
import uz.engageflow.platform.audience.SegmentCompiler;
import uz.engageflow.platform.audience.SegmentService;
import uz.engageflow.platform.audit.AuditService;
import uz.engageflow.platform.billing.BillingService;
import uz.engageflow.platform.billing.Plan;
import uz.engageflow.platform.support.Cursor;
import uz.engageflow.platform.support.Page;
import uz.engageflow.platform.support.Times;
import uz.engageflow.platform.support.Validation;
import uz.engageflow.platform.template.SmsSegments;
import uz.engageflow.platform.template.Template;
import uz.engageflow.platform.template.TemplateService;
import uz.engageflow.platform.template.TemplateText;
import uz.engageflow.platform.webhook.WebhookService;

/**
 * Campaign lifecycle (FR-032..FR-035): draft -> preview -> launch (running, or scheduled) -> completed by messaging; draft/scheduled can be cancelled.
 *
 * <p>Launch pins the latest template version and the segment definition, writes an immutable
 * audience snapshot (recipients evaluated with consent/suppression at that moment), checks plan
 * quotas, and emits a {@code campaign.launched} outbox event. It never sends messages itself and
 * never waits for delivery: messaging consumes the outbox event, creates one message per recipient
 * and re-checks consent at dispatch time (API spec section 6).
 */
@Service
public class CampaignService {

    public static final String OUTBOX_LAUNCHED = "campaign.launched";
    public static final String OUTBOX_CANCELLED = "campaign.cancelled";
    static final String LAUNCH_SCOPE = "POST /v1/campaigns/{id}/launch";
    private static final int SAMPLE_SIZE = 5;
    private static final int ESTIMATE_SAMPLE = 200;
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final JsonMapper json;
    private final TemplateService templates;
    private final SegmentService segments;
    private final AudienceQuery audiences;
    private final BillingService billing;
    private final WebhookService webhooks;
    private final AuditService audit;
    private final Clock clock;

    public CampaignService(JdbcClient jdbc, PublicIds ids, JsonMapper json, TemplateService templates,
                           SegmentService segments, AudienceQuery audiences, BillingService billing,
                           WebhookService webhooks, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.json = json;
        this.templates = templates;
        this.segments = segments;
        this.audiences = audiences;
        this.billing = billing;
        this.webhooks = webhooks;
        this.audit = audit;
        this.clock = clock;
    }

    public record Draft(String name, String channel, String purpose, UUID templateId, UUID segmentId,
                        Instant scheduledAt) {
    }

    // ---- drafts ----

    @Transactional
    public Campaign create(TenantPrincipal principal, Draft draft) {
        principal.require(Permission.CAMPAIGNS_WRITE);
        requireName(draft.name());
        requireOneOf("channel", draft.channel(), TemplateService.CHANNELS);
        requireOneOf("purpose", draft.purpose(), TemplateService.PURPOSES);
        checkReferences(principal.tenantId(), draft.channel(), draft.purpose(), draft.templateId(), draft.segmentId());
        checkSchedule(draft.scheduledAt());
        UUID id = ids.newUuid();
        Instant now = clock.instant();
        jdbc.sql("""
                INSERT INTO campaigns (id, tenant_id, name, channel, purpose, template_id, segment_id, scheduled_at,
                                       created_by, created_at, updated_at)
                VALUES (:id, :tenant, :name, :channel, :purpose, :template, :segment, :scheduled, :by, :now, :now)
                """)
                .param("id", id).param("tenant", principal.tenant()).param("name", draft.name().strip())
                .param("channel", draft.channel()).param("purpose", draft.purpose())
                .param("template", draft.templateId()).param("segment", draft.segmentId())
                .param("scheduled", Times.utc(draft.scheduledAt())).param("by", principal.actorId())
                .param("now", Times.utc(now))
                .update();
        audit.record(principal, "campaign.created", "campaign", id, Map.of());
        return find(principal.tenantId(), id).orElseThrow();
    }

    /** Partial update of a draft; null fields keep their value. */
    @Transactional
    public Campaign update(TenantPrincipal principal, UUID campaignId, Draft patch) {
        principal.require(Permission.CAMPAIGNS_WRITE);
        Campaign c = lock(principal.tenantId(), campaignId);
        requireStatus(c, "draft");
        String name = patch.name() == null ? c.name() : requireName(patch.name());
        UUID template = patch.templateId() == null ? c.templateId() : patch.templateId();
        UUID segment = patch.segmentId() == null ? c.segmentId() : patch.segmentId();
        Instant scheduled = patch.scheduledAt() == null ? c.scheduledAt() : patch.scheduledAt();
        if (patch.channel() != null && !patch.channel().equals(c.channel())
                || patch.purpose() != null && !patch.purpose().equals(c.purpose())) {
            throw Validation.invalid("channel", "immutable");
        }
        checkReferences(principal.tenantId(), c.channel(), c.purpose(), template, segment);
        checkSchedule(scheduled);
        jdbc.sql("""
                UPDATE campaigns SET name = :name, template_id = :template, segment_id = :segment,
                       scheduled_at = :scheduled, updated_at = :now
                WHERE tenant_id = :tenant AND id = :id
                """)
                .param("name", name).param("template", template).param("segment", segment)
                .param("scheduled", Times.utc(scheduled)).param("now", Times.utc(clock.instant()))
                .param("tenant", principal.tenant()).param("id", campaignId)
                .update();
        audit.record(principal, "campaign.updated", "campaign", campaignId, Map.of());
        return find(principal.tenantId(), campaignId).orElseThrow();
    }

    public Campaign.WithExecution get(TenantPrincipal principal, UUID campaignId) {
        principal.require(Permission.CAMPAIGNS_READ);
        Campaign c = find(principal.tenantId(), campaignId).orElseThrow(CampaignService::notFound);
        return new Campaign.WithExecution(c, execution(principal.tenantId(), campaignId).orElse(null));
    }

    public Page<Campaign> list(TenantPrincipal principal, String status, String cursor, int limit) {
        principal.require(Permission.CAMPAIGNS_READ);
        List<Campaign> rows = jdbc.sql("""
                        SELECT * FROM campaigns
                        WHERE tenant_id = :tenant AND (CAST(:status AS text) IS NULL OR status = :status)
                          AND (CAST(:after AS uuid) IS NULL OR id < :after)
                        ORDER BY id DESC LIMIT :limit
                        """)
                .param("tenant", principal.tenant()).param("status", status)
                .param("after", Cursor.decode(cursor)).param("limit", limit + 1)
                .query(CAMPAIGN).list();
        return Page.of(rows, limit, Campaign::id);
    }

    // ---- preview ----

    /** Audience breakdown, sample renders, cost estimate and quota check (FR-033). Read-only. */
    public Campaign.Preview preview(TenantPrincipal principal, UUID campaignId) {
        principal.require(Permission.CAMPAIGNS_READ);
        Campaign c = find(principal.tenantId(), campaignId).orElseThrow(CampaignService::notFound);
        Template.WithVersion tv = templates.load(principal.tenantId(), c.templateId());
        Segment segment = segments.find(principal.tenantId(), c.segmentId()).orElseThrow();

        SegmentCompiler.Compiled seg = audiences.segment(segment.definition());
        Map<String, Object> params = new HashMap<>(seg.params());
        params.put("tenant", principal.tenant());
        params.put("channel", c.channel());
        params.put("purpose", c.purpose());
        long[] counts = jdbc.sql(audiences.breakdownSql(c.channel(), c.purpose(), seg.sql()))
                .params(params)
                .query((rs, n) -> new long[] {rs.getLong("matched"), rs.getLong("no_address"),
                        rs.getLong("suppressed"), rs.getLong("no_consent"), rs.getLong("eligible")})
                .single();
        long eligible = counts[4];

        AudienceQuery.Predicate predicate = audiences.eligible(principal.tenantId(), segment.definition(),
                c.channel(), c.purpose());
        Rendering rendering = render(predicate, tv.version(), c.channel(), ESTIMATE_SAMPLE);

        Plan.Subscription sub = billing.subscription(principal.tenantId());
        Campaign.Estimate estimate = estimate(sub.plan(), c.channel(), rendering.unitsPerRecipient(), eligible);
        return new Campaign.Preview(counts[0], counts[1], counts[2], counts[3], eligible,
                rendering.samples().subList(0, Math.min(SAMPLE_SIZE, rendering.samples().size())),
                estimate, quota(principal.tenantId(), sub, eligible));
    }

    private record Rendering(List<Campaign.Sample> samples, double unitsPerRecipient) {
    }

    private Rendering render(AudienceQuery.Predicate predicate, Template.Version version, String channel, int limit) {
        Map<String, Object> params = new HashMap<>(predicate.params());
        params.put("limit", limit);
        List<Campaign.Sample> samples = jdbc.sql("SELECT c.id, c.external_id, c.phone_e164, c.locale,"
                        + " c.attributes::text AS attributes"
                        + " FROM customers c WHERE " + predicate.where() + " ORDER BY c.id LIMIT :limit")
                .params(params)
                .query((rs, n) -> {
                    String locale = rs.getString("locale");
                    String body = version.bodyFor(locale, null);
                    Map<String, Object> attributes = json.readValue(rs.getString("attributes"), MAP);
                    TemplateText.Rendered r = TemplateText.parse(body)
                            .render(TemplateService.contextFor(rs.getString("external_id"), locale, attributes));
                    Integer segmentsCount = channel.equals("sms") ? SmsSegments.count(r.text()).segments() : null;
                    String masked = channel.equals("sms") ? maskPhone(rs.getString("phone_e164")) : "telegram";
                    return new Campaign.Sample(rs.getObject("id", UUID.class), masked, locale, r.text(), r.missing(),
                            segmentsCount);
                })
                .list();
        double units;
        if (!channel.equals("sms")) {
            units = 1.0;
        } else if (samples.isEmpty()) {
            units = SmsSegments.count(version.contents().get(version.defaultLocale())).segments();
        } else {
            units = samples.stream().mapToInt(Campaign.Sample::smsSegments).average().orElse(1.0);
        }
        return new Rendering(samples, Math.max(units, 1.0));
    }

    private Campaign.Estimate estimate(Plan plan, String channel, double unitsPerRecipient, long recipients) {
        String usageType = channel.equals("sms") ? BillingService.SMS_SEGMENT : BillingService.TELEGRAM_MESSAGE;
        long units = (long) Math.ceil(unitsPerRecipient * recipients);
        BillingService.Quote q = billing.quote(plan, usageType, units);
        return new Campaign.Estimate(units, channel.equals("sms") ? "segment" : "message", q.providerCostMinor(),
                q.platformFeeMinor(), q.totalMinor(), q.currency());
    }

    private Campaign.QuotaCheck quota(TenantId tenant, Plan.Subscription sub, long recipients) {
        long used = billing.messagesUsed(tenant, sub);
        Long monthly = sub.plan().limit(BillingService.LIMIT_MESSAGES_PER_MONTH);
        Long perCampaign = sub.plan().limit(BillingService.LIMIT_RECIPIENTS_PER_CAMPAIGN);
        String reason = null;
        if (!sub.status().equals("active")) {
            reason = "subscription_inactive";
        } else if (perCampaign != null && recipients > perCampaign) {
            reason = "recipients_per_campaign";
        } else if (monthly != null && used + recipients > monthly) {
            reason = "messages_per_month";
        }
        return new Campaign.QuotaCheck(reason == null, reason, used, monthly, perCampaign);
    }

    // ---- launch ----

    /**
     * Launches (or schedules, if scheduled_at is in the future) a draft campaign. Requires an
     * Idempotency-Key: a retry with the same key returns the same execution; the same key with a
     * different request body is an IDEMPOTENCY_CONFLICT.
     */
    @Transactional
    public Campaign.WithExecution launch(TenantPrincipal principal, UUID campaignId, String idempotencyKey) {
        principal.require(Permission.CAMPAIGNS_LAUNCH);
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 255) {
            throw Validation.invalid("Idempotency-Key", "required");
        }
        Campaign c = lock(principal.tenantId(), campaignId);
        byte[] requestHash = sha256(campaignId.toString());
        Optional<byte[]> previous = jdbc.sql("""
                        SELECT request_hash FROM idempotency_records
                        WHERE tenant_id = :tenant AND idempotency_key = :key AND operation_scope = :scope
                          AND expires_at > :now
                        """)
                .param("tenant", principal.tenant()).param("key", idempotencyKey).param("scope", LAUNCH_SCOPE)
                .param("now", Times.utc(clock.instant()))
                .query((rs, n) -> rs.getBytes(1)).optional();
        if (previous.isPresent()) {
            if (!Arrays.equals(previous.get(), requestHash)) {
                throw new ApplicationException(ErrorCode.IDEMPOTENCY_CONFLICT,
                        "Idempotency key was already used for a different request");
            }
            return new Campaign.WithExecution(c, execution(principal.tenantId(), campaignId).orElseThrow());
        }
        requireStatus(c, "draft");

        Template.WithVersion tv = templates.load(principal.tenantId(), c.templateId());
        if (!tv.template().status().equals("active")) {
            throw Validation.invalid("template_id", "archived");
        }
        Segment segment = segments.find(principal.tenantId(), c.segmentId()).orElseThrow();
        if (!segment.status().equals("active")) {
            throw Validation.invalid("segment_id", "archived");
        }

        AudienceQuery.Predicate predicate = audiences.eligible(principal.tenantId(), segment.definition(),
                c.channel(), c.purpose());
        long eligible = jdbc.sql("SELECT count(*) FROM customers c WHERE " + predicate.where())
                .params(predicate.params()).query(Long.class).single();
        if (eligible == 0) {
            throw Validation.invalid("segment_id", "empty_audience");
        }
        billing.checkCampaignQuota(principal.tenantId(), eligible);

        Plan.Subscription sub = billing.subscription(principal.tenantId());
        Rendering rendering = render(predicate, tv.version(), c.channel(), ESTIMATE_SAMPLE);

        Instant now = clock.instant();
        Instant dispatchAt = c.scheduledAt() != null && c.scheduledAt().isAfter(now) ? c.scheduledAt() : now;
        String status = dispatchAt.isAfter(now) ? "scheduled" : "running";
        UUID executionId = ids.newUuid();

        // Snapshot in one statement so the count and the recipient rows come from the same snapshot.
        Map<String, Object> params = new HashMap<>(predicate.params());
        params.put("aid", executionId);
        params.put("cid", campaignId);
        params.put("tvid", tv.version().id());
        params.put("segVersion", segment.version());
        params.put("segDef", json.writeValueAsString(segment.definition()));
        params.put("unitsPerRecipient", rendering.unitsPerRecipient());
        params.put("unitPrice", billing.quote(sub.plan(), usageType(c.channel()), 1).totalMinor());
        params.put("currency", sub.plan().currency());
        params.put("dispatchAt", Times.utc(dispatchAt));
        params.put("by", principal.actorId());
        params.put("now", Times.utc(now));
        jdbc.sql("""
                WITH eligible AS (SELECT c.id FROM customers c WHERE %s),
                     counted AS (SELECT count(*) AS n FROM eligible),
                     audience AS (
                         INSERT INTO campaign_audiences (id, tenant_id, campaign_id, template_version_id, segment_version,
                                                         segment_definition, recipient_count, estimated_units,
                                                         estimated_amount_minor, currency, dispatch_at, created_by,
                                                         created_at)
                         SELECT :aid, :tenant, :cid, :tvid, :segVersion, CAST(:segDef AS jsonb), n,
                                CEIL(CAST(:unitsPerRecipient AS numeric) * n),
                                CEIL(CAST(:unitsPerRecipient AS numeric) * n) * :unitPrice,
                                :currency, :dispatchAt, :by, :now
                         FROM counted
                         RETURNING id)
                INSERT INTO campaign_recipients (tenant_id, audience_id, customer_id, created_at)
                SELECT :tenant, (SELECT id FROM audience), e.id, :now FROM eligible e
                """.formatted(predicate.where()))
                .params(params)
                .update();

        jdbc.sql("""
                UPDATE campaigns SET status = :status, launched_at = :now, launched_by = :by, updated_at = :now
                WHERE tenant_id = :tenant AND id = :id
                """)
                .param("status", status).param("now", Times.utc(now)).param("by", principal.actorId())
                .param("tenant", principal.tenant()).param("id", campaignId)
                .update();

        Campaign.Execution execution = execution(principal.tenantId(), campaignId).orElseThrow();
        Map<String, Object> event = eventPayload(c, execution);
        outbox(principal.tenantId(), campaignId, OUTBOX_LAUNCHED, event);
        webhooks.publish(principal.tenantId(), "campaign.launched", publicPayload(c, execution));
        audit.record(principal, "campaign.launched", "campaign", campaignId, Map.of(
                "execution_id", executionId.toString(), "recipient_count", execution.recipientCount(),
                "status", status));
        jdbc.sql("""
                INSERT INTO idempotency_records (tenant_id, operation_scope, idempotency_key, request_hash,
                                                 response_status, response_body, created_at, expires_at)
                VALUES (:tenant, :scope, :key, :hash, 202, CAST(:body AS jsonb), :now, :expires)
                ON CONFLICT (tenant_id, idempotency_key, operation_scope)
                DO UPDATE SET request_hash = EXCLUDED.request_hash, response_body = EXCLUDED.response_body,
                              created_at = EXCLUDED.created_at, expires_at = EXCLUDED.expires_at
                """)
                .param("tenant", principal.tenant()).param("scope", LAUNCH_SCOPE).param("key", idempotencyKey)
                .param("hash", requestHash)
                .param("body", json.writeValueAsString(Map.of("execution_id", executionId.toString())))
                .param("now", Times.utc(now)).param("expires", Times.utc(now.plus(IDEMPOTENCY_TTL)))
                .update();
        return new Campaign.WithExecution(find(principal.tenantId(), campaignId).orElseThrow(), execution);
    }

    /** Cancels a draft or a scheduled campaign. A launched campaign cannot be cancelled here. */
    @Transactional
    public Campaign cancel(TenantPrincipal principal, UUID campaignId) {
        principal.require(Permission.CAMPAIGNS_LAUNCH);
        Campaign c = lock(principal.tenantId(), campaignId);
        if (!c.status().equals("draft") && !c.status().equals("scheduled")) {
            throw Validation.invalid("status", "not_cancellable");
        }
        jdbc.sql("UPDATE campaigns SET status = 'cancelled', updated_at = :now WHERE tenant_id = :tenant AND id = :id")
                .param("now", Times.utc(clock.instant())).param("tenant", principal.tenant()).param("id", campaignId)
                .update();
        if (c.status().equals("scheduled")) {
            Campaign.Execution execution = execution(principal.tenantId(), campaignId).orElseThrow();
            outbox(principal.tenantId(), campaignId, OUTBOX_CANCELLED, eventPayload(c, execution));
            webhooks.publish(principal.tenantId(), "campaign.cancelled", publicPayload(c, execution));
        }
        audit.record(principal, "campaign.cancelled", "campaign", campaignId, Map.of("previous_status", c.status()));
        return find(principal.tenantId(), campaignId).orElseThrow();
    }

    // ---- internal API for messaging ----

    public Optional<Campaign> find(TenantId tenant, UUID campaignId) {
        return jdbc.sql("SELECT * FROM campaigns WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant.value()).param("id", campaignId).query(CAMPAIGN).optional();
    }

    public Optional<Campaign.Execution> execution(TenantId tenant, UUID campaignId) {
        return jdbc.sql("SELECT * FROM campaign_audiences WHERE tenant_id = :tenant AND campaign_id = :id")
                .param("tenant", tenant.value()).param("id", campaignId).query(EXECUTION).optional();
    }

    /** Recipient customer ids of an execution in id order, for batched message creation. */
    public List<UUID> recipients(TenantId tenant, UUID executionId, UUID afterCustomerId, int limit) {
        return jdbc.sql("""
                        SELECT customer_id FROM campaign_recipients
                        WHERE tenant_id = :tenant AND audience_id = :aid
                          AND (CAST(:after AS uuid) IS NULL OR customer_id > :after)
                        ORDER BY customer_id LIMIT :limit
                        """)
                .param("tenant", tenant.value()).param("aid", executionId).param("after", afterCustomerId)
                .param("limit", limit)
                .query(UUID.class).list();
    }

    // ---- helpers ----

    private void outbox(TenantId tenant, UUID campaignId, String type, Map<String, Object> payload) {
        jdbc.sql("""
                INSERT INTO outbox_events (id, tenant_id, aggregate_type, aggregate_id, event_type, payload,
                                           correlation_id, created_at, available_at)
                VALUES (:id, :tenant, 'campaign', :cid, :type, CAST(:payload AS jsonb), :corr, :now, :now)
                """)
                .param("id", ids.newUuid()).param("tenant", tenant.value()).param("cid", campaignId)
                .param("type", type).param("payload", json.writeValueAsString(payload))
                .param("corr", MDC.get("request_id")).param("now", Times.utc(clock.instant()))
                .update();
    }

    /** Internal event for messaging (raw UUIDs). */
    private static Map<String, Object> eventPayload(Campaign c, Campaign.Execution e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("campaign_id", c.id().toString());
        m.put("execution_id", e.id().toString());
        m.put("channel", c.channel());
        m.put("purpose", c.purpose());
        m.put("template_version_id", e.templateVersionId().toString());
        m.put("recipient_count", e.recipientCount());
        m.put("dispatch_at", e.dispatchAt().toString());
        return m;
    }

    /** Customer-facing webhook data (public ids only). */
    private static Map<String, Object> publicPayload(Campaign c, Campaign.Execution e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("campaign_id", PublicIds.format("cmp", c.id()));
        m.put("execution_id", PublicIds.format("exe", e.id()));
        m.put("name", c.name());
        m.put("channel", c.channel());
        m.put("recipient_count", e.recipientCount());
        m.put("dispatch_at", e.dispatchAt().toString());
        return m;
    }

    private void checkReferences(TenantId tenant, String channel, String purpose, UUID templateId, UUID segmentId) {
        if (templateId == null) {
            throw Validation.invalid("template_id", "required");
        }
        if (segmentId == null) {
            throw Validation.invalid("segment_id", "required");
        }
        Template t = templates.find(tenant, templateId)
                .orElseThrow(() -> Validation.invalid("template_id", "not_found"));
        if (!t.status().equals("active")) {
            throw Validation.invalid("template_id", "archived");
        }
        if (!t.channel().equals(channel)) {
            throw Validation.invalid("template_id", "channel_mismatch");
        }
        if (!t.purpose().equals(purpose)) {
            throw Validation.invalid("template_id", "purpose_mismatch");
        }
        Segment s = segments.find(tenant, segmentId).orElseThrow(() -> Validation.invalid("segment_id", "not_found"));
        if (!s.status().equals("active")) {
            throw Validation.invalid("segment_id", "archived");
        }
    }

    private void checkSchedule(Instant scheduledAt) {
        if (scheduledAt != null && scheduledAt.isAfter(clock.instant().plus(Duration.ofDays(90)))) {
            throw Validation.invalid("scheduled_at", "too_far_in_future");
        }
    }

    private Campaign lock(TenantId tenant, UUID campaignId) {
        return jdbc.sql("SELECT * FROM campaigns WHERE tenant_id = :tenant AND id = :id FOR UPDATE")
                .param("tenant", tenant.value()).param("id", campaignId)
                .query(CAMPAIGN).optional().orElseThrow(CampaignService::notFound);
    }

    private static void requireStatus(Campaign c, String status) {
        if (!c.status().equals(status)) {
            throw Validation.invalid("status", "must_be_" + status);
        }
    }

    private static String requireName(String name) {
        if (name == null || name.isBlank() || name.strip().length() > 200) {
            throw Validation.invalid("name", "invalid_length");
        }
        return name.strip();
    }

    private static void requireOneOf(String field, String value, java.util.Set<String> allowed) {
        if (value == null || !allowed.contains(value)) {
            throw Validation.invalid(field, "invalid_value");
        }
    }

    /** +998901234567 -> +99890*****67 */
    static String maskPhone(String phone) {
        if (phone == null || phone.length() < 8) {
            return "***";
        }
        return phone.substring(0, 6) + "*".repeat(phone.length() - 8) + phone.substring(phone.length() - 2);
    }

    private static String usageType(String channel) {
        return channel.equals("sms") ? BillingService.SMS_SEGMENT : BillingService.TELEGRAM_MESSAGE;
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ApplicationException notFound() {
        return new ApplicationException(ErrorCode.RESOURCE_NOT_FOUND, "Campaign not found");
    }

    private static final RowMapper<Campaign> CAMPAIGN = (rs, n) -> new Campaign(
            rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("channel"), rs.getString("purpose"),
            rs.getObject("template_id", UUID.class), rs.getObject("segment_id", UUID.class), rs.getString("status"),
            Times.instant(rs, "scheduled_at"), Times.instant(rs, "launched_at"),
            rs.getObject("launched_by", UUID.class), Times.instant(rs, "created_at"), Times.instant(rs, "updated_at"));

    private static final RowMapper<Campaign.Execution> EXECUTION = (rs, n) -> new Campaign.Execution(
            rs.getObject("id", UUID.class), rs.getObject("campaign_id", UUID.class),
            rs.getObject("template_version_id", UUID.class), rs.getInt("segment_version"),
            rs.getInt("recipient_count"), rs.getLong("estimated_units"), rs.getLong("estimated_amount_minor"),
            rs.getString("currency"), Times.instant(rs, "dispatch_at"), Times.instant(rs, "created_at"));
}
