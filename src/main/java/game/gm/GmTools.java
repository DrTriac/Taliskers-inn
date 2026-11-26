package game.gm;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import game.engine.SpatialGraph;
import game.model.Item;
import game.model.PlayerState;
import game.model.RoomNode;
import game.repository.ItemRepository;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * Grounded {@code @Tool} methods exposed to LangChain4j so the LLM Game Master queries
 * real deterministic engine state instead of hallucinating items, features, or outcomes.
 */
public class GmTools {

    @FunctionalInterface
    public interface PlayerStateSupplier {
        PlayerState get();
    }

    private final SpatialGraph spatialGraph;
    private final ItemRepository itemRepository;
    private final PlayerStateSupplier playerSupplier;
    private final RandomGenerator random;

    public GmTools(SpatialGraph spatialGraph, ItemRepository itemRepository, PlayerStateSupplier playerSupplier) {
        this(spatialGraph, itemRepository, playerSupplier, new SecureRandom());
    }

    public GmTools(
            SpatialGraph spatialGraph,
            ItemRepository itemRepository,
            PlayerStateSupplier playerSupplier,
            RandomGenerator random
    ) {
        this.spatialGraph = Objects.requireNonNull(spatialGraph, "spatialGraph must not be null");
        this.itemRepository = Objects.requireNonNull(itemRepository, "itemRepository must not be null");
        this.playerSupplier = Objects.requireNonNull(playerSupplier, "playerSupplier must not be null");
        this.random = Objects.requireNonNull(random, "random must not be null");
    }

    @Tool("Checks whether the named container exists in the player's current room and returns the exact items inside it.")
    public String searchContainer(
            @P("The name or identifier of the container to search, e.g. rusted_locker") String containerName
    ) {
        if (containerName == null || containerName.isBlank()) {
            return "No container name was provided.";
        }
        PlayerState player = playerSupplier.get();
        Optional<RoomNode> roomOpt = spatialGraph.getRoom(player.x(), player.y(), player.z());
        if (roomOpt.isEmpty()) {
            return "No room exists at player coordinates " + SpatialGraph.coordinateKey(player.x(), player.y(), player.z()) + ".";
        }

        RoomNode room = roomOpt.get();
        Optional<Map.Entry<String, List<String>>> matched = findMatchingContainer(room, containerName);
        if (matched.isEmpty()) {
            String available = room.containers().isEmpty()
                    ? "none"
                    : String.join(", ", room.containers().keySet());
            return "Container '" + containerName + "' does not exist in " + room.title()
                    + ". Available containers here: " + available + ".";
        }

        String actualName = matched.get().getKey();
        List<String> itemIds = matched.get().getValue();
        if (itemIds.isEmpty()) {
            return "Container '" + actualName + "' in " + room.title() + " is empty.";
        }

        String itemDetails = itemIds.stream()
                .map(id -> itemRepository.findById(id)
                        .map(item -> item.id() + " (" + item.name() + ", tags=" + item.tags() + "): " + item.description())
                        .orElse(id + " (unregistered item id)"))
                .collect(Collectors.joining("; "));
        return "Container '" + actualName + "' contains " + itemIds.size() + " item(s): " + itemDetails;
    }

    @Tool("Inspects a physical feature, visible item, or exit in the player's current room without inventing details.")
    public String inspectObject(
            @P("The name or identifier of the object, item, exit, or room feature to inspect") String objectName
    ) {
        if (objectName == null || objectName.isBlank()) {
            return "No object name was provided.";
        }
        PlayerState player = playerSupplier.get();
        Optional<RoomNode> roomOpt = spatialGraph.getRoom(player.x(), player.y(), player.z());
        if (roomOpt.isEmpty()) {
            return "No room exists at player coordinates " + SpatialGraph.coordinateKey(player.x(), player.y(), player.z()) + ".";
        }

        RoomNode room = roomOpt.get();
        String query = normalizeKey(objectName);

        // 1. Check containers in the room
        Optional<Map.Entry<String, List<String>>> containerMatch = findMatchingContainer(room, objectName);
        if (containerMatch.isPresent()) {
            String key = containerMatch.get().getKey();
            int count = containerMatch.get().getValue().size();
            return "Object '" + key + "' is a container in " + room.title()
                    + " currently holding " + count + " item(s). Call searchContainer('" + key + "') for exact contents.";
        }

        // 2. Check floor items and player inventory items
        List<String> visibleItemIds = new ArrayList<>(room.floorItemIds());
        visibleItemIds.addAll(player.inventory());
        for (String itemId : visibleItemIds) {
            Optional<Item> itemOpt = itemRepository.findById(itemId);
            if (itemOpt.isPresent()) {
                Item item = itemOpt.get();
                if (normalizeKey(item.id()).equals(query) || normalizeKey(item.name()).contains(query)) {
                    String location = room.floorItemIds().contains(itemId) ? "on the floor" : "in player inventory";
                    return "Item '" + item.name() + "' [" + item.id() + "] (" + location + ", rarity="
                            + item.rarity() + ", tags=" + item.tags() + "): " + item.description();
                }
            } else if (normalizeKey(itemId).equals(query)) {
                return "Unregistered item '" + itemId + "' is present.";
            }
        }

        // 3. Check exits
        for (Map.Entry<String, String> exit : room.exits().entrySet()) {
            if (normalizeKey(exit.getKey()).equals(query) || normalizeKey(exit.getValue()).equals(query)) {
                Optional<RoomNode> dest = spatialGraph.move(room.x(), room.y(), room.z(), exit.getKey());
                String destDesc = dest.map(r -> r.title() + " (" + r.district() + ")").orElse(exit.getValue());
                return "Exit '" + exit.getKey() + "' leads toward: " + destDesc + ".";
            }
        }

        // 4. Check room architectural description
        String lowerQuery = objectName.trim().toLowerCase(Locale.ROOT);
        if (room.description().toLowerCase(Locale.ROOT).contains(lowerQuery)
                || room.title().toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return "Physical feature '" + objectName.trim() + "' is part of " + room.title()
                    + ". Observed facts: " + room.description();
        }

        return "No object, item, or feature matching '" + objectName.trim() + "' is observable in " + room.title() + ".";
    }

    @Tool("Performs a deterministic d20 skill check for an actor and attribute against a target Difficulty Class (dc).")
    public String resolveSkillCheck(
            @P("The actor attempting the check, e.g. player or companion name") String actor,
            @P("The skill or attribute tested, e.g. lockpicking, perception, strength, persuasion") String attribute,
            @P("The target Difficulty Class (DC) to meet or beat") int dc
    ) {
        String safeActor = (actor == null || actor.isBlank()) ? "player" : actor.trim();
        String safeAttribute = (attribute == null || attribute.isBlank()) ? "general" : attribute.trim();
        int roll = random.nextInt(1, 21);

        String outcome;
        if (roll == 20) {
            outcome = "CRITICAL_SUCCESS";
        } else if (roll == 1) {
            outcome = "CRITICAL_FAILURE";
        } else if (roll >= dc) {
            outcome = "SUCCESS";
        } else {
            outcome = "FAILURE";
        }

        return String.format(
                Locale.ROOT,
                "SkillCheck[actor=%s, attribute=%s, d20=%d, dc=%d, outcome=%s]",
                safeActor,
                safeAttribute,
                roll,
                dc,
                outcome
        );
    }

    private static Optional<Map.Entry<String, List<String>>> findMatchingContainer(RoomNode room, String containerName) {
        String normalizedTarget = normalizeKey(containerName);
        for (Map.Entry<String, List<String>> entry : room.containers().entrySet()) {
            if (normalizeKey(entry.getKey()).equals(normalizedTarget)) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    private static String normalizeKey(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }
}
