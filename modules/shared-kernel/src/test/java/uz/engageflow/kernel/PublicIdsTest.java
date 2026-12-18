package uz.engageflow.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PublicIdsTest {

    private final PublicIds ids = new PublicIds(Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void roundTripsUuidThroughPublicId() {
        UUID uuid = ids.newUuid();
        String publicId = PublicIds.format("cus", uuid);

        assertThat(publicId).startsWith("cus_").hasSize(4 + 26);
        assertThat(PublicIds.parse("cus", publicId)).isEqualTo(uuid);
    }

    @Test
    void generatesVersion7Uuids() {
        UUID uuid = ids.newUuid();
        assertThat(uuid.version()).isEqualTo(7);
        assertThat(uuid.variant()).isEqualTo(2);
        assertThat(uuid.getMostSignificantBits() >>> 16)
                .isEqualTo(Instant.parse("2026-12-18T10:00:00Z").toEpochMilli());
    }

    @Test
    void encodesExtremesWithoutLoss() {
        UUID max = new UUID(-1L, -1L);
        UUID zero = new UUID(0L, 0L);
        assertThat(PublicIds.decode(PublicIds.encode(max))).isEqualTo(max);
        assertThat(PublicIds.decode(PublicIds.encode(zero))).isEqualTo(zero);
    }

    @Test
    void rejectsWrongPrefixOrMalformedBody() {
        String publicId = ids.newId("cus");
        assertThatThrownBy(() -> PublicIds.parse("msg", publicId))
                .isInstanceOf(ApplicationException.class)
                .extracting(e -> ((ApplicationException) e).code())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThatThrownBy(() -> PublicIds.parse("cus", "cus_short"))
                .isInstanceOf(ApplicationException.class);
        assertThatThrownBy(() -> PublicIds.parse("cus", null))
                .isInstanceOf(ApplicationException.class);
    }

    @Test
    void laterIdsSortAfterEarlierOnes() {
        PublicIds early = new PublicIds(Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        PublicIds late = new PublicIds(Clock.fixed(Instant.parse("2026-06-01T00:00:00Z"), ZoneOffset.UTC));
        assertThat(early.newId("evt")).isLessThan(late.newId("evt"));
    }
}
