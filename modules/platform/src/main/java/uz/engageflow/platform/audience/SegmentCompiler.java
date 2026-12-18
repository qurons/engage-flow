package uz.engageflow.platform.audience;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.platform.support.Validation;

/**
 * Compiles a segment definition (JSON rule tree) into a parameterized SQL predicate over
 * {@code customers c}. User input only ever becomes bind parameters; field names, operators and
 * keys are checked against allow-lists, so a definition cannot inject SQL.
 *
 * <pre>
 * {"match": "all", "conditions": [
 *   {"field": "attributes.city", "op": "eq", "value": "Tashkent"},
 *   {"field": "tag", "op": "has", "value": "vip"},
 *   {"match": "any", "conditions": [
 *     {"field": "locale", "op": "in", "value": ["uz", "ru"]},
 *     {"field": "event", "op": "performed", "value": "order.created", "within_days": 30}
 *   ]}
 * ]}
 * </pre>
 *
 * Fields: {@code attributes.<key>} (eq, neq, in, contains, exists, not_exists, gt, gte, lt, lte),
 * {@code tag} or {@code tags} (has / contains, not_has), {@code locale} (eq, neq, in), {@code external_id} (exists, not_exists),
 * {@code created_at} (after, before), {@code event} (performed, not_performed; optional within_days).
 * An empty {@code conditions} list matches every customer.
 */
public final class SegmentCompiler {

    public static final int MAX_DEPTH = 3;
    public static final int MAX_CONDITIONS = 50;

    private static final Pattern ATTRIBUTE_KEY = Pattern.compile("[A-Za-z0-9_]{1,64}");
    private static final Pattern EVENT_NAME = Pattern.compile("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*");
    private static final Pattern LOCALE = Pattern.compile("[a-z]{2}(-[A-Z]{2})?");
    private static final Set<String> GROUP_KEYS = Set.of("match", "conditions");

    public record Compiled(String sql, Map<String, Object> params) {
    }

    private final JsonMapper json;
    private final Clock clock;
    private final Map<String, Object> params = new LinkedHashMap<>();
    private int conditionCount;

    private SegmentCompiler(JsonMapper json, Clock clock) {
        this.json = json;
        this.clock = clock;
    }

    /** Validates and compiles; parameter names are prefixed with {@code seg_} to avoid collisions. */
    public static Compiled compile(Map<String, Object> definition, JsonMapper json, Clock clock) {
        SegmentCompiler c = new SegmentCompiler(json, clock);
        String sql = c.group(definition, "definition", 1);
        return new Compiled(sql, Map.copyOf(c.params));
    }

    private String group(Object node, String path, int depth) {
        if (!(node instanceof Map<?, ?> map)) {
            throw Validation.invalid(path, "must_be_object");
        }
        if (depth > MAX_DEPTH) {
            throw Validation.invalid(path, "too_deep");
        }
        if (!GROUP_KEYS.containsAll(map.keySet())) {
            throw Validation.invalid(path, "unknown_key");
        }
        Object match = map.containsKey("match") ? map.get("match") : "all";
        String joiner = switch (String.valueOf(match)) {
            case "all" -> " AND ";
            case "any" -> " OR ";
            default -> throw Validation.invalid(path + ".match", "invalid_value");
        };
        Object conditions = map.get("conditions");
        if (conditions == null) {
            conditions = List.of();
        }
        if (!(conditions instanceof List<?> list)) {
            throw Validation.invalid(path + ".conditions", "must_be_array");
        }
        if (list.isEmpty()) {
            return depth == 1 ? "TRUE" : (joiner.equals(" AND ") ? "TRUE" : "FALSE");
        }
        StringBuilder sql = new StringBuilder("(");
        for (int i = 0; i < list.size(); i++) {
            String childPath = path + ".conditions[" + i + "]";
            Object child = list.get(i);
            if (i > 0) {
                sql.append(joiner);
            }
            if (child instanceof Map<?, ?> m && (m.containsKey("conditions") || m.containsKey("match"))) {
                sql.append(group(child, childPath, depth + 1));
            } else {
                sql.append(condition(child, childPath));
            }
        }
        return sql.append(')').toString();
    }

    private String condition(Object node, String path) {
        if (!(node instanceof Map<?, ?> map)) {
            throw Validation.invalid(path, "must_be_object");
        }
        if (++conditionCount > MAX_CONDITIONS) {
            throw Validation.invalid(path, "too_many_conditions");
        }
        String field = string(map.get("field"), path + ".field");
        String op = string(map.get("op"), path + ".op");
        Object value = map.get("value");
        if (field.startsWith("attributes.")) {
            return attribute(field.substring("attributes.".length()), op, value, path);
        }
        return switch (field) {
            case "tag", "tags" -> tag(op, value, path);
            case "locale" -> locale(op, value, path);
            case "external_id" -> switch (op) {
                case "exists" -> "c.external_id IS NOT NULL";
                case "not_exists" -> "c.external_id IS NULL";
                default -> throw Validation.invalid(path + ".op", "invalid_value");
            };
            case "created_at" -> createdAt(op, value, path);
            case "event" -> event(op, value, map.get("within_days"), path);
            default -> throw Validation.invalid(path + ".field", "invalid_value");
        };
    }

    private String attribute(String key, String op, Object value, String path) {
        if (!ATTRIBUTE_KEY.matcher(key).matches()) {
            throw Validation.invalid(path + ".field", "invalid_attribute_key");
        }
        String k = bind(key);
        return switch (op) {
            case "eq" -> "c.attributes @> CAST(" + bind(containment(key, value, path)) + " AS jsonb)";
            case "neq" -> "NOT (c.attributes @> CAST(" + bind(containment(key, value, path)) + " AS jsonb))";
            case "in" -> "(c.attributes ->> " + k + ") = ANY(" + bind(stringArray(value, path)) + ")";
            case "contains" -> "(c.attributes ->> " + k + ") ILIKE " + bind("%" + likeEscape(string(value, path + ".value")) + "%");
            case "exists" -> "(c.attributes -> " + k + ") IS NOT NULL";
            case "not_exists" -> "(c.attributes -> " + k + ") IS NULL";
            case "gt", "gte", "lt", "lte" -> {
                String cmp = switch (op) {
                    case "gt" -> ">";
                    case "gte" -> ">=";
                    case "lt" -> "<";
                    default -> "<=";
                };
                yield "(CASE WHEN jsonb_typeof(c.attributes -> " + k + ") = 'number' THEN (c.attributes ->> " + k
                        + ")::numeric END) " + cmp + " " + bind(number(value, path));
            }
            default -> throw Validation.invalid(path + ".op", "invalid_value");
        };
    }

    private String tag(String op, Object value, String path) {
        String tag = string(value, path + ".value");
        if (tag.length() > 64) {
            throw Validation.invalid(path + ".value", "invalid_length");
        }
        String exists = "EXISTS (SELECT 1 FROM customer_tags t WHERE t.tenant_id = c.tenant_id AND t.customer_id = c.id"
                + " AND t.tag = " + bind(tag) + ")";
        return switch (op) {
            case "has", "contains" -> exists;
            case "not_has" -> "NOT " + exists;
            default -> throw Validation.invalid(path + ".op", "invalid_value");
        };
    }

    private String locale(String op, Object value, String path) {
        return switch (op) {
            case "eq" -> "c.locale = " + bind(localeValue(value, path));
            case "neq" -> "c.locale IS DISTINCT FROM " + bind(localeValue(value, path));
            case "in" -> {
                String[] values = stringArray(value, path);
                for (String v : values) {
                    localeValue(v, path);
                }
                yield "c.locale = ANY(" + bind(values) + ")";
            }
            default -> throw Validation.invalid(path + ".op", "invalid_value");
        };
    }

    private String createdAt(String op, Object value, String path) {
        OffsetDateTime at;
        try {
            at = Instant.parse(string(value, path + ".value")).atOffset(ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            throw Validation.invalid(path + ".value", "invalid_format");
        }
        return switch (op) {
            case "after" -> "c.created_at >= " + bind(at);
            case "before" -> "c.created_at < " + bind(at);
            default -> throw Validation.invalid(path + ".op", "invalid_value");
        };
    }

    private String event(String op, Object value, Object withinDays, String path) {
        String name = string(value, path + ".value");
        if (!EVENT_NAME.matcher(name).matches() || name.length() > 120) {
            throw Validation.invalid(path + ".value", "invalid_format");
        }
        String window = "";
        if (withinDays != null) {
            if (!(withinDays instanceof Integer days) || days < 1 || days > 365) {
                throw Validation.invalid(path + ".within_days", "out_of_range");
            }
            OffsetDateTime since = clock.instant().minus(Duration.ofDays(days)).atOffset(ZoneOffset.UTC);
            window = " AND e.occurred_at >= " + bind(since);
        }
        String exists = "EXISTS (SELECT 1 FROM events e WHERE e.tenant_id = c.tenant_id AND e.customer_id = c.id"
                + " AND e.event_name = " + bind(name) + window + ")";
        return switch (op) {
            case "performed" -> exists;
            case "not_performed" -> "NOT " + exists;
            default -> throw Validation.invalid(path + ".op", "invalid_value");
        };
    }

    private String containment(String key, Object value, String path) {
        if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
            throw Validation.invalid(path + ".value", "must_be_scalar");
        }
        return json.writeValueAsString(Map.of(key, value));
    }

    private static String[] stringArray(Object value, String path) {
        if (!(value instanceof List<?> list) || list.isEmpty() || list.size() > 100) {
            throw Validation.invalid(path + ".value", "must_be_non_empty_array");
        }
        String[] out = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            Object v = list.get(i);
            if (!(v instanceof String || v instanceof Number || v instanceof Boolean)) {
                throw Validation.invalid(path + ".value", "must_be_scalar");
            }
            out[i] = v.toString();
        }
        return out;
    }

    private static String likeEscape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static BigDecimal number(Object value, String path) {
        if (value instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        throw Validation.invalid(path + ".value", "must_be_number");
    }

    private static String localeValue(Object value, String path) {
        String v = string(value, path + ".value");
        if (!LOCALE.matcher(v).matches()) {
            throw Validation.invalid(path + ".value", "invalid_locale");
        }
        return v;
    }

    private static String string(Object value, String path) {
        if (!(value instanceof String s) || s.isEmpty()) {
            throw Validation.invalid(path, "required");
        }
        return s;
    }

    private String bind(Object value) {
        String name = "seg_" + params.size();
        params.put(name, value);
        return ":" + name;
    }
}
