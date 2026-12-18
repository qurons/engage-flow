package uz.engageflow.platform.template;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SmsSegmentsTest {

    @Test
    void gsm7Limits() {
        assertThat(SmsSegments.count("a".repeat(160))).isEqualTo(new SmsSegments.Count("gsm7", 160, 1));
        assertThat(SmsSegments.count("a".repeat(161)).segments()).isEqualTo(2);
        assertThat(SmsSegments.count("a".repeat(306)).segments()).isEqualTo(2);
        assertThat(SmsSegments.count("a".repeat(307)).segments()).isEqualTo(3);
        assertThat(SmsSegments.count("€".repeat(80))).isEqualTo(new SmsSegments.Count("gsm7", 160, 1));
        assertThat(SmsSegments.count("").segments()).isZero();
    }

    @Test
    void cyrillicAndUzbekTurnedCommaSwitchToUcs2() {
        assertThat(SmsSegments.count("Привет").encoding()).isEqualTo("ucs2");
        assertThat(SmsSegments.count("п".repeat(70)).segments()).isEqualTo(1);
        assertThat(SmsSegments.count("п".repeat(71)).segments()).isEqualTo(2);
        assertThat(SmsSegments.count("o‘zbek").encoding()).isEqualTo("ucs2");
        assertThat(SmsSegments.count("o'zbek").encoding()).isEqualTo("gsm7");
    }
}
