package uz.engageflow.platform.identity;

import java.util.UUID;

public record User(UUID id, String email, String displayName, String status) {
}
