package uz.engageflow.api.v1;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.audience.Segment;
import uz.engageflow.platform.billing.BillingService;
import uz.engageflow.platform.billing.UsageEntry;
import uz.engageflow.platform.campaign.Campaign;
import uz.engageflow.platform.template.Template;
import uz.engageflow.platform.webhook.WebhookEndpoint;

/** Public JSON for templates, segments, campaigns, usage and webhooks (step 4). */
final class EngagementDtos {

    private EngagementDtos() {
    }

    static String pid(String prefix, UUID uuid) {
        return uuid == null ? null : PublicIds.format(prefix, uuid);
    }

    record TemplateVersionDto(String id, int version, String defaultLocale, Map<String, String> contents,
                              List<String> variables, Instant createdAt) {
        static TemplateVersionDto of(Template.Version v) {
            return new TemplateVersionDto(pid("tplv", v.id()), v.version(), v.defaultLocale(), v.contents(),
                    v.variables(), v.createdAt());
        }
    }

    /**
     * {@code locale}, {@code content}, {@code version} and {@code variables} summarize the current version's
     * default locale for simple clients; {@code current.contents} has every locale.
     */
    record TemplateDto(String id, String name, String channel, String purpose, String status, int latestVersion,
                       int version, String locale, String content, List<String> variables,
                       TemplateVersionDto current, Instant createdAt, Instant updatedAt) {
        static TemplateDto of(Template t) {
            return of(t, null);
        }

        static TemplateDto of(Template.WithVersion tv) {
            return of(tv.template(), tv.version());
        }

        static TemplateDto of(Template t, Template.Version v) {
            return new TemplateDto(pid("tpl", t.id()), t.name(), t.channel(), t.purpose(), t.status(),
                    t.latestVersion(), t.latestVersion(), v == null ? null : v.defaultLocale(),
                    v == null ? null : v.contents().get(v.defaultLocale()), v == null ? null : v.variables(),
                    v == null ? null : TemplateVersionDto.of(v), t.createdAt(), t.updatedAt());
        }
    }

    record SegmentDto(String id, String name, Map<String, Object> definition, int version, String status,
                      Long customerCount, Instant createdAt, Instant updatedAt) {
        static SegmentDto of(Segment s) {
            return of(s, null);
        }

        static SegmentDto of(Segment s, Long count) {
            return new SegmentDto(pid("seg", s.id()), s.name(), s.definition(), s.version(), s.status(), count,
                    s.createdAt(), s.updatedAt());
        }
    }

    record ExecutionDto(String id, String templateVersionId, int segmentVersion, int recipientCount,
                        long estimatedUnits, long estimatedAmountMinor, String currency, Instant dispatchAt,
                        Instant createdAt) {
        static ExecutionDto of(Campaign.Execution e) {
            return e == null ? null : new ExecutionDto(pid("exe", e.id()), pid("tplv", e.templateVersionId()),
                    e.segmentVersion(), e.recipientCount(), e.estimatedUnits(), e.estimatedAmountMinor(),
                    e.currency(), e.dispatchAt(), e.createdAt());
        }
    }

    record CampaignDto(String id, String name, String channel, String purpose, String templateId, String segmentId,
                       String status, Instant scheduledAt, Instant launchedAt, String executionId,
                       Integer recipientCount, ExecutionDto execution, Instant createdAt, Instant updatedAt) {
        static CampaignDto of(Campaign c) {
            return of(c, null);
        }

        static CampaignDto of(Campaign.WithExecution ce) {
            return of(ce.campaign(), ce.execution());
        }

        static CampaignDto of(Campaign c, Campaign.Execution e) {
            return new CampaignDto(pid("cmp", c.id()), c.name(), c.channel(), c.purpose(), pid("tpl", c.templateId()),
                    pid("seg", c.segmentId()), c.status(), c.scheduledAt(), c.launchedAt(),
                    e == null ? null : pid("exe", e.id()), e == null ? null : e.recipientCount(), ExecutionDto.of(e),
                    c.createdAt(), c.updatedAt());
        }
    }

    record Money(long amountMinor, String currency) {
    }

    record SampleDto(String customerId, String recipientMasked, String locale, String rendered,
                     List<String> missingVariables, Integer smsSegments) {
        static SampleDto of(Campaign.Sample s) {
            return new SampleDto(pid("cus", s.customerId()), s.recipientMasked(), s.locale(), s.text(),
                    s.missingVariables(), s.smsSegments());
        }
    }

    /**
     * Matched customers split into exactly one bucket each: no address for the channel, suppressed,
     * no consent, or recipient. {@code estimated_messages} is in billing units (SMS segments or Telegram
     * messages); {@code estimate} has the cost split.
     */
    record PreviewDto(long matchedCount, long recipientCount, long excludedNoAddress, long excludedSuppressed,
                      long excludedNoConsent, long estimatedMessages, Money estimatedCost, List<SampleDto> sample,
                      Campaign.Estimate estimate, Campaign.QuotaCheck quota) {
        static PreviewDto of(Campaign.Preview p) {
            return new PreviewDto(p.matched(), p.eligible(), p.noAddress(), p.suppressed(), p.noConsent(),
                    p.estimate().units(), new Money(p.estimate().totalMinor(), p.estimate().currency()),
                    p.samples().stream().map(SampleDto::of).toList(), p.estimate(), p.quota());
        }
    }

    record PlanDto(String code, String name, String currency, long monthlyFeeMinor, Map<String, Long> limits) {
    }

    /** {@code included} is the plan's free allowance for the type (none on current plans). */
    record UsageLineDto(String usageType, String unit, long quantity, long included, Money amount,
                        Map<String, Long> components) {
    }

    record UsageSummaryDto(PlanDto plan, Instant periodStart, Instant periodEnd, Instant from, Instant to,
                           List<UsageLineDto> lines, Money total, long messagesUsed, Long messagesLimit) {
        static UsageSummaryDto of(BillingService.Summary s) {
            var plan = s.subscription().plan();
            String currency = plan.currency();
            return new UsageSummaryDto(new PlanDto(plan.code(), plan.name(), currency, plan.monthlyFeeMinor(),
                    plan.limits()), s.subscription().periodStart(), s.subscription().periodEnd(), s.from(), s.to(),
                    s.lines().stream().map(l -> new UsageLineDto(l.usageType(), l.unit(), l.quantity(), 0,
                            new Money(l.amountMinor(), currency), l.components())).toList(),
                    new Money(s.totalMinor(), currency), s.messagesUsed(), s.messagesLimit());
        }
    }

    record UsageEntryDto(String id, String usageType, String component, long quantity, String unit, long amountMinor,
                         String currency, String sourceReference, String campaignId, Instant occurredAt,
                         Instant createdAt) {
        static UsageEntryDto of(UsageEntry e) {
            return new UsageEntryDto(pid("usg", e.id()), e.usageType(), e.component(), e.quantity(), e.unit(),
                    e.amountMinor(), e.currency(), e.sourceReference(), pid("cmp", e.campaignId()), e.occurredAt(),
                    e.createdAt());
        }
    }

    /** {@code signing_secret} is present only in the create and rotate responses. */
    record WebhookEndpointDto(String id, String url, String description, List<String> events, String status,
                              @com.fasterxml.jackson.annotation.JsonInclude(
                                      com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String signingSecret,
                              Instant createdAt, Instant updatedAt) {
        static WebhookEndpointDto of(WebhookEndpoint e) {
            return of(e, null);
        }

        static WebhookEndpointDto of(WebhookEndpoint e, String secret) {
            return new WebhookEndpointDto(pid("whe", e.id()), e.url(), e.description(), e.eventTypes(), e.status(),
                    secret, e.createdAt(), e.updatedAt());
        }
    }

    record WebhookDeliveryDto(String id, String eventId, String eventType, String status, int attempts,
                              Instant nextAttemptAt, Integer lastStatusCode, String lastError, Instant deliveredAt,
                              Instant createdAt) {
        static WebhookDeliveryDto of(WebhookEndpoint.Delivery d) {
            return new WebhookDeliveryDto(pid("whd", d.id()), pid("wev", d.eventId()), d.eventType(), d.status(),
                    d.attempts(), d.status().equals("pending") ? d.nextAttemptAt() : null, d.lastStatusCode(),
                    d.lastError(), d.deliveredAt(), d.createdAt());
        }
    }
}
