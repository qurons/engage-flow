package uz.engageflow.platform.access;

public enum ActorType {
    USER, API_KEY, SYSTEM;

    public String dbValue() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
