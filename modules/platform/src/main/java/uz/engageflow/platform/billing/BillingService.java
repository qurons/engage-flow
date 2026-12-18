package uz.engageflow.platform.billing;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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
import uz.engageflow.platform.support.Cursor;
import uz.engageflow.platform.support.Page;
import uz.engageflow.platform.support.Times;
import uz.engageflow.platform.support.Validation;

/**
 * Plans, subscriptions, quota checks and the immutable usage ledger (FR-050..FR-053).
 *
 * <p>Billing never infers usage from mutable message rows (SDD section 4): messaging calls
 * {@link #record} once per billable fact with a stable {@code sourceReference} (e.g. the message
 * id), and the ledger's unique key makes replays harmless. Each fact is split into separate
 * {@code provider_cost} and {@code platform_fee} rows (FR-052).
 */
@Service
public class BillingService {

    public static final String DEFAULT_PLAN = "pilot";
    public static final String SMS_SEGMENT = "sms.segment";
    public static final String TELEGRAM_MESSAGE = "telegram.message";
    public static final List<String> MESSAGE_USAGE_TYPES = List.of(SMS_SEGMENT, TELEGRAM_MESSAGE);
    public static final String LIMIT_MESSAGES_PER_MONTH = "messages_per_month";
    public static final String LIMIT_RECIPIENTS_PER_CAMPAIGN = "recipients_per_campaign";

    private static final TypeReference<Map<String, Long>> LIMITS = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Map<String, Long>>> RATES = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final JsonMapper json;
    private final Clock clock;

    public BillingService(JdbcClient jdbc, PublicIds ids, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.json = json;
        this.clock = clock;
    }

    public record Quote(String usageType, long quantity, long providerCostMinor, long platformFeeMinor,
                        long totalMinor, String currency) {
    }

    /** Usage of one type in a period: billed quantity, total amount and its split by component. */
    public record Line(String usageType, String unit, long quantity, long amountMinor, Map<String, Long> components) {
    }

    public record Summary(Plan.Subscription subscription, Instant from, Instant to, List<Line> lines,
                          long totalMinor, long messagesUsed, Long messagesLimit) {
    }

    // ---- subscriptions ----

    /**
     * The tenant's active subscription. A tenant without one is put on the default plan; an
     * expired period rolls forward to the current calendar month (UTC).
     */
    @Transactional
    public Plan.Subscription subscription(TenantId tenant) {
        Instant now = clock.instant();
        YearMonth month = YearMonth.from(now.atOffset(ZoneOffset.UTC));
        Instant start = month.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant end = month.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        jdbc.sql("""
                INSERT INTO subscriptions (id, tenant_id, plan_id, status, period_start, period_end)
                SELECT :id, :tenant, p.id, 'active', :start, :end FROM plans p WHERE p.code = :plan
                ON CONFLICT (tenant_id) WHERE status IN ('active', 'past_due') DO NOTHING
                """)
                .param("id", ids.newUuid()).param("tenant", tenant.value()).param("plan", DEFAULT_PLAN)
                .param("start", Times.utc(start)).param("end", Times.utc(end))
                .update();
        jdbc.sql("""
                UPDATE subscriptions SET period_start = :start, period_end = :end, updated_at = now()
                WHERE tenant_id = :tenant AND status IN ('active', 'past_due') AND period_end <= :now
                """)
                .param("start", Times.utc(start)).param("end", Times.utc(end)).param("now", Times.utc(now))
                .param("tenant", tenant.value())
                .update();
        return jdbc.sql("""
                        SELECT s.id AS sub_id, s.status, s.period_start, s.period_end, p.*
                        FROM subscriptions s JOIN plans p ON p.id = s.plan_id
                        WHERE s.tenant_id = :tenant AND s.status IN ('active', 'past_due')
                        """)
                .param("tenant", tenant.value())
                .query((rs, n) -> new Plan.Subscription(rs.getObject("sub_id", UUID.class), plan(rs),
                        rs.getString("status"), Times.instant(rs, "period_start"), Times.instant(rs, "period_end")))
                .single();
    }

    // ---- pricing and quota ----

    public Quote quote(Plan plan, String usageType, long quantity) {
        Plan.Rate rate = Optional.ofNullable(plan.rates().get(usageType))
                .orElseThrow(() -> new IllegalStateException("plan " + plan.code() + " has no rate for " + usageType));
        long provider = Math.multiplyExact(rate.providerCostMinor(), quantity);
        long fee = Math.multiplyExact(rate.platformFeeMinor(), quantity);
        return new Quote(usageType, quantity, provider, fee, provider + fee, plan.currency());
    }

    /**
     * Messages counted against {@code messages_per_month} in the current period: billed messages,
     * plus recipients of campaigns launched this period that have not been billed yet (reserved).
     */
    public long messagesUsed(TenantId tenant, Plan.Subscription sub) {
        Long billed = jdbc.sql("""
                        SELECT count(*) FROM usage_ledger
                        WHERE tenant_id = :tenant AND component = 'platform_fee' AND usage_type IN (:types)
                          AND occurred_at >= :from AND occurred_at < :to
                        """)
                .param("tenant", tenant.value()).param("types", MESSAGE_USAGE_TYPES)
                .param("from", Times.utc(sub.periodStart())).param("to", Times.utc(sub.periodEnd()))
                .query(Long.class).single();
        Long reserved = jdbc.sql("""
                        SELECT COALESCE(sum(GREATEST(a.recipient_count - (
                                   SELECT count(*) FROM usage_ledger u
                                   WHERE u.tenant_id = a.tenant_id AND u.campaign_id = a.campaign_id
                                     AND u.component = 'platform_fee' AND u.usage_type IN (:types)), 0)), 0)
                        FROM campaign_audiences a
                        WHERE a.tenant_id = :tenant AND a.created_at >= :from AND a.created_at < :to
                        """)
                .param("tenant", tenant.value()).param("types", MESSAGE_USAGE_TYPES)
                .param("from", Times.utc(sub.periodStart())).param("to", Times.utc(sub.periodEnd()))
                .query(Long.class).single();
        return billed + reserved;
    }

    /** Throws QUOTA_EXCEEDED if sending {@code recipients} more messages would break a plan limit. */
    public void checkCampaignQuota(TenantId tenant, long recipients) {
        Plan.Subscription sub = subscription(tenant);
        // Serialize concurrent launches of one tenant so two of them cannot both pass the check.
        jdbc.sql("SELECT id FROM subscriptions WHERE id = :id FOR UPDATE").param("id", sub.id()).query(UUID.class).single();
        if (!sub.status().equals("active")) {
            throw new ApplicationException(ErrorCode.QUOTA_EXCEEDED, "Subscription is not active");
        }
        Long perCampaign = sub.plan().limit(LIMIT_RECIPIENTS_PER_CAMPAIGN);
        if (perCampaign != null && recipients > perCampaign) {
            throw new ApplicationException(ErrorCode.QUOTA_EXCEEDED,
                    "Audience exceeds the plan limit of " + perCampaign + " recipients per campaign");
        }
        Long monthly = sub.plan().limit(LIMIT_MESSAGES_PER_MONTH);
        if (monthly != null && messagesUsed(tenant, sub) + recipients > monthly) {
            throw new ApplicationException(ErrorCode.QUOTA_EXCEEDED, "Monthly message limit would be exceeded");
        }
    }

    // ---- ledger ----

    /**
     * Records a billable fact at the tenant's current plan rates. Idempotent per
     * (sourceReference, usageType): returns false if it was already recorded.
     */
    @Transactional
    public boolean record(TenantId tenant, UsageEntry.Usage usage) {
        if (usage.sourceReference() == null || usage.sourceReference().isBlank()) {
            throw new IllegalArgumentException("sourceReference is required");
        }
        Plan.Subscription sub = subscription(tenant);
        Quote q = quote(sub.plan(), usage.usageType(), usage.quantity());
        String unit = usage.usageType().substring(usage.usageType().indexOf('.') + 1);
        int inserted = insert(tenant, usage, "provider_cost", unit, q.providerCostMinor(), q.currency())
                + insert(tenant, usage, "platform_fee", unit, q.platformFeeMinor(), q.currency());
        return inserted > 0;
    }

    /** A credit (negative amount), e.g. for a refunded failed send. Idempotent per sourceReference. */
    @Transactional
    public boolean credit(TenantId tenant, String usageType, long amountMinor, String sourceReference, UUID campaignId) {
        if (amountMinor <= 0) {
            throw new IllegalArgumentException("credit amount must be positive");
        }
        String currency = subscription(tenant).plan().currency();
        UsageEntry.Usage usage = new UsageEntry.Usage(usageType, 0, sourceReference, campaignId, clock.instant());
        return insert(tenant, usage, "credit", "credit", -amountMinor, currency) > 0;
    }

    private int insert(TenantId tenant, UsageEntry.Usage usage, String component, String unit, long amount,
                       String currency) {
        return jdbc.sql("""
                        INSERT INTO usage_ledger (id, tenant_id, usage_type, component, quantity, unit, amount_minor,
                                                  currency, source_reference, campaign_id, occurred_at, created_at)
                        VALUES (:id, :tenant, :type, :component, :qty, :unit, :amount, :currency, :ref, :campaign,
                                :occurred, :now)
                        ON CONFLICT (tenant_id, source_reference, usage_type, component) DO NOTHING
                        """)
                .param("id", ids.newUuid()).param("tenant", tenant.value()).param("type", usage.usageType())
                .param("component", component).param("qty", usage.quantity()).param("unit", unit)
                .param("amount", amount).param("currency", currency).param("ref", usage.sourceReference())
                .param("campaign", usage.campaignId())
                .param("occurred", Times.utc(usage.occurredAt() == null ? clock.instant() : usage.occurredAt()))
                .param("now", Times.utc(clock.instant()))
                .update();
    }

    // ---- read side ----

    public Summary summary(TenantPrincipal principal, Instant from, Instant to) {
        principal.require(Permission.BILLING_READ);
        Plan.Subscription sub = subscription(principal.tenantId());
        Instant f = from == null ? sub.periodStart() : from;
        Instant t = to == null ? sub.periodEnd() : to;
        if (!f.isBefore(t)) {
            throw Validation.invalid("from", "must_be_before_to");
        }
        record Row(String usageType, String component, String unit, long quantity, long amount) {
        }
        List<Row> rows = jdbc.sql("""
                        SELECT usage_type, component, min(unit) AS unit, sum(quantity) AS quantity,
                               sum(amount_minor) AS amount
                        FROM usage_ledger
                        WHERE tenant_id = :tenant AND occurred_at >= :from AND occurred_at < :to
                        GROUP BY usage_type, component ORDER BY usage_type, component
                        """)
                .param("tenant", principal.tenant()).param("from", Times.utc(f)).param("to", Times.utc(t))
                .query((rs, n) -> new Row(rs.getString("usage_type"), rs.getString("component"), rs.getString("unit"),
                        rs.getLong("quantity"), rs.getLong("amount")))
                .list();
        Map<String, List<Row>> byType = new LinkedHashMap<>();
        rows.forEach(r -> byType.computeIfAbsent(r.usageType(), k -> new java.util.ArrayList<>()).add(r));
        List<Line> lines = byType.entrySet().stream().map(e -> {
            Map<String, Long> components = new LinkedHashMap<>();
            long quantity = 0;
            String unit = e.getKey().substring(e.getKey().indexOf('.') + 1);
            for (Row r : e.getValue()) {
                components.put(r.component(), r.amount());
                // Each billable fact has one row per component; count its quantity once.
                if (r.component().equals("platform_fee")) {
                    quantity = r.quantity();
                    unit = r.unit();
                }
            }
            long amount = components.values().stream().mapToLong(Long::longValue).sum();
            return new Line(e.getKey(), unit, quantity, amount, components);
        }).toList();
        long total = lines.stream().mapToLong(Line::amountMinor).sum();
        return new Summary(sub, f, t, lines, total, messagesUsed(principal.tenantId(), sub),
                sub.plan().limit(LIMIT_MESSAGES_PER_MONTH));
    }

    public Page<UsageEntry> entries(TenantPrincipal principal, String cursor, int limit) {
        principal.require(Permission.BILLING_READ);
        List<UsageEntry> rows = jdbc.sql("""
                        SELECT * FROM usage_ledger
                        WHERE tenant_id = :tenant AND (CAST(:after AS uuid) IS NULL OR id < :after)
                        ORDER BY id DESC LIMIT :limit
                        """)
                .param("tenant", principal.tenant()).param("after", Cursor.decode(cursor)).param("limit", limit + 1)
                .query(ENTRY).list();
        return Page.of(rows, limit, UsageEntry::id);
    }

    private Plan plan(java.sql.ResultSet rs) throws java.sql.SQLException {
        Map<String, Plan.Rate> rates = new LinkedHashMap<>();
        json.readValue(rs.getString("rates"), RATES).forEach((type, r) -> rates.put(type,
                new Plan.Rate(r.getOrDefault("platform_fee_minor", 0L), r.getOrDefault("provider_cost_minor", 0L))));
        return new Plan(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                rs.getString("currency"), rs.getLong("monthly_fee_minor"),
                Map.copyOf(json.readValue(rs.getString("limits"), LIMITS)), Map.copyOf(rates));
    }

    private static final RowMapper<UsageEntry> ENTRY = (rs, n) -> new UsageEntry(
            rs.getObject("id", UUID.class), rs.getString("usage_type"), rs.getString("component"),
            rs.getLong("quantity"), rs.getString("unit"), rs.getLong("amount_minor"), rs.getString("currency"),
            rs.getString("source_reference"), rs.getObject("campaign_id", UUID.class),
            Times.instant(rs, "occurred_at"), Times.instant(rs, "created_at"));
}
