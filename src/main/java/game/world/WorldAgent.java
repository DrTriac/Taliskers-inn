package game.world;

import game.model.PlayerState;
import game.model.RoomNode;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * World Generation Agent — single responsibility: build and police the game map.
 * <p>
 * The LLM (GM) *proposes* nodes; this agent *validates* them against strict 1888
 * plausibility rules, corrects or rejects violations, and registers the result in
 * the {@link NodeStore}. Valid nodes are exposed as {@link game.model.RoomNode} instances
 * so the existing {@code SpatialGraph} can traverse them without modification.
 * <p>
 * Discovery model:
 * <ul>
 *   <li>Visited nodes — player may teleport directly.</li>
 *   <li>Discovered-but-unvisited — player may travel there street-by-street.</li>
 *   <li>Unknown — player must first hear about it from an NPC (rumor).</li>
 * </ul>
 * <p>
 * Layer loading follows the n+3 rule: from a ROOM, load up to CITY (3 layers up).
 */
public class WorldAgent {

    public static final int MAX_TOTAL_NODES = GenerationValidator.MAX_TOTAL_NODES;

    private final NodeStore store;
    private final GenerationValidator validator = new GenerationValidator();
    private final Function<String, Optional<String>> llmProposer; // null => templates only

    /**
     * @param llmProposer prompt -> Optional JSON text. Null means offline/template mode.
     */
    public WorldAgent(NodeStore store, Function<String, Optional<String>> llmProposer) {
        this.store = store;
        this.llmProposer = llmProposer;
    }

    /* --------------------------------------------------------------- discovery queries */

    public boolean isVisited(String nodeId) {
        WorldNode n = store.get(nodeId);
        return n != null && n.visited();
    }

    public boolean isDiscovered(String nodeId) {
        WorldNode n = store.get(nodeId);
        return n != null && n.discovered();
    }

    public boolean exists(String nodeId) { return store.contains(nodeId); }

    public Optional<WorldNode> getNode(String nodeId) {
        return Optional.ofNullable(store.get(nodeId));
    }

    public Collection<WorldNode> allNodes() { return store.all(); }

    public int nodeCount() { return store.size(); }

    /* --------------------------------------------------------------- teleport / travel */

    /**
     * Mark a node as visited (player has been there). Future travel can teleport.
     */
    public void teleportTo(String nodeId) {
        WorldNode n = store.get(nodeId);
        if (n == null) throw new IllegalArgumentException("Unknown node: " + nodeId);
        store.put(n.withVisited(true));
    }

    /**
     * Mark a node as discovered (player has heard about it, e.g. from a street NPC).
     * Player can now travel there street-by-street but cannot yet teleport.
     */
    public void discover(String nodeId) {
        WorldNode n = store.get(nodeId);
        if (n == null) throw new IllegalArgumentException("Unknown node: " + nodeId);
        store.put(n.withDiscovered(true));
    }

    /**
     * Can the player teleport directly to this node? Only if visited.
     */
    public boolean canTeleport(String nodeId) { return isVisited(nodeId); }

    /**
     * Can the player attempt to travel to this node? Only if discovered or visited.
     */
    public boolean canTravelTo(String nodeId) { return isDiscovered(nodeId) || isVisited(nodeId); }

    /* --------------------------------------------------------------- layer loading (n+3) */

    /**
     * Ensures the node at {@code nodeId} and its ancestor layers up to {@code upTo}
     * are loaded into the store. From a ROOM this loads STREET, DISTRICT, CITY (n+3).
     * Generates missing ancestors using templates (deterministic, safe offline).
     */
    public void ensureLayersLoaded(String nodeId, Layer upTo) {
        if (upTo == null) upTo = Layer.CITY;

        WorldNode current = store.get(nodeId);
        if (current == null) return;

        // Walk up the parent chain, generating missing ancestors
        String cursor = nodeId;
        Layer cursorLayer = current.layer();
        while (cursor != null && cursorLayer.level() < upTo.level()) {
            WorldNode cursorNode = store.get(cursor);
            if (cursorNode == null) break;

            String parentId = cursorNode.parentId();
            if (parentId == null || parentId.isBlank()) break;

            WorldNode parent = store.get(parentId);
            if (parent == null) {
                // Generate the missing parent deterministically
                parent = generateAncestor(cursorNode);
                if (parent != null) {
                    store.put(parent);
                }
            }

            cursor = parentId;
            cursorLayer = parent != null ? parent.layer() : cursorLayer;
            if (parent == null) break;
        }
    }

    private WorldNode generateAncestor(WorldNode child) {
        Layer parentLayer = child.layer().parent();
        if (parentLayer == null) return null;

        return switch (parentLayer) {
            case DISTRICT -> WorldNode.createDistrict(
                    "district_" + child.district().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_"),
                    child.district(),
                    "A district of London containing " + child.name() + ".",
                    "city_london"
            );
            case CITY -> WorldNode.createCity(
                    "city_london", "London",
                    "The great metropolis, wrapped in coal-smoke and fog."
            );
            default -> null;
        };
    }
    /* --------------------------------------------------------------- generation entry points */

    /**
     * Generates a path from the player's current node toward {@code destinationName}.
     * <ul>
     *   <li>If already visited — returns the existing node (teleport allowed).</li>
     *   <li>If discovered — generates intermediate street nodes street-by-street.</li>
     *   <li>If unknown — returns empty; player must first hear about it from an NPC.</li>
     * </ul>
     */
    public Optional<WorldNode> generatePathTo(String destinationName, PlayerState player) {
        if (destinationName == null || destinationName.isBlank()) {
            return Optional.empty();
        }

        Optional<WorldNode> existing = store.all().stream()
                .filter(n -> n.name().equalsIgnoreCase(destinationName))
                .findFirst();

        if (existing.isPresent()) {
            WorldNode target = existing.get();
            if (isVisited(target.id())) {
                ensureLayersLoaded(target.id(), Layer.CITY);
                return Optional.of(target);
            }
            if (isDiscovered(target.id())) {
                return generateStreetByStreetPath(player, target);
            }
            return Optional.empty();
        }

        return Optional.empty();
    }

    /**
     * Generates a new node adjacent to the player's current location in the given
     * direction. Used for street-by-street exploration of unknown areas.
     */
    public Optional<WorldNode> moveStreetByStreet(String fromNodeId, String direction) {
        WorldNode from = store.get(fromNodeId);
        if (from == null) return Optional.empty();

        String targetId = from.exits().get(direction.toLowerCase(Locale.ROOT));
        if (targetId != null && store.contains(targetId)) {
            WorldNode target = store.get(targetId);
            discover(targetId);
            return Optional.of(target);
        }

        int[] delta = directionDelta(direction);
        int nx = from.x() + delta[0];
        int ny = from.y() + delta[1];
        int nz = from.z() + delta[2];

        GenerationRequest request = new GenerationRequest(null, null, Layer.STREET, 1, true);
        WorldNode parent = from.parentId() != null ? store.get(from.parentId()) : null;

        WorldNode proposed = proposeAndValidate(request, parent, nx, ny, nz, direction);
        if (proposed == null) return Optional.empty();

        WorldNode linkedFrom = from.withExits(new HashMap<>(from.exits()) {{
            put(direction.toLowerCase(Locale.ROOT), proposed.id());
        }});
        store.put(linkedFrom);

        store.put(proposed);
        discover(proposed.id());

        return Optional.of(proposed);
    }

    /* --------------------------------------------------------------- propose + validate */

    /**
     * Asks the LLM for a node, validates strictly, auto-corrects or falls back to
     * a deterministic template. The LLM never writes directly to the map.
     */
    private WorldNode proposeAndValidate(GenerationRequest request, WorldNode parent,
                                         int suggestedX, int suggestedY, int suggestedZ,
                                         String entryDirection) {

        // 1. Try LLM proposal first (if configured), otherwise start from deterministic template
        Optional<WorldNode> llmNode = Optional.empty();
        if (llmProposer != null) {
            String prompt = buildLLMPrompt(request, parent, suggestedX, suggestedY, suggestedZ, entryDirection);
            Optional<String> raw = llmProposer.apply(prompt);
            if (raw.isPresent()) {
                llmNode = parseLLMResponse(raw.get());
            }
        }

        WorldNode candidate = llmNode.orElseGet(() -> proposeWithTemplate(request, parent,
                suggestedX, suggestedY, suggestedZ, entryDirection));

        // 2. Enforce rules strictly: validate -> auto-correct -> template fallback
        GenerationValidator.ValidationResult result = validator.validateNode(candidate, store.all());
        if (!result.valid()) {
            candidate = autoCorrect(candidate, result.errors());
            result = validator.validateNode(candidate, store.all());
            if (!result.valid()) {
                candidate = proposeWithTemplate(request, parent,
                        suggestedX, suggestedY, suggestedZ, entryDirection);
                result = validator.validateNode(candidate, store.all());
            }
        }

        if (result.valid() && store.size() < MAX_TOTAL_NODES) {
            store.put(candidate);
            return candidate;
        }

        return candidate;
    }

    /** Repairs common validator rejections (anachronisms or coordinate collisions) in place. */
    private WorldNode autoCorrect(WorldNode node, List<String> errors) {
        WorldNode corrected = node;
        for (String error : errors) {
            if (error.contains("anachronistic term")) {
                corrected = new WorldNode(
                        corrected.id(), corrected.layer(), validator.sanitizeName(corrected.district()),
                        validator.sanitizeName(corrected.name()),
                        "A quiet Victorian thoroughfare, fog-draped and gas-lit.",
                        corrected.x(), corrected.y(), corrected.z(),
                        corrected.exits(), corrected.parentId(), corrected.childrenIds(),
                        corrected.items(), corrected.tags(), corrected.discovered(),
                        corrected.visited(), true, "template-corrected", System.currentTimeMillis()
                );
            }
            if (error.contains("coordinate collision")) {
                corrected = new WorldNode(
                        corrected.id(), corrected.layer(), corrected.district(), corrected.name(),
                        corrected.description(),
                        corrected.x() + 1, corrected.y(), corrected.z(),
                        corrected.exits(), corrected.parentId(), corrected.childrenIds(),
                        corrected.items(), corrected.tags(), corrected.discovered(),
                        corrected.visited(), corrected.fictional(), corrected.generatedBy(),
                        System.currentTimeMillis()
                );
            }
        }
        return corrected;
    }

    /* --------------------------------------------------------------- templates (offline fallback) */

    private WorldNode proposeWithTemplate(GenerationRequest request, WorldNode parent,
                                          int suggestedX, int suggestedY, int suggestedZ,
                                          String entryDirection) {
        String district = parent != null ? parent.district() : "East End";
        String parentId = parent != null ? parent.id() : "city_london";

        String name = switch (parent != null ? parent.layer() : Layer.CITY) {
            case STREET -> "street_" + district.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_")
                    + "_" + suggestedX + "_" + suggestedY;
            case DISTRICT -> "district_" + district.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_");
            default -> "place_" + suggestedX + "_" + suggestedY;
        };

        String description = switch (parent != null ? parent.layer() : Layer.CITY) {
            case STREET -> "A gas-lit street in " + district + ", cobbled and misty.";
            case DISTRICT -> "The district of " + district + ", London.";
            default -> "A place in London.";
        };

        Layer layer = parent != null ? parent.layer().child() : Layer.STREET;
        if (layer == null) layer = Layer.STREET;

        return WorldNode.createStreet(
                name, district, name, description, suggestedX, suggestedY, suggestedZ, parentId
        ).withDiscovered(false).withVisited(false);
    }

    private Optional<WorldNode> exploreNearby(PlayerState player) {
        // Resolved by moveStreetByStreet; caller supplies current node id.
        return Optional.empty();
    }

    /* --------------------------------------------------------------- LLM prompts & parsing */

    private String buildLLMPrompt(GenerationRequest request, WorldNode parent,
                                  int x, int y, int z, String entryDirection) {
        String parentDesc = parent != null ? parent.name() : "London";
        return """
                You are a cartographer of fictional-but-plausible Victorian London (1888).
                Generate ONE location node as JSON only, no markdown fences, no extra text.
                
                Context: Player is near %s. Direction of travel: %s. Coordinates: %d,%d,%d.
                
                Required JSON fields:
                {
                  "id": "snake_case_id",
                  "name": "plausible Victorian name",
                  "district": "district name",
                  "description": "max 300 chars, sensory, gaslight/fog/cobblestones",
                  "x": %d,
                  "y": %d,
                  "z": %d,
                  "exits": {"north": "neighbor_id_or_null"},
                  "parentId": "%s",
                  "tags": ["foggy", "thoroughfare"],
                  "fictional": true
                }
                
                Rules: No electricity, cars, telephones, or post-1888 technology. Fictional but plausible names only.
                """.formatted(parentDesc, entryDirection, x, y, z, x, y, z,
                parent != null ? parent.id() : "city_london");
    }

    private Optional<WorldNode> parseLLMResponse(String raw) {
        try {
            com.fasterxml.jackson.databind.JsonNode tree =
                    new com.fasterxml.jackson.databind.ObjectMapper().readTree(raw);

            String id = tree.has("id") ? tree.get("id").asText() : "llm_node_" + System.currentTimeMillis();
            String name = tree.has("name") ? tree.get("name").asText() : "Unnamed Place";
            String district = tree.has("district") ? tree.get("district").asText() : "East End";
            String description = tree.has("description") ? tree.get("description").asText() : "";
            int x = tree.has("x") ? tree.get("x").asInt() : 0;
            int y = tree.has("y") ? tree.get("y").asInt() : 0;
            int z = tree.has("z") ? tree.get("z").asInt() : 0;
            String parentId = tree.has("parentId") ? tree.get("parentId").asText() : "city_london";

            Map<String, String> exits = new HashMap<>();
            if (tree.has("exits") && tree.get("exits").isObject()) {
                tree.get("exits").fields().forEachRemaining(e -> exits.put(e.getKey(), e.getValue().asText()));
            }

            List<String> tags = new ArrayList<>();
            if (tree.has("tags") && tree.get("tags").isArray()) {
                tree.get("tags").forEach(t -> tags.add(t.asText()));
            }

            boolean fictional = tree.has("fictional") && tree.get("fictional").asBoolean();

            WorldNode node = new WorldNode(
                    id, Layer.STREET, district, name, description, x, y, z,
                    exits, parentId, List.of(), List.of(), tags,
                    false, false, fictional, "llm", System.currentTimeMillis()
            );
            return Optional.of(node);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /**
     * Finds the WorldNode occupying the given cartesian coordinates.
     */
    public Optional<WorldNode> findNodeAt(int x, int y, int z) {
        return store.all().stream()
                .filter(n -> n.x() == x && n.y() == y && n.z() == z)
                .findFirst();
    }

    /**
     * Generates the first street-by-street step from the player's current position
     * toward a discovered target. Returns the next adjacent node to move into.
     */
    public Optional<WorldNode> generateStreetByStreetPath(PlayerState player, WorldNode target) {
        Optional<WorldNode> current = findNodeAt(player.x(), player.y(), player.z());
        if (current.isEmpty()) return Optional.empty();

        // Determine direction toward target
        int dx = target.x() - current.get().x();
        int dy = target.y() - current.get().y();
        int dz = target.z() - current.get().z();

        String direction;
        if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > Math.abs(dz)) {
            direction = dx > 0 ? "east" : "west";
        } else if (Math.abs(dy) > Math.abs(dz)) {
            direction = dy > 0 ? "north" : "south";
        } else {
            direction = dz > 0 ? "up" : "down";
        }

        return moveStreetByStreet(current.get().id(), direction);
    }

    /* --------------------------------------------------------------- adapter to engine */

    /**
     * Convert a WorldNode to a RoomNode for SpatialGraph traversal.
     * Returns empty if the node is not a ROOM or STREET layer.
     */
    public Optional<RoomNode> toRoomNode(String worldNodeId) {
        WorldNode node = store.get(worldNodeId);
        if (node == null || (!node.isRoom() && !node.isStreet())) {
            return Optional.empty();
        }
        return Optional.of(node.toRoomNode());
    }

    /* --------------------------------------------------------------- coordinate math */

    private static int[] directionDelta(String direction) {
        return switch (direction.toLowerCase(Locale.ROOT)) {
            case "north" -> new int[]{0, 1, 0};
            case "south" -> new int[]{0, -1, 0};
            case "east" -> new int[]{1, 0, 0};
            case "west" -> new int[]{-1, 0, 0};
            case "up" -> new int[]{0, 0, 1};
            case "down" -> new int[]{0, 0, -1};
            default -> new int[]{0, 0, 0};
        };
    }

    /**
     * Result of handling a WorldAgent command in the CLI loop.
     */
    public record TurnResult(
            boolean handled,
            List<String> notices,
            boolean shouldExit
    ) {
        public TurnResult {
            notices = notices == null ? List.of() : List.copyOf(notices);
        }

        public static TurnResult unhandled() {
            return new TurnResult(false, List.of(), false);
        }

        public static TurnResult handled(List<String> notices) {
            return new TurnResult(true, notices, false);
        }

        public static TurnResult exit(List<String> notices) {
            return new TurnResult(true, notices, true);
        }
    }
    /* --------------------------------------------------------------- unified travel resolution */

    /**
     * Outcome of resolving a travel intent.
     *
     * @param arrivedAt        the node the player ends up standing on
     * @param teleported       true if the player had already visited (instant return)
     * @param newlyGenerated   true if the destination did not exist and was generated now
     */
    public record TravelResult(WorldNode arrivedAt, boolean teleported, boolean newlyGenerated) {}

    /**
     * Resolves a natural-language destination into actual movement.
     * <ul>
     *   <li>Matches an existing standable place by fuzzy name and, if visited, teleports.</li>
     *   <li>Otherwise generates the named destination adjacent to the player and walks them there.</li>
     * </ul>
     * Naming a place (or seeing it on a map / hearing it from a companion) counts as knowing it,
     * so the world generates on demand instead of rejecting the request.
     */
    public Optional<TravelResult> travelTo(String destinationName, PlayerState player) {
        if (destinationName == null || destinationName.isBlank()) {
            return Optional.empty();
        }

        WorldNode current = ensureCurrentNode(player);

        Optional<WorldNode> match = findStandableByName(destinationName);
        if (match.isPresent()) {
            WorldNode target = match.get();
            if (isVisited(target.id())) {
                return Optional.of(new TravelResult(target, true, false));
            }
            discover(target.id());
            teleportTo(target.id());
            return Optional.of(new TravelResult(target, false, false));
        }

        WorldNode created = createNamedDestination(destinationName, current);
        if (created == null) {
            return Optional.empty();
        }
        return Optional.of(new TravelResult(created, false, true));
    }

    /**
     * Fuzzy-matches a standable (ROOM/STREET) node by name: normalized equality first,
     * then substring containment. "the docks" matches "Docks" or "London Docks".
     */
    public Optional<WorldNode> findStandableByName(String name) {
        String norm = normalize(name);
        if (norm.isEmpty()) return Optional.empty();

        Optional<WorldNode> exact = store.all().stream()
                .filter(n -> n.isRoom() || n.isStreet())
                .filter(n -> normalize(n.name()).equals(norm))
                .findFirst();
        if (exact.isPresent()) return exact;

        return store.all().stream()
                .filter(n -> n.isRoom() || n.isStreet())
                .filter(n -> {
                    String nn = normalize(n.name());
                    return !nn.isEmpty() && (nn.contains(norm) || norm.contains(nn));
                })
                .findFirst();
    }

    private static String normalize(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String toTitleCase(String s) {
        if (s == null || s.isBlank()) return "Unknown Place";
        String[] words = s.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0)))
              .append(w.substring(1).toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }


    /**
     * Ensures a standable node exists at the player's coordinates so street-by-street
     * generation has an anchor. Seeds the starting warehouse district if needed.
     */
    private WorldNode ensureCurrentNode(PlayerState player) {
        Optional<WorldNode> existing = findStandableAt(player.x(), player.y(), player.z());
        if (existing.isPresent()) return existing.get();

        String id = "start_" + player.x() + "_" + player.y() + "_" + player.z();
        WorldNode node = WorldNode.createStreet(
                id, "London Docks", "Wapping Basin",
                "The fog-bound warehouses and basins of Wapping, east of the City.",
                player.x(), player.y(), player.z(), "district_east_end"
        ).withDiscovered(true).withVisited(true);
        store.put(node);
        return node;
    }

    /** Finds a ROOM or STREET node at the given coordinates (ignores district/city layers). */
    public Optional<WorldNode> findStandableAt(int x, int y, int z) {
        return store.all().stream()
                .filter(n -> (n.isRoom() || n.isStreet()) && n.x() == x && n.y() == y && n.z() == z)
                .findFirst();
    }

    /**
     * Generates a brand-new standable destination named after the player's request,
     * placed on the first free adjacent coordinate, validated, linked bidirectionally,
     * and marked discovered+visited so the player arrives.
     */
    private WorldNode createNamedDestination(String name, WorldNode current) {
        String prettyName = toTitleCase(name);
        String district = current.district();
        String parentId = (current.parentId() != null && !current.parentId().isBlank())
                ? current.parentId() : "district_east_end";

        for (String dir : new String[]{"north", "east", "south", "west"}) {
            int[] d = directionDelta(dir);
            int nx = current.x() + d[0];
            int ny = current.y() + d[1];
            int nz = current.z() + d[2];
            if (findStandableAt(nx, ny, nz).isPresent()) continue;

            String id = "place_" + normalize(prettyName);
            String desc = "A short walk from " + current.name() + " brings you to " + prettyName
                    + ". Gas lamps gutter in the fog and cobbles glisten with Thames damp.";

            WorldNode node = WorldNode.createStreet(id, district, prettyName, desc, nx, ny, nz, parentId)
                    .withDiscovered(true).withVisited(true);

            GenerationValidator.ValidationResult vr = validator.validateNode(node, store.all());
            if (!vr.valid()) {
                node = autoCorrect(node, vr.errors());
                vr = validator.validateNode(node, store.all());
                if (!vr.valid()) continue; // try the next direction
            }

            // Link both directions so the graph stays connected
            store.put(current.withExits(withExit(current.exits(), dir, node.id())));
            store.put(node.withExits(withExit(node.exits(), reverseDir(dir), current.id())));
            return node;
        }
        return null;
    }

    private static Map<String, String> withExit(Map<String, String> exits, String dir, String targetId) {
        Map<String, String> m = new HashMap<>(exits);
        m.put(dir, targetId);
        return m;
    }

    private static String reverseDir(String dir) {
        return switch (dir) {
            case "north" -> "south";
            case "south" -> "north";
            case "east" -> "west";
            case "west" -> "east";
            case "up" -> "down";
            case "down" -> "up";
            default -> dir;
        };
    }


}

