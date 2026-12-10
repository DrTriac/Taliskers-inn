package game.gm;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import game.engine.SpatialGraph;
import game.model.CharacterStats;
import game.model.CompanionState;
import game.model.Item;
import game.model.NpcProfile;
import game.model.PlayerState;
import game.model.RoomNode;
import game.repository.ItemRepository;
import game.repository.NpcRegistry;
import game.social.SocialAgent;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * Grounded {@code @Tool} methods exposed to LangChain4j so the LLM Game Master queries
 * real deterministic engine state (containers, objects, fixed NPC stats, player meters,
 * item bonuses, and conversation-gated NPC attitudes) instead of hallucinating outcomes.
 */
public class GmTools {

    @FunctionalInterface
    public interface PlayerStateSupplier {
        PlayerState get();
    }

    private final SpatialGraph spatialGraph;
    private final ItemRepository itemRepository;
    private final PlayerStateSupplier playerSupplier;
    private final Consumer<PlayerState> playerUpdater;
    private final Supplier<CompanionState> companionSupplier;
    private final NpcRegistry npcRegistry;
    private final Supplier<SocialAgent> socialAgentSupplier;
    private final RandomGenerator random;

    public GmTools(SpatialGraph spatialGraph, ItemRepository itemRepository, PlayerStateSupplier playerSupplier) {
        this(spatialGraph, itemRepository, playerSupplier, updated -> {}, () -> null, new NpcRegistry(), () -> null, new SecureRandom());
    }

    public GmTools(
            SpatialGraph spatialGraph,
            ItemRepository itemRepository,
            PlayerStateSupplier playerSupplier,
            RandomGenerator random
    ) {
        this(spatialGraph, itemRepository, playerSupplier, updated -> {}, () -> null, new NpcRegistry(), () -> null, random);
    }

    public GmTools(
            SpatialGraph spatialGraph,
            ItemRepository itemRepository,
            PlayerStateSupplier playerSupplier,
            Consumer<PlayerState> playerUpdater,
            Supplier<CompanionState> companionSupplier,
            NpcRegistry npcRegistry
    ) {
        this(spatialGraph, itemRepository, playerSupplier, playerUpdater, companionSupplier, npcRegistry, () -> null, new SecureRandom());
    }

    public GmTools(
            SpatialGraph spatialGraph,
            ItemRepository itemRepository,
            PlayerStateSupplier playerSupplier,
            Consumer<PlayerState> playerUpdater,
            Supplier<CompanionState> companionSupplier,
            NpcRegistry npcRegistry,
            RandomGenerator random
    ) {
        this(spatialGraph, itemRepository, playerSupplier, playerUpdater, companionSupplier, npcRegistry, () -> null, random);
    }

    public GmTools(
            SpatialGraph spatialGraph,
            ItemRepository itemRepository,
            PlayerStateSupplier playerSupplier,
            Consumer<PlayerState> playerUpdater,
            Supplier<CompanionState> companionSupplier,
            NpcRegistry npcRegistry,
            Supplier<SocialAgent> socialAgentSupplier,
            RandomGenerator random
    ) {
        this.spatialGraph = Objects.requireNonNull(spatialGraph, "spatialGraph must not be null");
        this.itemRepository = Objects.requireNonNull(itemRepository, "itemRepository must not be null");
        this.playerSupplier = Objects.requireNonNull(playerSupplier, "playerSupplier must not be null");
        this.playerUpdater = Objects.requireNonNull(playerUpdater, "playerUpdater must not be null");
        this.companionSupplier = Objects.requireNonNull(companionSupplier, "companionSupplier must not be null");
        this.npcRegistry = Objects.requireNonNull(npcRegistry, "npcRegistry must not be null");
        this.socialAgentSupplier = Objects.requireNonNull(socialAgentSupplier, "socialAgentSupplier must not be null");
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

    @Tool("Performs a deterministic d20 skill check for an actor and attribute against a target Difficulty Class (dc), factoring in D&D 1-20 stat modifiers, Gentleman bearing, intoxication penalties, and carried item bonuses.")
    public String resolveSkillCheck(
            @P("The actor attempting the check, e.g. player, Arthur, or an NPC name") String actor,
            @P("The D&D attribute or skill tested, e.g. strength, dexterity, constitution, wisdom, intelligence, lockpicking, perception, persuasion, gentleman") String attribute,
            @P("The target Difficulty Class (DC) to meet or beat") int dc
    ) {
        String safeActor = (actor == null || actor.isBlank()) ? "player" : actor.trim();
        String safeAttribute = (attribute == null || attribute.isBlank()) ? "general" : attribute.trim();
        int roll = random.nextInt(1, 21);

        ResolvedActor resolved = resolveActor(safeActor);
        String attrKey = normalizeKey(safeAttribute);
        int statMod;
        int intoxPenalty = 0;

        // Social/etiquette skills use the dynamic Gentleman meter (-5..+5) instead of a fixed D&D stat
        if (isGentlemanCheck(attrKey)) {
            statMod = Math.floorDiv(resolved.gentleman() - 50, 10);
        } else {
            statMod = resolved.stats().modifierFor(safeAttribute).orElse(0);
            // Intoxication dulls coordination, awareness, and reasoning (DEX, WIS, INT)
            Optional<CharacterStats.Stat> governed = CharacterStats.Stat.resolve(safeAttribute);
            if (governed.isPresent() && resolved.intoxicationPenalty() != 0) {
                CharacterStats.Stat stat = governed.get();
                if (stat == CharacterStats.Stat.DEXTERITY
                        || stat == CharacterStats.Stat.WISDOM
                        || stat == CharacterStats.Stat.INTELLIGENCE) {
                    intoxPenalty = resolved.intoxicationPenalty();
                }
            }
        }

        int itemBonus = computeItemBonus(resolved.inventory(), safeAttribute);
        int total = roll + statMod + itemBonus + intoxPenalty;

        // Natural 20 and natural 1 remain critical outcomes regardless of modifiers
        String outcome;
        if (roll == 20) {
            outcome = "CRITICAL_SUCCESS";
        } else if (roll == 1) {
            outcome = "CRITICAL_FAILURE";
        } else if (total >= dc) {
            outcome = "SUCCESS";
        } else {
            outcome = "FAILURE";
        }

        return String.format(
                Locale.ROOT,
                "SkillCheck[actor=%s, attribute=%s, d20=%d, statMod=%s, itemBonus=%s, intoxPenalty=%s, total=%d, dc=%d, outcome=%s]",
                safeActor,
                safeAttribute,
                roll,
                CharacterStats.formatMod(statMod),
                CharacterStats.formatMod(itemBonus),
                CharacterStats.formatMod(intoxPenalty),
                total,
                dc,
                outcome
        );
    }

    @Tool("Returns the player's current D&D 1-20 attributes, dynamic meters (health, intoxication, composure, gentleman %), and passive item bonuses.")
    public String inspectPlayerStats() {
        PlayerState player = playerSupplier.get();
        String bonuses = formatActiveItemBonuses(player.inventory());
        return String.format(
                Locale.ROOT,
                "PlayerStats[%s | Health=%d/%d | Intoxication=%d/100 (%s, checkPenalty=%d) | Composure=%d/100 | Gentleman=%d%% (%s, mod=%s) | ItemBonuses=%s]",
                player.stats().formatCompact(),
                player.health(),
                player.maxHealth(),
                player.intoxication(),
                player.intoxicationStateLabel(),
                player.intoxicationPenalty(),
                player.composure(),
                player.gentleman(),
                player.gentlemanTierLabel(),
                CharacterStats.formatMod(player.gentlemanModifier()),
                bonuses
        );
    }

    @Tool("Adjusts the player's dynamic meters (health, intoxication, composure, gentleman) after an in-world event such as drinking alcohol, suffering injury, witnessing shock, sobering up, or gaining/losing social respect.")
    public String adjustPlayerMeters(
            @P("Change in health (positive heals, negative damages)") int healthDelta,
            @P("Change in intoxication (positive when drinking/taking opiates, negative when sobering up)") int intoxicationDelta,
            @P("Change in composure (positive calms nerves, negative shakes composure)") int composureDelta,
            @P("Change in gentleman percentage (positive for sober/wealthy/high-society conduct, negative for disgrace or unpolished behavior; leave 0 to apply automatic intoxication erosion when intoxicationDelta > 0)") int gentlemanDelta,
            @P("Brief factual reason for the meter change") String reason
    ) {
        PlayerState before = playerSupplier.get();
        PlayerState after = before.withMetersAdjusted(healthDelta, intoxicationDelta, composureDelta, gentlemanDelta);
        playerUpdater.accept(after);
        String safeReason = (reason == null || reason.isBlank()) ? "event" : reason.trim();
        return String.format(
                Locale.ROOT,
                "MetersUpdated[reason=%s | Health=%d->%d/%d | Intoxication=%d->%d/100 | Composure=%d->%d/100 | Gentleman=%d%%->%d%% (%s)]",
                safeReason,
                before.health(), after.health(), after.maxHealth(),
                before.intoxication(), after.intoxication(),
                before.composure(), after.composure(),
                before.gentleman(), after.gentleman(), after.gentlemanTierLabel()
        );
    }

    @Tool("Checks how an NPC currently regards the player and what they are doing, returning qualitative cues only (never numeric scores).")
    public String inspectNpcAttitude(
            @P("The name or identifier of the NPC, e.g. Barkeep Talisker, Inspector Thorne, Arthur") String npcName
    ) {
        SocialAgent socialAgent = socialAgentSupplier.get();
        if (socialAgent == null) {
            return "Social simulation is not active for this session.";
        }
        return socialAgent.inspectNpcAttitude(npcName, playerSupplier.get());
    }

    @Tool("Checks whether a speaker NPC trusts the player enough to answer a conversational question about another NPC or their relationship. If WITHHELD, have the NPC deflect or refuse in character; if ALLOWED, weave their impression and rumours naturally into dialogue without ever quoting numbers.")
    public String askNpcAbout(
            @P("The NPC the player is speaking to, e.g. Arthur or Barkeep Talisker") String speakerNpc,
            @P("The other NPC the player is asking about, e.g. Inspector Thorne") String subjectNpc
    ) {
        SocialAgent socialAgent = socialAgentSupplier.get();
        if (socialAgent == null) {
            return "Social simulation is not active for this session.";
        }
        return socialAgent.askNpcAbout(speakerNpc, subjectNpc, playerSupplier.get()).formatForTool();
    }

    /**
     * Sums passive bonuses from carried items for the requested skill/attribute.
     * Duplicate item IDs are deduplicated so carrying multiples of the same tool does not stack.
     */
    public int computeItemBonus(List<String> inventory, String attributeOrSkill) {
        if (inventory == null || inventory.isEmpty() || attributeOrSkill == null || attributeOrSkill.isBlank()) {
            return 0;
        }
        Set<String> uniqueItemIds = new LinkedHashSet<>(inventory);
        int bonus = 0;
        for (String itemId : uniqueItemIds) {
            Optional<Item> itemOpt = itemRepository.findById(itemId);
            if (itemOpt.isPresent()) {
                bonus += itemOpt.get().bonusFor(attributeOrSkill);
            }
        }
        return bonus;
    }

    /** Formats a human-readable summary of all passive stat/skill bonuses granted by carried items. */
    public String formatActiveItemBonuses(List<String> inventory) {
        if (inventory == null || inventory.isEmpty()) {
            return "none";
        }
        Set<String> uniqueItemIds = new LinkedHashSet<>(inventory);
        List<String> parts = new ArrayList<>();
        for (String itemId : uniqueItemIds) {
            itemRepository.findById(itemId).ifPresent(item -> {
                if (!item.statBonuses().isEmpty()) {
                    String bonusList = item.statBonuses().entrySet().stream()
                            .map(e -> e.getKey() + " " + CharacterStats.formatMod(e.getValue()))
                            .collect(Collectors.joining(", "));
                    parts.add(item.name() + " (" + bonusList + ")");
                }
            });
        }
        return parts.isEmpty() ? "none" : String.join("; ", parts);
    }

    /**
     * Resolves an actor string to live stats and inventory:
     * player -&gt; active companion -&gt; fixed {@link NpcRegistry} profile -&gt; average defaults.
     */
    private ResolvedActor resolveActor(String actor) {
        String norm = normalizeKey(actor);
        if (norm.equals("player") || norm.equals("you") || norm.equals("self") || norm.equals("protagonist")) {
            PlayerState player = playerSupplier.get();
            return new ResolvedActor(player.stats(), player.gentleman(), player.intoxicationPenalty(), player.inventory());
        }
        CompanionState companion = companionSupplier.get();
        if (companion != null) {
            String compName = normalizeKey(companion.name());
            if (compName.equals(norm) || compName.contains(norm) || norm.contains(compName)) {
                return new ResolvedActor(companion.stats(), companion.gentleman(), 0, companion.inventory());
            }
        }
        Optional<NpcProfile> npc = npcRegistry.findByActorName(actor);
        if (npc.isPresent()) {
            NpcProfile profile = npc.get();
            return new ResolvedActor(profile.stats(), profile.gentleman(), 0, List.of());
        }
        return new ResolvedActor(CharacterStats.DEFAULT_AVERAGE, PlayerState.DEFAULT_GENTLEMAN, 0, List.of());
    }

    private static boolean isGentlemanCheck(String attrKey) {
        return switch (attrKey) {
            case "gentleman", "etiquette", "persuasion", "charm", "bribe", "bribery",
                    "diplomacy", "high_society", "social", "reputation" -> true;
            default -> false;
        };
    }

    private record ResolvedActor(
            CharacterStats stats,
            int gentleman,
            int intoxicationPenalty,
            List<String> inventory
    ) {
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
