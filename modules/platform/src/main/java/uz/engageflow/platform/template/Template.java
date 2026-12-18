package uz.engageflow.platform.template;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record Template(UUID id, String name, String channel, String purpose, String status, int latestVersion,
                       Instant createdAt, Instant updatedAt) {

    /** An immutable template version: locale -> body, plus the variables those bodies use. */
    public record Version(UUID id, UUID templateId, int version, String defaultLocale, Map<String, String> contents,
                          List<String> variables, Instant createdAt) {

        /** Body for a locale, falling back to {@code preferred} and then to the default locale. */
        public String bodyFor(String locale, String preferred) {
            if (locale != null && contents.containsKey(locale)) {
                return contents.get(locale);
            }
            if (locale != null && locale.length() > 2 && contents.containsKey(locale.substring(0, 2))) {
                return contents.get(locale.substring(0, 2));
            }
            if (preferred != null && contents.containsKey(preferred)) {
                return contents.get(preferred);
            }
            return contents.get(defaultLocale);
        }
    }

    public record WithVersion(Template template, Version version) {
    }
}
