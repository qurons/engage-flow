package uz.engageflow.platform.consent;

import java.util.Arrays;
import java.util.Locale;
import uz.engageflow.platform.support.Validation;

/** Transactional and marketing communication are governed separately (security doc section 5). */
public enum MessagePurpose {
    MARKETING, TRANSACTIONAL;

    public String dbValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static MessagePurpose parse(String value, String field) {
        return Arrays.stream(values()).filter(p -> p.dbValue().equals(value)).findFirst()
                .orElseThrow(() -> Validation.invalid(field, "invalid_value"));
    }
}
