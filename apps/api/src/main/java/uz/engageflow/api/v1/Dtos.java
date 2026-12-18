package uz.engageflow.api.v1;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.apikey.ApiKey;
import uz.engageflow.platform.audit.AuditEntry;
import uz.engageflow.platform.consent.ConsentRecord;
import uz.engageflow.platform.customer.Customer;
import uz.engageflow.platform.tenancy.Member;
import uz.engageflow.platform.tenancy.Organization;

/** Public JSON representations. Internal UUIDs are always rendered as prefixed public ids. */
final class Dtos {

    private Dtos() {
    }

    record OrganizationDto(String id, String name, String slug, String status, String countryCode, String role,
                           Instant createdAt) {
        static OrganizationDto of(Organization o, String role) {
            return new OrganizationDto(PublicIds.format("org", o.id()), o.name(), o.slug(), o.status(),
                    o.countryCode(), role, o.createdAt());
        }
    }

    record MemberDto(String id, String userId, String email, String displayName, String role, String status,
                     Instant createdAt) {
        static MemberDto of(Member m) {
            return new MemberDto(PublicIds.format("mem", m.id()), PublicIds.format("usr", m.userId()), m.email(),
                    m.displayName(), m.role().dbValue(), m.status(), m.createdAt());
        }
    }

    record ApiKeyDto(String id, String name, String keyPrefix, List<String> scopes, Instant expiresAt,
                     Instant revokedAt, Instant lastUsedAt, Instant createdAt, String secret) {
        static ApiKeyDto of(ApiKey k) {
            return of(k, null);
        }

        static ApiKeyDto of(ApiKey k, String secret) {
            return new ApiKeyDto(PublicIds.format("key", k.id()), k.name(), k.keyPrefix(), k.scopes(), k.expiresAt(),
                    k.revokedAt(), k.lastUsedAt(), k.createdAt(), secret);
        }
    }

    record CustomerDto(String id, String externalId, String phone, String locale, Map<String, Object> attributes,
                       List<String> tags, Instant createdAt, Instant updatedAt) {
        static CustomerDto of(Customer c) {
            return new CustomerDto(PublicIds.format("cus", c.id()), c.externalId(), c.phoneE164(), c.locale(),
                    c.attributes(), c.tags(), c.createdAt(), c.updatedAt());
        }
    }

    record ConsentDto(String id, String customerId, String channel, String purpose, String status, String source,
                      String evidenceRef, Instant recordedAt, Instant createdAt) {
        static ConsentDto of(ConsentRecord r) {
            return new ConsentDto(PublicIds.format("cns", r.id()), PublicIds.format("cus", r.customerId()),
                    r.channel().dbValue(), r.purpose().dbValue(), r.status().dbValue(), r.source(), r.evidenceRef(),
                    r.recordedAt(), r.createdAt());
        }
    }

    record AuditDto(String id, String actorType, String actorId, String action, String targetType, String targetId,
                    String requestId, Map<String, Object> metadata, Instant createdAt) {
        static AuditDto of(AuditEntry a) {
            String actorPrefix = switch (a.actorType()) {
                case "api_key" -> "key";
                case "user" -> "usr";
                default -> null;
            };
            return new AuditDto(PublicIds.format("aud", a.id()), a.actorType(),
                    actorPrefix != null && a.actorId() != null ? PublicIds.format(actorPrefix, a.actorId()) : null,
                    a.action(), a.targetType(), a.targetId() == null ? null : a.targetId().toString(),
                    a.requestId(), a.metadata(), a.createdAt());
        }
    }
}
