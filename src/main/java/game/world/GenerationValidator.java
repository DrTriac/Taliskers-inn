package game.world;

import java.util.*;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Strict anti-hallucination gate for world generation.
 * <p>
 * Every node proposed by the LLM must pass these checks before registration.
 * If a check fails, the agent auto-corrects or falls back to a template — the
 * LLM never writes directly to the map.
 * <p>
 * Rule categories: naming, era-lock, geometry, hierarchy, connectivity, storage.
 */
public class GenerationValidator {

    private static final Pattern VALID_ID = Pattern.compile("^[a-z0-9_]+$");
    private static final Pattern VICTORIAN_NAME = Pattern.compile(
            "^[A-Z][a-zA-Z0-9_'&\\.\\s\\-]{0,59}$"
    );

    private static final Set<String> ANACHRONISMS = Set.of(
            "car", "motorcar", "automobile", "taxi", "bus", "train",
            "locomotive", "airplane", "aeroplane", "helicopter",
            "telephone", "telegraph", "radio", "television", "internet",
            "email", "smartphone", "mobile phone",
            "electric", "electricity", "electric light", "neon",
            "generator", "battery", "diesel", "petrol", "gasoline",
            "asphalt", "concrete", "skyscraper", "elevator",
            "machine gun", "rifle", "pistol", "handgun",
            "computer", "digital", "screen", "camera", "photograph",
            "film", "movie", "cinema"
    );

    private static final int MAX_DESCRIPTION_CHARS = GenerationRules.MAX_DESCRIPTION_CHARS;
    public static final int MAX_TOTAL_NODES = GenerationRules.MAX_TOTAL_NODES;

    /**
     * Result of validating a proposed node against existing world state.
     */
    public record ValidationResult(boolean valid, List<String> errors) {
        public ValidationResult {
            errors = errors == null ? List.of() : List.copyOf(errors);
        }
    }

    /**
     * Validates a single node against all generation rules. {@code existing} is the
     * current world store for coordinate-uniqueness and parent-chain checks.
     */
    public ValidationResult validateNode(WorldNode node, Collection<WorldNode> existing) {
        List<String> errors = new ArrayList<>();

        if (node == null) {
            return new ValidationResult(false, List.of("node is null"));
        }

        // ── Naming ────────────────────────────────────────────────
        if (!VALID_ID.matcher(node.id()).matches()) {
            errors.add("invalid id (snake_case [a-z0-9_]): " + node.id());
        }
        if (node.name().isBlank()) {
            errors.add("name is blank");
        } else if (node.name().length() > GenerationRules.MAX_NAME_CHARS) {
            errors.add("name too long: " + node.name());
        } else if (!VICTORIAN_NAME.matcher(node.name()).matches()) {
            errors.add("name not Victorian-plausible: " + node.name());
        }

        // ── Description ───────────────────────────────────────────
        if (node.description().isBlank()) {
            errors.add("description is blank");
        } else if (node.description().length() > MAX_DESCRIPTION_CHARS) {
            errors.add("description too long (" + node.description().length()
                    + " > " + MAX_DESCRIPTION_CHARS + ")");
        }

        // ── Era-lock ──────────────────────────────────────────────
        if (GenerationRules.STRICT_ERA_LOCK) {
            String text = (node.name() + " " + node.description()).toLowerCase(Locale.ROOT);
            for (String word : ANACHRONISMS) {
                if (text.contains(word)) {
                    errors.add("anachronistic term: '" + word + "'");
                }
            }
        }

        // ── Geometry ──────────────────────────────────────────────
        if (node.x() < GenerationRules.COORD_MIN || node.x() > GenerationRules.COORD_MAX
                || node.y() < GenerationRules.COORD_MIN || node.y() > GenerationRules.COORD_MAX
                || node.z() < GenerationRules.COORD_MIN || node.z() > GenerationRules.COORD_MAX) {
            errors.add("coordinate out of bounds: " + node.coordinateKey());
        }
        if (node.layer() != Layer.CITY && existing != null) {
            for (WorldNode other : existing) {
                if (!other.id().equals(node.id())
                        && other.layer() == node.layer()
                        && other.x() == node.x()
                        && other.y() == node.y()
                        && other.z() == node.z()) {
                    errors.add("coordinate collision at " + node.coordinateKey()
                            + " with '" + other.name() + "'");
                    break;
                }
            }
        }

        // ── Hierarchy (layer parent chain) ────────────────────────
        if (node.layer() == Layer.STREET && !hasValidParent(existing, node.parentId(),
                Layer.DISTRICT, Layer.CITY)) {
            errors.add("street node missing or invalid parent district: " + node.parentId());
        }
        if (node.layer() == Layer.DISTRICT && !hasValidParent(existing, node.parentId(),
                Layer.CITY)) {
            errors.add("district node missing or invalid parent city: " + node.parentId());
        }
        if (node.layer() == Layer.ROOM && !hasValidParent(existing, node.parentId(),
                Layer.STREET)) {
            errors.add("room node missing or invalid parent street: " + node.parentId());
        }

        // ── Reachability ──────────────────────────────────────────
        if (node.layer() != Layer.CITY
                && node.exits().isEmpty()
                && (node.parentId() == null || node.parentId().isBlank())) {
            errors.add("node has no exits and no parent (unreachable)");
        }

        // ── Storage limits ────────────────────────────────────────
        if (existing != null && existing.size() >= MAX_TOTAL_NODES) {
            errors.add("world node cap reached (" + MAX_TOTAL_NODES + ")");
        }

        return new ValidationResult(errors.isEmpty(), errors);
    }

    /** Checks that parentId refers to an existing node of an allowed parent layer. */
    private static boolean hasValidParent(Collection<WorldNode> existing, String parentId,
                                          Layer... allowedLayers) {
        if (existing == null || parentId == null || parentId.isBlank()) return false;
        for (WorldNode n : existing) {
            if (parentId.equals(n.id())) {
                for (Layer allowed : allowedLayers) {
                    if (n.layer() == allowed) return true;
                }
                return false;
            }
        }
        return false;
    }

    /**
     * Checks exit symmetry between two nodes: if A exits north to B, B should exit south to A.
     * Returns a list of suggested fixes (may be empty).
     */
    public List<String> checkExitSymmetry(WorldNode a, WorldNode b) {
        List<String> issues = new ArrayList<>();
        if (a == null || b == null) return issues;

        for (Map.Entry<String, String> entry : a.exits().entrySet()) {
            String dir = entry.getKey();
            String targetId = entry.getValue();
            if (!targetId.equals(b.id())) continue;

            String reverse = reverseDirection(dir);
            if (reverse != null && !b.exits().containsKey(reverse)) {
                issues.add(b.id() + " should have reverse exit '" + reverse + "' back to " + a.id());
            }
        }
        return issues;
    }

    /**
     * Strips obvious anachronisms from a proposed name so it sounds Victorian but fictional.
     */
    public String sanitizeName(String name) {
        if (name == null) return "unnamed_place";
        String cleaned = name;
        for (String word : ANACHRONISMS) {
            cleaned = cleaned.replaceAll("(?i)" + Pattern.quote(word), "");
        }
        cleaned = cleaned.replaceAll("[^a-zA-Z0-9_\\s-]", "").trim();
        if (cleaned.isBlank()) cleaned = "unnamed_place";
        return cleaned.replaceAll("\\s+", "_").toLowerCase(Locale.ROOT);
    }

    private static String reverseDirection(String dir) {
        return switch (dir.toLowerCase(Locale.ROOT)) {
            case "north" -> "south";
            case "south" -> "north";
            case "east" -> "west";
            case "west" -> "east";
            case "up" -> "down";
            case "down" -> "up";
            default -> null;
        };
    }
}
