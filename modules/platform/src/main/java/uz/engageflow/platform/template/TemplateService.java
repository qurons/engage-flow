package uz.engageflow.platform.template;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ErrorCode;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.kernel.TenantId;
import uz.engageflow.platform.access.Permission;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.audit.AuditService;
import uz.engageflow.platform.support.Cursor;
import uz.engageflow.platform.support.Page;
import uz.engageflow.platform.support.Times;
import uz.engageflow.platform.support.Validation;

/** Template lifecycle (FR-030): create, add a version (edits are new versions), archive, render. */
@Service
public class TemplateService {

    public static final Set<String> CHANNELS = Set.of("sms", "telegram");
    public static final Set<String> PURPOSES = Set.of("marketing", "transactional");
    private static final Pattern LOCALE = Pattern.compile("[a-z]{2}(-[A-Z]{2})?");
    private static final int MAX_LOCALES = 10;
    private static final TypeReference<Map<String, String>> CONTENTS = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final PublicIds ids;
    private final JsonMapper json;
    private final AuditService audit;
    private final Clock clock;

    public TemplateService(JdbcClient jdbc, PublicIds ids, JsonMapper json, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.json = json;
        this.audit = audit;
        this.clock = clock;
    }

    public record Draft(String defaultLocale, Map<String, String> contents) {
    }

    @Transactional
    public Template.WithVersion create(TenantPrincipal principal, String name, String channel, String purpose, Draft draft) {
        principal.require(Permission.TEMPLATES_WRITE);
        String cleanName = requireName(name);
        requireOneOf("channel", channel, CHANNELS);
        requireOneOf("purpose", purpose, PURPOSES);
        List<String> variables = validate(channel, draft);
        UUID id = ids.newUuid();
        Instant now = clock.instant();
        try {
            jdbc.sql("""
                    INSERT INTO templates (id, tenant_id, name, channel, purpose, latest_version, created_at, updated_at)
                    VALUES (:id, :tenant, :name, :channel, :purpose, 1, :now, :now)
                    """)
                    .param("id", id).param("tenant", principal.tenant()).param("name", cleanName)
                    .param("channel", channel).param("purpose", purpose).param("now", Times.utc(now))
                    .update();
        } catch (DuplicateKeyException e) {
            throw Validation.invalid("name", "already_exists");
        }
        insertVersion(principal, id, 1, draft, variables, now);
        audit.record(principal, "template.created", "template", id, Map.of("version", 1));
        return load(principal.tenantId(), id);
    }

    @Transactional
    public Template.WithVersion addVersion(TenantPrincipal principal, UUID templateId, Draft draft) {
        principal.require(Permission.TEMPLATES_WRITE);
        Template template = lock(principal.tenantId(), templateId);
        if (!template.status().equals("active")) {
            throw Validation.invalid("template", "archived");
        }
        List<String> variables = validate(template.channel(), draft);
        int next = template.latestVersion() + 1;
        Instant now = clock.instant();
        insertVersion(principal, templateId, next, draft, variables, now);
        jdbc.sql("UPDATE templates SET latest_version = :v, updated_at = :now WHERE tenant_id = :tenant AND id = :id")
                .param("v", next).param("now", Times.utc(now))
                .param("tenant", principal.tenant()).param("id", templateId).update();
        audit.record(principal, "template.version_created", "template", templateId, Map.of("version", next));
        return load(principal.tenantId(), templateId);
    }

    @Transactional
    public Template archive(TenantPrincipal principal, UUID templateId) {
        principal.require(Permission.TEMPLATES_WRITE);
        lock(principal.tenantId(), templateId);
        jdbc.sql("UPDATE templates SET status = 'archived', updated_at = :now WHERE tenant_id = :tenant AND id = :id")
                .param("now", Times.utc(clock.instant())).param("tenant", principal.tenant()).param("id", templateId)
                .update();
        audit.record(principal, "template.archived", "template", templateId, Map.of());
        return find(principal.tenantId(), templateId).orElseThrow();
    }

    public Template.WithVersion get(TenantPrincipal principal, UUID templateId) {
        principal.require(Permission.TEMPLATES_READ);
        return load(principal.tenantId(), templateId);
    }

    public Template.WithVersion load(TenantId tenant, UUID templateId) {
        Template t = find(tenant, templateId).orElseThrow(TemplateService::notFound);
        return new Template.WithVersion(t, version(tenant, templateId, t.latestVersion()).orElseThrow());
    }

    public Page<Template> list(TenantPrincipal principal, String cursor, int limit, boolean includeArchived) {
        principal.require(Permission.TEMPLATES_READ);
        List<Template> rows = jdbc.sql("""
                        SELECT * FROM templates
                        WHERE tenant_id = :tenant AND (CAST(:after AS uuid) IS NULL OR id < :after)
                          AND (:all OR status = 'active')
                        ORDER BY id DESC LIMIT :limit
                        """)
                .param("tenant", principal.tenant()).param("after", Cursor.decode(cursor))
                .param("all", includeArchived).param("limit", limit + 1)
                .query(TEMPLATE).list();
        return Page.of(rows, limit, Template::id);
    }

    /** Renders the latest version against a sample context, for the editor preview. */
    public TemplateText.Rendered preview(TenantPrincipal principal, UUID templateId, String locale, Map<String, ?> context) {
        Template.WithVersion tv = get(principal, templateId);
        String body = tv.version().bodyFor(locale, null);
        return TemplateText.parse(body).render(context == null ? Map.of() : context);
    }

    // ---- internal API for campaigns and messaging (caller has already authorized) ----

    public Optional<Template> find(TenantId tenant, UUID templateId) {
        return jdbc.sql("SELECT * FROM templates WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant.value()).param("id", templateId).query(TEMPLATE).optional();
    }

    public Optional<Template.Version> version(TenantId tenant, UUID templateId, int version) {
        return jdbc.sql("SELECT * FROM template_versions WHERE tenant_id = :tenant AND template_id = :tid AND version = :v")
                .param("tenant", tenant.value()).param("tid", templateId).param("v", version)
                .query(versionMapper()).optional();
    }

    public Optional<Template.Version> versionById(TenantId tenant, UUID versionId) {
        return jdbc.sql("SELECT * FROM template_versions WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant.value()).param("id", versionId)
                .query(versionMapper()).optional();
    }

    /** Builds the render context for a customer row: {customer: {external_id, locale}, attributes: {...}}. */
    public static Map<String, Object> contextFor(String externalId, String locale, Map<String, Object> attributes) {
        Map<String, Object> customer = new LinkedHashMap<>();
        if (externalId != null) {
            customer.put("external_id", externalId);
        }
        if (locale != null) {
            customer.put("locale", locale);
        }
        return Map.of("customer", customer, "attributes", attributes == null ? Map.of() : attributes);
    }

    private Template lock(TenantId tenant, UUID templateId) {
        return jdbc.sql("SELECT * FROM templates WHERE tenant_id = :tenant AND id = :id FOR UPDATE")
                .param("tenant", tenant.value()).param("id", templateId)
                .query(TEMPLATE).optional().orElseThrow(TemplateService::notFound);
    }

    private void insertVersion(TenantPrincipal principal, UUID templateId, int version, Draft draft,
                               List<String> variables, Instant now) {
        jdbc.sql("""
                INSERT INTO template_versions (id, tenant_id, template_id, version, default_locale, contents,
                                               variables, created_by, created_at)
                VALUES (:id, :tenant, :tid, :v, :locale, CAST(:contents AS jsonb), :vars, :by, :now)
                """)
                .param("id", ids.newUuid()).param("tenant", principal.tenant()).param("tid", templateId)
                .param("v", version).param("locale", draft.defaultLocale())
                .param("contents", json.writeValueAsString(draft.contents()))
                .param("vars", variables.toArray(String[]::new))
                .param("by", principal.actorId()).param("now", Times.utc(now))
                .update();
    }

    private static List<String> validate(String channel, Draft draft) {
        if (draft == null || draft.contents() == null || draft.contents().isEmpty()) {
            throw Validation.invalid("contents", "required");
        }
        if (draft.contents().size() > MAX_LOCALES) {
            throw Validation.invalid("contents", "too_many_locales");
        }
        if (draft.defaultLocale() == null || !draft.contents().containsKey(draft.defaultLocale())) {
            throw Validation.invalid("default_locale", "must_be_a_contents_locale");
        }
        int maxLength = channel.equals("sms") ? 1_600 : 4_096;
        List<String> variables = new ArrayList<>();
        for (Map.Entry<String, String> e : draft.contents().entrySet()) {
            String field = "contents." + e.getKey();
            if (!LOCALE.matcher(e.getKey()).matches()) {
                throw Validation.invalid(field, "invalid_locale");
            }
            if (e.getValue() == null || e.getValue().length() > maxLength) {
                throw Validation.invalid(field, "invalid_length");
            }
            try {
                for (String v : TemplateText.parse(e.getValue()).variables()) {
                    if (!variables.contains(v)) {
                        variables.add(v);
                    }
                }
            } catch (TemplateText.InvalidTemplateException ex) {
                throw Validation.invalid(field, ex.reason());
            }
        }
        return variables;
    }

    static String requireName(String name) {
        if (name == null || name.isBlank() || name.strip().length() > 200) {
            throw Validation.invalid("name", "invalid_length");
        }
        return name.strip();
    }

    static void requireOneOf(String field, String value, Set<String> allowed) {
        if (value == null || !allowed.contains(value)) {
            throw Validation.invalid(field, "invalid_value");
        }
    }

    private static ApplicationException notFound() {
        return new ApplicationException(ErrorCode.RESOURCE_NOT_FOUND, "Template not found");
    }

    private static final RowMapper<Template> TEMPLATE = (rs, n) -> new Template(
            rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("channel"), rs.getString("purpose"),
            rs.getString("status"), rs.getInt("latest_version"), Times.instant(rs, "created_at"),
            Times.instant(rs, "updated_at"));

    private RowMapper<Template.Version> versionMapper() {
        return (rs, n) -> new Template.Version(
                rs.getObject("id", UUID.class), rs.getObject("template_id", UUID.class), rs.getInt("version"),
                rs.getString("default_locale"), json.readValue(rs.getString("contents"), CONTENTS),
                strings(rs), Times.instant(rs, "created_at"));
    }

    private static List<String> strings(ResultSet rs) throws SQLException {
        java.sql.Array array = rs.getArray("variables");
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }
}
