package uz.engageflow.api.security;

import java.util.UUID;

/** A dashboard user authenticated through the OIDC provider and mapped to a local user. */
public record SignedInUser(UUID userId, String email) {
}
