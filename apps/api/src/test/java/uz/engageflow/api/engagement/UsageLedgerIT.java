package uz.engageflow.api.engagement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import uz.engageflow.platform.billing.BillingService;
import uz.engageflow.platform.billing.UsageEntry;

/** Immutable, idempotent usage ledger and the usage summary (FR-050..FR-053, test strategy: no double billing). */
class UsageLedgerIT extends EngagementTestBase {

    @Autowired
    BillingService billing;

    @Test
    void replayedUsageIsBilledOnceAndSplitByComponent() {
        Org org = newOrg();
        UsageEntry.Usage sms = new UsageEntry.Usage(BillingService.SMS_SEGMENT, 2, "msg-1", null, Instant.now());
        assertThat(billing.record(org.tenant(), sms)).isTrue();
        assertThat(billing.record(org.tenant(), sms)).isFalse(); // provider receipt replay
        assertThat(billing.record(org.tenant(),
                new UsageEntry.Usage(BillingService.TELEGRAM_MESSAGE, 1, "msg-2", null, Instant.now()))).isTrue();
        assertThat(billing.credit(org.tenant(), BillingService.SMS_SEGMENT, 5000, "refund-msg-1", null)).isTrue();
        assertThat(billing.credit(org.tenant(), BillingService.SMS_SEGMENT, 5000, "refund-msg-1", null)).isFalse();

        Res usage = call("GET", "/v1/usage", org.owner());
        assertThat(usage.status()).as(usage.raw().body()).isEqualTo(200);
        JsonNode sms0 = usage.data().get("lines").get(0);
        assertThat(sms0.get("usage_type").asString()).isEqualTo("sms.segment");
        assertThat(sms0.get("quantity").asLong()).isEqualTo(2);
        assertThat(sms0.get("components").get("provider_cost").asLong()).isEqualTo(18000);
        assertThat(sms0.get("components").get("platform_fee").asLong()).isEqualTo(4000);
        assertThat(sms0.get("components").get("credit").asLong()).isEqualTo(-5000);
        assertThat(sms0.get("amount").get("amount_minor").asLong()).isEqualTo(17000);
        assertThat(usage.data().get("total").get("amount_minor").asLong()).isEqualTo(17000 + 1000);
        assertThat(usage.data().get("messages_used").asLong()).isEqualTo(2);

        Res entries = call("GET", "/v1/usage/entries?limit=2", org.owner());
        assertThat(entries.data().size()).isEqualTo(2);
        assertThat(entries.body().get("meta").get("next_cursor").isNull()).isFalse();

        Org other = newOrg();
        assertThat(call("GET", "/v1/usage", other.owner()).data().get("lines").size()).isZero();
    }

    @Test
    void ledgerRowsCannotBeChangedOrDeleted() {
        Org org = newOrg();
        billing.record(org.tenant(), new UsageEntry.Usage(BillingService.SMS_SEGMENT, 1, "msg-x", null, Instant.now()));
        assertThatThrownBy(() -> jdbc.sql("UPDATE usage_ledger SET amount_minor = 0 WHERE tenant_id = :t")
                .param("t", org.tenant().value()).update()).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM usage_ledger WHERE tenant_id = :t")
                .param("t", org.tenant().value()).update()).hasMessageContaining("append-only");
    }

    @Test
    void usageNeedsBillingPermission() {
        Org org = newOrg();
        String key = newApiKey(org.owner(), "customers:read");
        assertThat(call("GET", "/v1/usage", As.key(key)).status()).isEqualTo(403);
        String reader = newApiKey(org.owner(), "usage:read");
        assertThat(call("GET", "/v1/usage", As.key(reader)).status()).isEqualTo(200);
        assertThat(call("GET", "/v1/usage?from=2026-12-02T00:00:00Z&to=2026-12-01T00:00:00Z", As.key(reader))
                .status()).isEqualTo(400);
    }
}
