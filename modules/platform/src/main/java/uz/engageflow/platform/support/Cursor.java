package uz.engageflow.platform.support;

import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.UUID;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ApplicationException.FieldIssue;
import uz.engageflow.kernel.ErrorCode;

/** Opaque keyset-pagination cursor: the last seen (time-ordered) id, base64url-encoded. */
public final class Cursor {

    private Cursor() {
    }

    public static String encode(UUID id) {
        ByteBuffer buf = ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf.array());
    }

    public static UUID decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(cursor);
            if (bytes.length != 16) {
                throw new IllegalArgumentException();
            }
            ByteBuffer buf = ByteBuffer.wrap(bytes);
            return new UUID(buf.getLong(), buf.getLong());
        } catch (IllegalArgumentException e) {
            throw new ApplicationException(ErrorCode.VALIDATION_ERROR, "Request validation failed",
                    java.util.List.of(new FieldIssue("cursor", "invalid_format")));
        }
    }
}
