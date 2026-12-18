package uz.engageflow.platform.consent;

import java.util.Arrays;
import java.util.Locale;
import uz.engageflow.platform.support.Validation;

public enum Channel {
    SMS, TELEGRAM, EMAIL, PUSH;

    public String dbValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Channel parse(String value, String field) {
        return Arrays.stream(values()).filter(c -> c.dbValue().equals(value)).findFirst()
                .orElseThrow(() -> Validation.invalid(field, "invalid_value"));
    }
}
