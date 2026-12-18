package uz.engageflow.platform.identity;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ErrorCode;
import uz.engageflow.kernel.PublicIds;

/**
 * Users are platform-level (not tenant-owned). Authentication itself is delegated to an OIDC
 * provider; this service maps a verified identity (subject + email) to a local user record.
 */
@Service
public class UserService {

    static final RowMapper<User> MAPPER = (rs, n) -> new User(
            rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("display_name"), rs.getString("status"));

    private final JdbcClient jdbc;
    private final PublicIds ids;

    public UserService(JdbcClient jdbc, PublicIds ids) {
        this.jdbc = jdbc;
        this.ids = ids;
    }

    /**
     * Resolves the local user for a verified OIDC identity, creating it on first sign-in. A user
     * who was invited by email before ever signing in is linked to the subject here.
     */
    @Transactional
    public User resolveSignedIn(String subject, String email, String displayName) {
        Optional<User> bySubject = jdbc.sql("SELECT * FROM users WHERE oidc_subject = :s")
                .param("s", subject).query(MAPPER).optional();
        User user = bySubject.orElseGet(() -> linkOrCreate(subject, email, displayName));
        if (!"active".equals(user.status())) {
            throw new ApplicationException(ErrorCode.PERMISSION_DENIED, "User is disabled");
        }
        return user;
    }

    private User linkOrCreate(String subject, String email, String displayName) {
        if (email == null || email.isBlank()) {
            throw new ApplicationException(ErrorCode.AUTHENTICATION_REQUIRED, "Identity token has no verified email");
        }
        String normalized = normalizeEmail(email);
        Optional<User> invited = jdbc.sql("SELECT * FROM users WHERE lower(email) = :e AND oidc_subject IS NULL FOR UPDATE")
                .param("e", normalized).query(MAPPER).optional();
        if (invited.isPresent()) {
            jdbc.sql("UPDATE users SET oidc_subject = :s, updated_at = now() WHERE id = :id")
                    .param("s", subject).param("id", invited.get().id()).update();
            return invited.get();
        }
        UUID id = ids.newUuid();
        String name = displayName == null || displayName.isBlank() ? normalized : displayName;
        jdbc.sql("INSERT INTO users (id, email, display_name, oidc_subject) VALUES (:id, :e, :n, :s)")
                .param("id", id).param("e", normalized).param("n", name).param("s", subject).update();
        return new User(id, normalized, name, "active");
    }

    /** Finds a user by email or creates a placeholder for an invitation. */
    @Transactional
    public User findOrCreateInvitee(String email) {
        String normalized = normalizeEmail(email);
        return jdbc.sql("SELECT * FROM users WHERE lower(email) = :e").param("e", normalized).query(MAPPER).optional()
                .orElseGet(() -> {
                    UUID id = ids.newUuid();
                    jdbc.sql("INSERT INTO users (id, email, display_name) VALUES (:id, :e, :e)")
                            .param("id", id).param("e", normalized).update();
                    return new User(id, normalized, normalized, "active");
                });
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
