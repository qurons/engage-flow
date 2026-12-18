package uz.engageflow.platform.audience;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.TenantId;

/**
 * Builds the eligible-audience predicate for a campaign: segment rules, plus channel reachability,
 * plus policy. Policy mirrors {@code consent.ConsentRules}: a suppressed address is never eligible;
 * marketing needs the latest marketing consent for the channel to be {@code granted}; transactional
 * messages are excluded only if the latest transactional record is {@code revoked}.
 *
 * <p>This is evaluated when the audience snapshot is taken. Messaging must evaluate consent and
 * suppression again at dispatch time (API spec section 6); a snapshot never grants consent.
 */
@Component
public class AudienceQuery {

    private final JsonMapper json;
    private final Clock clock;

    public AudienceQuery(JsonMapper json, Clock clock) {
        this.json = json;
        this.clock = clock;
    }

    public record Predicate(String where, Map<String, Object> params) {
    }

    /** Predicate over {@code customers c} with params {@code tenant}, {@code channel}, {@code purpose}. */
    public Predicate eligible(TenantId tenant, Map<String, Object> definition, String channel, String purpose) {
        SegmentCompiler.Compiled seg = SegmentCompiler.compile(definition, json, clock);
        Map<String, Object> params = new HashMap<>(seg.params());
        params.put("tenant", tenant.value());
        params.put("channel", channel);
        params.put("purpose", purpose);
        String where = "c.tenant_id = :tenant AND " + seg.sql()
                + " AND " + reachable(channel) + " AND " + policy(channel, purpose);
        return new Predicate(where, params);
    }

    /**
     * Counting query for the preview: every matched customer falls in exactly one bucket, checked in
     * this order: no address for the channel, suppressed, no consent, eligible.
     */
    public String breakdownSql(String channel, String purpose, String segmentSql) {
        return """
                SELECT count(*) AS matched,
                       count(*) FILTER (WHERE NOT (%1$s)) AS no_address,
                       count(*) FILTER (WHERE (%1$s) AND NOT (%2$s)) AS suppressed,
                       count(*) FILTER (WHERE (%1$s) AND (%2$s) AND NOT (%3$s)) AS no_consent,
                       count(*) FILTER (WHERE (%1$s) AND (%2$s) AND (%3$s)) AS eligible
                FROM customers c
                WHERE c.tenant_id = :tenant AND %4$s
                """.formatted(reachable(channel), notSuppressed(channel), consent(purpose), segmentSql);
    }

    public SegmentCompiler.Compiled segment(Map<String, Object> definition) {
        return SegmentCompiler.compile(definition, json, clock);
    }

    static String reachable(String channel) {
        return switch (channel) {
            case "sms" -> "c.phone_e164 IS NOT NULL";
            case "telegram" -> "EXISTS (SELECT 1 FROM customer_identifiers ci WHERE ci.tenant_id = c.tenant_id"
                    + " AND ci.customer_id = c.id AND ci.type = 'telegram_chat_id')";
            default -> throw new IllegalArgumentException("unsupported channel");
        };
    }

    static String policy(String channel, String purpose) {
        return notSuppressed(channel) + " AND " + consent(purpose);
    }

    /** Same address hash as ConsentService.addressHash: SHA-256 of "sms:" + E.164 phone. */
    static String notSuppressed(String channel) {
        if (!channel.equals("sms")) {
            return "TRUE";
        }
        return "NOT EXISTS (SELECT 1 FROM suppressions s WHERE s.tenant_id = c.tenant_id AND s.channel = 'sms'"
                + " AND s.address_hash = sha256(convert_to('sms:' || c.phone_e164, 'UTF8')))";
    }

    static String consent(String purpose) {
        String latest = "(SELECT cr.status FROM consent_records cr WHERE cr.tenant_id = c.tenant_id"
                + " AND cr.customer_id = c.id AND cr.channel = :channel AND cr.purpose = :purpose"
                + " ORDER BY cr.recorded_at DESC, cr.created_at DESC, cr.id DESC LIMIT 1)";
        return switch (purpose) {
            case "marketing" -> "COALESCE(" + latest + " = 'granted', FALSE)";
            case "transactional" -> latest + " IS DISTINCT FROM 'revoked'";
            default -> throw new IllegalArgumentException("unsupported purpose");
        };
    }
}
