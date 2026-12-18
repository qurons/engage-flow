package uz.engageflow.platform.messaging.campaign;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.TenantId;
import uz.engageflow.platform.campaign.Campaign;
import uz.engageflow.platform.campaign.CampaignService;
import uz.engageflow.platform.messaging.Channel;
import uz.engageflow.platform.messaging.CreateMessageCommand;
import uz.engageflow.platform.messaging.Message;
import uz.engageflow.platform.messaging.MessagePurpose;
import uz.engageflow.platform.messaging.MessageService;
import uz.engageflow.platform.messaging.MessageStatus;
import uz.engageflow.platform.outbox.OutboxWriter;
import uz.engageflow.platform.support.Times;
import uz.engageflow.platform.template.Template;
import uz.engageflow.platform.template.TemplateService;
import uz.engageflow.platform.template.TemplateText;

/**
 * Turns a launched campaign execution into messages (step 4 contract in docs/PLAN.md). Runs from
 * the outbox in batches: each batch creates up to {@code batchSize} messages and, if recipients
 * remain, enqueues the next batch as its own outbox event, so no transaction grows with the
 * audience. Progress lives in campaign_dispatches and message idempotency keys are
 * {@code cmp:<execution>:<customer>}, so a replayed batch creates nothing twice. Consent is
 * re-checked per message by {@link MessageService#create}; scheduled campaigns get
 * next_attempt_at = dispatch_at.
 */
@Component
public class CampaignDispatcher {

    public static final String OUTBOX_BATCH = "campaign.dispatch_batch";

    private static final Logger log = LoggerFactory.getLogger(CampaignDispatcher.class);
    private static final List<String> IN_PIPELINE = List.of(
            MessageStatus.CREATED.name(), MessageStatus.VALIDATED.name(), MessageStatus.POLICY_APPROVED.name(),
            MessageStatus.QUEUED.name(), MessageStatus.PROCESSING.name(), MessageStatus.RETRY_SCHEDULED.name());

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final CampaignService campaigns;
    private final TemplateService templates;
    private final MessageService messages;
    private final OutboxWriter outbox;
    private final java.time.Clock clock;
    private final int batchSize;

    public CampaignDispatcher(JdbcClient jdbc, JsonMapper json, CampaignService campaigns, TemplateService templates,
                              MessageService messages, OutboxWriter outbox, java.time.Clock clock,
                              @Value("${engageflow.messaging.campaign-batch-size:500}") int batchSize) {
        this.jdbc = jdbc;
        this.json = json;
        this.campaigns = campaigns;
        this.templates = templates;
        this.messages = messages;
        this.outbox = outbox;
        this.clock = clock;
        this.batchSize = batchSize;
    }

    record Launch(UUID campaignId, UUID executionId, Channel channel, MessagePurpose purpose, UUID templateVersionId,
                  Instant dispatchAt) {
    }

    Launch parse(String payloadJson) {
        Map<String, Object> p = json.readValue(payloadJson, new TypeReference<Map<String, Object>>() {
        });
        return new Launch(UUID.fromString((String) p.get("campaign_id")), UUID.fromString((String) p.get("execution_id")),
                Channel.fromDb((String) p.get("channel")), MessagePurpose.fromDb((String) p.get("purpose")),
                UUID.fromString((String) p.get("template_version_id")), Instant.parse((String) p.get("dispatch_at")));
    }

    /** Creates the next batch of messages for an execution. Idempotent. */
    @Transactional
    public void dispatchBatch(UUID tenantId, String payloadJson) {
        Launch launch = parse(payloadJson);
        TenantId tenant = new TenantId(tenantId);
        Instant now = clock.instant();

        jdbc.sql("""
                INSERT INTO campaign_dispatches (execution_id, tenant_id, campaign_id, created_at, updated_at)
                VALUES (:exe, :tenant, :campaign, :now, :now) ON CONFLICT (execution_id) DO NOTHING
                """)
                .param("exe", launch.executionId()).param("tenant", tenantId).param("campaign", launch.campaignId())
                .param("now", Times.utc(now)).update();
        record Progress(UUID lastCustomer, boolean done) {
        }
        Progress progress = jdbc.sql("""
                SELECT last_customer_id, creation_done_at IS NOT NULL AS done FROM campaign_dispatches
                WHERE execution_id = :exe AND tenant_id = :tenant FOR UPDATE
                """)
                .param("exe", launch.executionId()).param("tenant", tenantId)
                .query((rs, n) -> new Progress(rs.getObject(1, UUID.class), rs.getBoolean(2))).single();
        if (progress.done()) {
            return;
        }
        Optional<Campaign> campaign = campaigns.find(tenant, launch.campaignId());
        if (campaign.isEmpty() || campaign.get().status().equals("cancelled")) {
            markCreationDone(launch.executionId(), now);
            return;
        }
        Template.Version version = templates.versionById(tenant, launch.templateVersionId())
                .orElseThrow(() -> new IllegalStateException("template version missing for execution " + launch.executionId()));

        List<UUID> recipients = campaigns.recipients(tenant, launch.executionId(), progress.lastCustomer(), batchSize);
        Map<UUID, CustomerRow> customers = load(tenantId, recipients);
        int created = 0;
        for (UUID customerId : recipients) {
            CustomerRow c = customers.get(customerId);
            if (c == null) {
                continue;
            }
            String body = render(version, c);
            if (body.isBlank()) {
                log.warn("Campaign {} rendered an empty body for a recipient; skipped", launch.campaignId());
                continue;
            }
            Message m = messages.create(new CreateMessageCommand(tenantId, customerId, launch.channel(),
                    launch.purpose(), body.length() > 4096 ? body.substring(0, 4096) : body,
                    "cmp:" + launch.executionId() + ":" + customerId, null, launch.campaignId(), null, null,
                    launch.dispatchAt()));
            if (m != null) {
                created++;
            }
        }
        UUID last = recipients.isEmpty() ? progress.lastCustomer() : recipients.getLast();
        jdbc.sql("""
                UPDATE campaign_dispatches SET last_customer_id = :last, created_count = created_count + :n,
                       updated_at = :now WHERE execution_id = :exe
                """)
                .param("last", last).param("n", created).param("now", Times.utc(now))
                .param("exe", launch.executionId()).update();
        if (recipients.size() < batchSize) {
            markCreationDone(launch.executionId(), now);
            refreshCampaign(tenantId, launch.campaignId());
        } else {
            outbox.append(tenantId, "campaign", launch.campaignId(), OUTBOX_BATCH,
                    json.readValue(payloadJson, new TypeReference<Map<String, Object>>() {
                    }));
        }
    }

    /** Stops further batches and cancels messages that have not been handed to a provider. */
    @Transactional
    public int cancel(UUID tenantId, UUID campaignId) {
        jdbc.sql("""
                UPDATE campaign_dispatches SET creation_done_at = COALESCE(creation_done_at, :now), updated_at = :now
                WHERE tenant_id = :tenant AND campaign_id = :campaign
                """)
                .param("now", Times.utc(clock.instant())).param("tenant", tenantId).param("campaign", campaignId)
                .update();
        List<UUID> pending = jdbc.sql("""
                SELECT id FROM messages WHERE tenant_id = :tenant AND campaign_id = :campaign
                  AND status IN ('CREATED', 'VALIDATED', 'POLICY_APPROVED', 'QUEUED', 'RETRY_SCHEDULED')
                """)
                .param("tenant", tenantId).param("campaign", campaignId).query(UUID.class).list();
        int cancelled = 0;
        for (UUID id : pending) {
            if (messages.cancel(tenantId, id, "campaign_cancelled")) {
                cancelled++;
            }
        }
        return cancelled;
    }

    /**
     * scheduled -> running once dispatch time has come; running -> completed once all messages are
     * created and none is still in the send pipeline (receipts may still arrive afterwards).
     */
    @Transactional
    public void refreshCampaign(UUID tenantId, UUID campaignId) {
        Instant now = clock.instant();
        jdbc.sql("""
                UPDATE campaigns c SET status = 'running', updated_at = :now
                FROM campaign_audiences a
                WHERE c.tenant_id = :tenant AND c.id = :campaign AND c.status = 'scheduled'
                  AND a.tenant_id = c.tenant_id AND a.campaign_id = c.id AND a.dispatch_at <= :now
                """)
                .param("now", Times.utc(now)).param("tenant", tenantId).param("campaign", campaignId).update();
        int completed = jdbc.sql("""
                UPDATE campaigns c SET status = 'completed', updated_at = :now
                WHERE c.tenant_id = :tenant AND c.id = :campaign AND c.status = 'running'
                  AND EXISTS (SELECT 1 FROM campaign_dispatches d
                              WHERE d.tenant_id = c.tenant_id AND d.campaign_id = c.id AND d.creation_done_at IS NOT NULL)
                  AND NOT EXISTS (SELECT 1 FROM campaign_dispatches d
                                  WHERE d.tenant_id = c.tenant_id AND d.campaign_id = c.id AND d.creation_done_at IS NULL)
                  AND NOT EXISTS (SELECT 1 FROM messages m
                                  WHERE m.tenant_id = c.tenant_id AND m.campaign_id = c.id AND m.status IN (:pipeline))
                """)
                .param("now", Times.utc(now)).param("tenant", tenantId).param("campaign", campaignId)
                .param("pipeline", IN_PIPELINE).update();
        if (completed > 0) {
            jdbc.sql("UPDATE campaign_dispatches SET completed_at = :now WHERE tenant_id = :tenant AND campaign_id = :campaign")
                    .param("now", Times.utc(now)).param("tenant", tenantId).param("campaign", campaignId).update();
        }
    }

    private void markCreationDone(UUID executionId, Instant now) {
        jdbc.sql("UPDATE campaign_dispatches SET creation_done_at = :now, updated_at = :now WHERE execution_id = :exe")
                .param("now", Times.utc(now)).param("exe", executionId).update();
    }

    record CustomerRow(UUID id, String externalId, String locale, Map<String, Object> attributes) {
    }

    private Map<UUID, CustomerRow> load(UUID tenantId, List<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                SELECT id, external_id, locale, attributes::text AS attributes FROM customers
                WHERE tenant_id = :tenant AND id IN (:ids)
                """)
                .param("tenant", tenantId).param("ids", ids)
                .query((rs, n) -> new CustomerRow(rs.getObject("id", UUID.class), rs.getString("external_id"),
                        rs.getString("locale"), json.readValue(rs.getString("attributes"),
                        new TypeReference<Map<String, Object>>() {
                        })))
                .list().stream().collect(Collectors.toMap(CustomerRow::id, Function.identity()));
    }

    private static String render(Template.Version version, CustomerRow c) {
        String template = version.bodyFor(c.locale(), null);
        if (template == null) {
            return "";
        }
        Map<String, Object> context = new LinkedHashMap<>(TemplateService.contextFor(c.externalId(), c.locale(),
                c.attributes()));
        return TemplateText.parse(template).render(context).text();
    }
}
