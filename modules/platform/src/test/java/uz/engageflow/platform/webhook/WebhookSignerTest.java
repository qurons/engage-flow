package uz.engageflow.platform.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import uz.engageflow.kernel.ApplicationException;

class WebhookSignerTest {

    @Test
    void matchesStandardWebhooksReferenceVector() {
        // Test vector from the Standard Webhooks specification.
        String secret = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";
        String sig = WebhookSigner.sign(secret, "msg_p5jXN8AQM9LWM0D4loKWxJek", 1614265330,
                "{\"test\": 2432232314}");
        assertThat(sig).isEqualTo("v1,g0hM9SsE+OTPJTGt/tmIKtSyZlE3uFJELVlNIOLJ1OE=");
    }

    @Test
    void verifiesAnyLiveSecretAndEnforcesReplayWindow() {
        String oldSecret = WebhookSigner.newSecret();
        String newSecret = WebhookSigner.newSecret();
        Instant now = Instant.parse("2026-12-18T10:00:00Z");
        long ts = now.getEpochSecond();
        String header = WebhookSigner.signatureHeader(List.of(newSecret, oldSecret), "whd_1", ts, "{}");
        Duration tolerance = Duration.ofMinutes(5);

        assertThat(WebhookSigner.verify(oldSecret, "whd_1", Long.toString(ts), header, "{}", now, tolerance)).isTrue();
        assertThat(WebhookSigner.verify(newSecret, "whd_1", Long.toString(ts), header, "{}", now, tolerance)).isTrue();
        assertThat(WebhookSigner.verify(newSecret, "whd_1", Long.toString(ts), header, "{ }", now, tolerance)).isFalse();
        assertThat(WebhookSigner.verify(newSecret, "whd_2", Long.toString(ts), header, "{}", now, tolerance)).isFalse();
        assertThat(WebhookSigner.verify(newSecret, "whd_1", Long.toString(ts), header, "{}",
                now.plus(Duration.ofMinutes(6)), tolerance)).isFalse();
    }

    @Test
    void backoffGrowsAndIsCapped() {
        assertThat(WebhookDispatcher.backoff(1)).isBetween(Duration.ofSeconds(24), Duration.ofSeconds(36));
        assertThat(WebhookDispatcher.backoff(3)).isBetween(Duration.ofSeconds(96), Duration.ofSeconds(144));
        assertThat(WebhookDispatcher.backoff(30)).isLessThanOrEqualTo(Duration.ofMinutes(432));
    }

    @Test
    void secretBoxRoundTripsAndRejectsTampering() {
        SecretBox box = new SecretBox(SecretBox.generateKey());
        byte[] sealed = box.seal("whsec_abc");
        assertThat(box.open(sealed)).isEqualTo("whsec_abc");
        sealed[sealed.length - 1] ^= 1;
        assertThatThrownBy(() -> box.open(sealed)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void urlGuardBlocksPrivateTargetsAndPlainHttp() throws Exception {
        UrlGuard strict = new UrlGuard(false);
        assertThatThrownBy(() -> strict.validate("http://example.com/hook", "url")).isInstanceOf(ApplicationException.class);
        assertThatThrownBy(() -> strict.validate("https://127.0.0.1/hook", "url")).isInstanceOf(ApplicationException.class);
        assertThatThrownBy(() -> strict.validate("https://10.1.2.3/hook", "url")).isInstanceOf(ApplicationException.class);
        assertThatThrownBy(() -> strict.validate("https://user:pw@example.com/", "url")).isInstanceOf(ApplicationException.class);
        assertThatThrownBy(() -> strict.validate("https://8.8.8.8:22/", "url")).isInstanceOf(ApplicationException.class);
        assertThat(UrlGuard.isPublic(InetAddress.getByName("169.254.169.254"))).isFalse();
        assertThat(UrlGuard.isPublic(InetAddress.getByName("100.64.0.1"))).isFalse();
        assertThat(UrlGuard.isPublic(InetAddress.getByName("::ffff:10.0.0.1"))).isFalse();
        assertThat(UrlGuard.isPublic(InetAddress.getByName("fd00::1"))).isFalse();
        assertThat(UrlGuard.isPublic(InetAddress.getByName("8.8.8.8"))).isTrue();
        assertThat(strict.validate("https://8.8.8.8/hook", "url").toString()).isEqualTo("https://8.8.8.8/hook");
    }
}
