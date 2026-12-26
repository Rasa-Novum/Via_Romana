package net.rasanovum.viaromana.travel;

public final class EntityIdPattern {
    private EntityIdPattern() {}

    public static boolean matches(String entityId, String pattern) {
        if (pattern == null) return false;
        return pattern.endsWith(":*")
                ? entityId.startsWith(pattern.substring(0, pattern.length() - 1))
                : entityId.equals(pattern);
    }
}
