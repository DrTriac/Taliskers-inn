package game.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable directed graph of interpersonal relationships across the player and all NPCs.
 * Edges are keyed as {@code "sourceId->targetId"} for clean JSON persistence.
 */
public record RelationshipGraph(Map<String, Relationship> edges) {

    public RelationshipGraph {
        edges = copyImmutable(edges);
    }

    public static RelationshipGraph empty() {
        return new RelationshipGraph(Map.of());
    }

    public static String edgeKey(String sourceId, String targetId) {
        return normalizeId(sourceId) + "->" + normalizeId(targetId);
    }

    /** Returns the directed relationship from {@code sourceId} to {@code targetId}, or neutral if unset. */
    public Relationship get(String sourceId, String targetId) {
        if (sourceId == null || targetId == null) {
            return Relationship.neutral();
        }
        return edges.getOrDefault(edgeKey(sourceId, targetId), Relationship.neutral());
    }

    /** Returns a new graph with the directed edge {@code sourceId -> targetId} replaced. */
    public RelationshipGraph withEdge(String sourceId, String targetId, Relationship relationship) {
        Objects.requireNonNull(sourceId, "sourceId must not be null");
        Objects.requireNonNull(targetId, "targetId must not be null");
        Objects.requireNonNull(relationship, "relationship must not be null");
        Map<String, Relationship> copy = new LinkedHashMap<>(edges);
        copy.put(edgeKey(sourceId, targetId), relationship);
        return new RelationshipGraph(copy);
    }

    /** Convenience helper adjusting one directed edge by signed deltas. */
    public RelationshipGraph adjust(
            String sourceId,
            String targetId,
            int trustDelta,
            int respectDelta,
            int warmthDelta,
            String note
    ) {
        Relationship current = get(sourceId, targetId);
        return withEdge(sourceId, targetId, current.adjusted(trustDelta, respectDelta, warmthDelta, note));
    }

    /** Returns all targets for which {@code sourceId} has an explicit relationship record. */
    public Map<String, Relationship> outgoingFrom(String sourceId) {
        if (sourceId == null || sourceId.isBlank()) {
            return Map.of();
        }
        String prefix = normalizeId(sourceId) + "->";
        Map<String, Relationship> result = new LinkedHashMap<>();
        for (Map.Entry<String, Relationship> entry : edges.entrySet()) {
            if (entry.getKey().startsWith(prefix)) {
                result.put(entry.getKey().substring(prefix.length()), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, Relationship> copyImmutable(Map<String, Relationship> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Relationship> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, Relationship> entry : source.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().isBlank() && entry.getValue() != null) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    private static String normalizeId(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }
}
