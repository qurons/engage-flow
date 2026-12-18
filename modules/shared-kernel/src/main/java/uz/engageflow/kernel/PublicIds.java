package uz.engageflow.kernel;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Opaque, prefixed public identifiers such as {@code cus_01jf...}. The body is a
 * time-ordered UUIDv7 rendered in Crockford base32 (26 chars), so ids sort by
 * creation time without exposing sequential database ids (API spec section 1).
 */
public final class PublicIds {

    private static final char[] ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz".toCharArray();
    private static final Pattern PREFIX = Pattern.compile("[a-z]{2,8}");
    private static final Pattern BODY = Pattern.compile("[0-9a-hjkmnp-tv-z]{26}");

    private final Clock clock;
    private final SecureRandom random;

    public PublicIds(Clock clock) {
        this.clock = clock;
        this.random = new SecureRandom();
    }

    public static PublicIds system() {
        return new PublicIds(Clock.systemUTC());
    }

    /** New UUIDv7 (RFC 9562): 48-bit unix millis, version 7, variant 10, random rest. */
    public UUID newUuid() {
        long millis = clock.millis();
        long randA = random.nextInt(1 << 12);
        long msb = (millis << 16) | (0x7L << 12) | randA;
        long lsb = (random.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(msb, lsb);
    }

    public String newId(String prefix) {
        return format(prefix, newUuid());
    }

    public static String format(String prefix, UUID uuid) {
        requirePrefix(prefix);
        return prefix + "_" + encode(uuid);
    }

    /** Parses {@code prefix_body} back to its UUID; rejects a wrong prefix or malformed body. */
    public static UUID parse(String expectedPrefix, String publicId) {
        requirePrefix(expectedPrefix);
        if (publicId == null) {
            throw invalid();
        }
        String id = publicId.toLowerCase(Locale.ROOT);
        if (!id.startsWith(expectedPrefix + "_")) {
            throw invalid();
        }
        String body = id.substring(expectedPrefix.length() + 1);
        if (!BODY.matcher(body).matches()) {
            throw invalid();
        }
        return decode(body);
    }

    private static void requirePrefix(String prefix) {
        if (prefix == null || !PREFIX.matcher(prefix).matches()) {
            throw new IllegalArgumentException("prefix must be 2-8 lowercase letters");
        }
    }

    private static ApplicationException invalid() {
        // Malformed ids are reported as not found so callers cannot probe id formats.
        return new ApplicationException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found");
    }

    static String encode(UUID uuid) {
        // 128 bits -> 26 base32 chars (130 bits, top 2 bits zero).
        long hi = uuid.getMostSignificantBits();
        long lo = uuid.getLeastSignificantBits();
        char[] out = new char[26];
        for (int i = 25; i >= 0; i--) {
            int idx = (int) (lo & 0x1F);
            out[i] = ALPHABET[idx];
            lo = (lo >>> 5) | ((hi & 0x1F) << 59);
            hi = hi >>> 5;
        }
        return new String(out);
    }

    static UUID decode(String body) {
        long hi = 0;
        long lo = 0;
        for (int i = 0; i < 26; i++) {
            int v = indexOf(body.charAt(i));
            hi = (hi << 5) | (lo >>> 59);
            lo = (lo << 5) | v;
        }
        return new UUID(hi, lo);
    }

    private static int indexOf(char c) {
        for (int i = 0; i < ALPHABET.length; i++) {
            if (ALPHABET[i] == c) {
                return i;
            }
        }
        throw invalid();
    }
}
