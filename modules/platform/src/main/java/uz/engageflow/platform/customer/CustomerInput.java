package uz.engageflow.platform.customer;

import java.util.List;
import java.util.Map;

/**
 * Create/update payload. For updates, a null field means "leave unchanged"; attributes are merged
 * (a null attribute value removes that key); tags, when present, replace the full tag set.
 */
public record CustomerInput(String externalId, String phone, String locale, Map<String, Object> attributes,
                            List<String> tags) {
}
