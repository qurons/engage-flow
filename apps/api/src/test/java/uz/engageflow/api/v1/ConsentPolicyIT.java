package uz.engageflow.api.v1;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uz.engageflow.api.support.ApiTestBase;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.kernel.TenantId;
import uz.engageflow.platform.consent.Channel;
import uz.engageflow.platform.consent.ConsentService;
import uz.engageflow.platform.consent.MessagePurpose;
import uz.engageflow.platform.consent.PolicyDecision;

/** Test strategy scenario 4: consent revoked after creation but before dispatch is respected. */
class ConsentPolicyIT extends ApiTestBase {

    @Autowired
    ConsentService consents;

    @Test
    void dispatchTimeEvaluationFollowsLatestConsentAndSuppression() {
        TestUser user = newUser("o");
        String org = newOrganization(user);
        String key = newApiKey(user.in(org), "customers:write", "customers:read", "consent:write");
        String customer = call("POST", "/v1/customers", As.key(key), Map.of("external_id", "p1", "phone", "+998901112233"))
                .data().get("id").asString();
        TenantId tenant = new TenantId(PublicIds.parse("org", org));
        UUID customerId = PublicIds.parse("cus", customer);

        assertThat(consents.evaluate(tenant, customerId, Channel.SMS, MessagePurpose.MARKETING))
                .isEqualTo(PolicyDecision.deny(PolicyDecision.CONSENT_MISSING));
        assertThat(consents.evaluate(tenant, customerId, Channel.SMS, MessagePurpose.TRANSACTIONAL).allowed()).isTrue();

        consent(key, customer, "granted");
        assertThat(consents.evaluate(tenant, customerId, Channel.SMS, MessagePurpose.MARKETING).allowed()).isTrue();
        assertThat(consents.evaluate(tenant, customerId, Channel.TELEGRAM, MessagePurpose.MARKETING).allowed()).isFalse();

        consent(key, customer, "revoked");
        assertThat(consents.evaluate(tenant, customerId, Channel.SMS, MessagePurpose.MARKETING))
                .isEqualTo(PolicyDecision.deny(PolicyDecision.CONSENT_REVOKED));

        consent(key, customer, "granted");
        consents.suppress(tenant, Channel.SMS, "+998901112233", "opt_out");
        assertThat(consents.evaluate(tenant, customerId, Channel.SMS, MessagePurpose.MARKETING))
                .isEqualTo(PolicyDecision.deny(PolicyDecision.SUPPRESSED));
        assertThat(consents.evaluate(tenant, customerId, Channel.SMS, MessagePurpose.TRANSACTIONAL).allowed()).isFalse();
    }

    private void consent(String key, String customer, String status) {
        Res res = call("POST", "/v1/customers/" + customer + "/consents", As.key(key),
                Map.of("channel", "sms", "purpose", "marketing", "status", status, "source", "test"));
        assertThat(res.status()).isEqualTo(201);
    }
}
