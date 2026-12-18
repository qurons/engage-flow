package uz.engageflow.platform.messaging;

import java.util.Locale;

public enum Channel {
    SMS, TELEGRAM;

    public String dbValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Channel fromDb(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }
}
