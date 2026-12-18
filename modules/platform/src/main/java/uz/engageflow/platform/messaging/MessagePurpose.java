package uz.engageflow.platform.messaging;

import java.util.Locale;

public enum MessagePurpose {
    MARKETING, TRANSACTIONAL;

    public String dbValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static MessagePurpose fromDb(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }
}
