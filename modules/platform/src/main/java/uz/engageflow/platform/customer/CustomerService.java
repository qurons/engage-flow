package uz.engageflow.platform.customer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.support.Cursor;
import uz.engageflow.platform.support.Page;
import uz.engageflow.platform.support.Times;
import uz.engageflow.platform.support.Validation;

/** Customer profiles (FR-010..012). Every query is constrained by the principal's tenant. */
@Service
public class CustomerService {

    private static final Pattern LOCALE = Pattern.compile("^[a-z]{2,3}(-[A-Z]{2})?$");
    private static final Pattern TAG = Pattern.compile("^[A-Za-z0-9_.:-]{1,64}$");
    private static final Pattern ATTRIBUTE_KEY = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final int MAX_ATTRIBUTES = 100;
    private static final int MAX_TAGS = 50;
    private static final int MAX_ATTRIBUTES_JSON = 16 * 1024;

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final JsonMapper json;

    public CustomerService(JdbcClient jdbc, PublicIds ids, JsonMapper json) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.json = json;
    }

    public record Upserted(Customer customer, boolean created) {
    }

    /**
     * Creates a customer, or updates the existing one with the same external id (FR-010), so
     * integrations can safely retry.
     */
    @Transactional
    public Upserted upsert(TenantPrincipal principal, CustomerInput input) {
        principal.require(Permission.CUSTOMERS_WRITE);
        if (input.externalId() != null) {
            validateExternalId(input.externalId());
            Optional<UUID> existing = jdbc.sql("SELECT id FROM customers WHERE tenant_id = :t AND external_id = :e FOR UPDATE")
                    .param("t", principal.tenant()).param("e", input.externalId()).query(UUID.class).optional();
            if (existing.isPresent()) {
                return new Upserted(update(principal, existing.get(), input), false);
            }
        }
        String phone = normalizePhone(principal, input.phone());
        String locale = validateLocale(input.locale());
        Map<String, Object> attributes = mergeAttributes(Map.of(), input.attributes());
        UUID id = ids.newUuid();
        int inserted = jdbc.sql("""
                INSERT INTO customers (id, tenant_id, external_id, phone_e164, locale, attributes)
                VALUES (:id, :t, :e, :p, :l, CAST(:a AS jsonb))
                ON CONFLICT (tenant_id, external_id) DO NOTHING
                """)
                .param("id", id).param("t", principal.tenant()).param("e", input.externalId())
                .param("p", phone).param("l", locale).param("a", json.writeValueAsString(attributes))
                .update();
        if (inserted == 0) {
            // A concurrent request created the same external id first: treat as an update.
            UUID winner = jdbc.sql("SELECT id FROM customers WHERE tenant_id = :t AND external_id = :e FOR UPDATE")
                    .param("t", principal.tenant()).param("e", input.externalId()).query(UUID.class).single();
            return new Upserted(update(principal, winner, input), false);
        }
        if (input.tags() != null) {
            replaceTags(principal, id, input.tags());
        }
        return new Upserted(get(principal, id), true);
    }

    @Transactional
    public Customer update(TenantPrincipal principal, UUID id, CustomerInput input) {
        principal.require(Permission.CUSTOMERS_WRITE);
        Customer current = get(principal, id);
        if (input.externalId() != null && !input.externalId().equals(current.externalId())) {
            throw Validation.invalid("external_id", "immutable");
        }
        String phone = input.phone() != null ? normalizePhone(principal, input.phone()) : current.phoneE164();
        String locale = input.locale() != null ? validateLocale(input.locale()) : current.locale();
        Map<String, Object> attributes = mergeAttributes(current.attributes(), input.attributes());
        jdbc.sql("""
                UPDATE customers SET phone_e164 = :p, locale = :l, attributes = CAST(:a AS jsonb), updated_at = now()
                WHERE id = :id AND tenant_id = :t
                """)
                .param("p", phone).param("l", locale).param("a", json.writeValueAsString(attributes))
                .param("id", id).param("t", principal.tenant()).update();
        if (input.tags() != null) {
            replaceTags(principal, id, input.tags());
        }
        return get(principal, id);
    }

    public Customer get(TenantPrincipal principal, UUID id) {
        principal.require(Permission.CUSTOMERS_READ);
        return find(principal.tenant(), id).orElseThrow(() -> ApplicationException.notFound("Customer"));
    }

    public Optional<Customer> findByExternalId(TenantPrincipal principal, String externalId) {
        principal.require(Permission.CUSTOMERS_READ);
        return jdbc.sql("SELECT id FROM customers WHERE tenant_id = :t AND external_id = :e")
                .param("t", principal.tenant()).param("e", externalId).query(UUID.class).optional()
                .flatMap(id -> find(principal.tenant(), id));
    }

    public Page<Customer> list(TenantPrincipal principal, String cursor, int limit) {
        principal.require(Permission.CUSTOMERS_READ);
        UUID after = Cursor.decode(cursor);
        List<UUID> page = jdbc.sql("""
                SELECT id FROM customers
                WHERE tenant_id = :t AND (CAST(:after AS uuid) IS NULL OR id < :after)
                ORDER BY id DESC LIMIT :limit
                """)
                .param("t", principal.tenant()).param("after", after).param("limit", limit + 1)
                .query(UUID.class).list();
        List<Customer> customers = new ArrayList<>();
        for (UUID id : page) {
            find(principal.tenant(), id).ifPresent(customers::add);
        }
        return Page.of(customers, limit, Customer::id);
    }

    private Optional<Customer> find(UUID tenantId, UUID id) {
        return jdbc.sql("""
                SELECT c.id, c.external_id, c.phone_e164, c.locale, c.attributes::text AS attributes,
                       c.created_at, c.updated_at,
                       COALESCE(ARRAY(SELECT tag FROM customer_tags t WHERE t.tenant_id = c.tenant_id
                                      AND t.customer_id = c.id ORDER BY tag), '{}') AS tags
                FROM customers c WHERE c.id = :id AND c.tenant_id = :t
                """)
                .param("id", id).param("t", tenantId)
                .query((rs, n) -> new Customer(
                        rs.getObject("id", UUID.class), rs.getString("external_id"), rs.getString("phone_e164"),
                        rs.getString("locale"),
                        json.readValue(rs.getString("attributes"), new TypeReference<LinkedHashMap<String, Object>>() {
                        }),
                        List.of((String[]) rs.getArray("tags").getArray()),
                        Times.instant(rs, "created_at"), Times.instant(rs, "updated_at")))
                .optional();
    }

    private void replaceTags(TenantPrincipal principal, UUID customerId, List<String> tags) {
        Set<String> unique = new LinkedHashSet<>(tags);
        if (unique.size() > MAX_TAGS) {
            throw Validation.invalid("tags", "too_many");
        }
        for (String tag : unique) {
            if (tag == null || !TAG.matcher(tag).matches()) {
                throw Validation.invalid("tags", "invalid_format");
            }
        }
        jdbc.sql("DELETE FROM customer_tags WHERE tenant_id = :t AND customer_id = :c")
                .param("t", principal.tenant()).param("c", customerId).update();
        for (String tag : unique) {
            jdbc.sql("INSERT INTO customer_tags (tenant_id, customer_id, tag) VALUES (:t, :c, :tag)")
                    .param("t", principal.tenant()).param("c", customerId).param("tag", tag).update();
        }
    }

    private Map<String, Object> mergeAttributes(Map<String, Object> current, Map<String, Object> patch) {
        Map<String, Object> merged = new LinkedHashMap<>(current);
        if (patch != null) {
            for (Map.Entry<String, Object> e : patch.entrySet()) {
                if (!ATTRIBUTE_KEY.matcher(e.getKey()).matches()) {
                    throw Validation.invalid("attributes", "invalid_key");
                }
                if (e.getValue() == null) {
                    merged.remove(e.getKey());
                } else {
                    merged.put(e.getKey(), e.getValue());
                }
            }
        }
        if (merged.size() > MAX_ATTRIBUTES || json.writeValueAsString(merged).length() > MAX_ATTRIBUTES_JSON) {
            throw Validation.invalid("attributes", "too_large");
        }
        return merged;
    }

    private String normalizePhone(TenantPrincipal principal, String phone) {
        if (phone == null) {
            return null;
        }
        String region = jdbc.sql("SELECT country_code FROM organizations WHERE id = :t")
                .param("t", principal.tenant()).query(String.class).single();
        return PhoneNumbers.toE164(phone, region).orElseThrow(() -> Validation.invalid("phone", "invalid_format"));
    }

    private static String validateLocale(String locale) {
        if (locale != null && !LOCALE.matcher(locale).matches()) {
            throw Validation.invalid("locale", "invalid_format");
        }
        return locale;
    }

    private static void validateExternalId(String externalId) {
        if (externalId.isBlank() || externalId.length() > 128) {
            throw Validation.invalid("external_id", "invalid_length");
        }
    }
}
