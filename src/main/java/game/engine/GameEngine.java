package game.engine;

import game.gm.GameMasterService;
import game.gm.GmTools;
import game.gm.NarrativeMemory;
import game.model.CharacterStats;
import game.model.CompanionState;
import game.model.GmTurnResult;
import game.model.Item;
import game.model.PlayerState;
import game.model.RoomNode;
import game.model.WorldClock;
import game.repository.ItemRepository;
import game.repository.NpcRegistry;
import game.save.GameSavePayload;
import game.save.SaveManager;
import game.save.SaveMetadata;
import game.save.SaveType;
import game.social.SocialAgent;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Deterministic core game loop coordinator bridging {@link SpatialGraph}, {@link SaveManager},
 * {@link NarrativeMemory}, and {@link GameMasterService}.
 */
public class GameEngine {

    /**
     * Immutable outcome of processing one player input line: deterministic notices,
     * optional LLM Game Master output, and whether the session should exit.
     */
    public record TurnResponse(
            List<String> notices,
            GmTurnResult gmResult,
            boolean shouldExit
    ) {
        public TurnResponse {
            notices = notices == null ? List.of() : List.copyOf(notices);
        }

        public static TurnResponse notice(String message) {
            return new TurnResponse(List.of(message), null, false);
        }

        public static TurnResponse notices(List<String> messages) {
            return new TurnResponse(messages, null, false);
        }

        public static TurnResponse narrative(GmTurnResult gmResult) {
            return new TurnResponse(List.of(), gmResult, false);
        }
    }

    private static final int MINUTES_PER_MOVE = 5;
    private static final int MINUTES_PER_TURN = 10;
    private static final int MINUTES_PER_TRAVEL = 30;

    private final ItemRepository itemRepository;
    private final SaveManager saveManager;
    private final GameMasterService gameMasterService;
    private final SocialAgent socialAgent;

    private SpatialGraph spatialGraph;
    private NarrativeMemory narrativeMemory;
    private PlayerState player;
    private CompanionState companion;
    private WorldClock clock;

    public GameEngine(
            ItemRepository itemRepository,
            SpatialGraph spatialGraph,
            SaveManager saveManager,
            NarrativeMemory narrativeMemory,
            PlayerState player,
            CompanionState companion,
            GameMasterService gameMasterService
    ) {
        this(itemRepository, spatialGraph, saveManager, narrativeMemory, player, companion,
                gameMasterService, new SocialAgent());
    }

    public GameEngine(
            ItemRepository itemRepository,
            SpatialGraph spatialGraph,
            SaveManager saveManager,
            NarrativeMemory narrativeMemory,
            PlayerState player,
            CompanionState companion,
            GameMasterService gameMasterService,
            SocialAgent socialAgent
    ) {
        this.itemRepository = Objects.requireNonNull(itemRepository, "itemRepository must not be null");
        this.spatialGraph = Objects.requireNonNull(spatialGraph, "spatialGraph must not be null");
        this.saveManager = Objects.requireNonNull(saveManager, "saveManager must not be null");
        this.narrativeMemory = Objects.requireNonNull(narrativeMemory, "narrativeMemory must not be null");
        this.player = Objects.requireNonNull(player, "player must not be null");
        this.companion = Objects.requireNonNull(companion, "companion must not be null");
        this.gameMasterService = Objects.requireNonNull(gameMasterService, "gameMasterService must not be null");
        this.socialAgent = Objects.requireNonNull(socialAgent, "socialAgent must not be null");
        this.clock = WorldClock.initial();
    }

    /** Creates a starting player with average (all-10) D&amp;D stats and baseline gear. */
    public static PlayerState defaultPlayer() {
        return defaultPlayer(CharacterStats.DEFAULT_AVERAGE);
    }

    /** Creates a starting player using the chosen D&amp;D 1-20 attributes and average baseline meters. */
    public static PlayerState defaultPlayer(CharacterStats stats) {
        return PlayerState.withStartingStats(
                stats,
                12,
                List.of("brass_watch", "london_gazetteer"),
                0, 0, 0
        );
    }

    /** Creates Arthur, the companion with fixed Bow Street Runner stats. */
    public static CompanionState defaultCompanion() {
        return new CompanionState(
                "Arthur",
                "Former Bow Street Runner",
                "loyal, dryly skeptical",
                NpcRegistry.ARTHUR_STATS,
                NpcRegistry.ARTHUR_STATS.maxHealth(),
                NpcRegistry.ARTHUR_STATS.maxHealth(),
                NpcRegistry.ARTHUR_GENTLEMAN,
                List.of("bulls_eye_lantern", "bobbies_truncheon")
        );
    }

    public PlayerState getPlayer() {
        return player;
    }

    /** Replaces the active {@link PlayerState} snapshot (used by engine commands and {@link GmTools}). */
    public void updatePlayer(PlayerState updated) {
        this.player = Objects.requireNonNull(updated, "updated player must not be null");
    }

    /**
     * Teleports the player to new coordinates, advancing the world clock and preserving stats and inventory.
     */
    public void teleportPlayer(int x, int y, int z) {
        this.player = player.withCoordinates(x, y, z);
        this.clock = clock.advanceMinutes(MINUTES_PER_TRAVEL);
        this.socialAgent.tickWorld(clock, player);
    }

    public CompanionState getCompanion() {
        return companion;
    }

    public SpatialGraph getSpatialGraph() {
        return spatialGraph;
    }

    public NarrativeMemory getNarrativeMemory() {
        return narrativeMemory;
    }

    public WorldClock getClock() {
        return clock;
    }

    public SocialAgent getSocialAgent() {
        return socialAgent;
    }

    /** Builds a {@link GmTools} instance bound to this engine's live player, companion, and social agent. */
    public GmTools createGmTools() {
        return new GmTools(
                spatialGraph,
                itemRepository,
                this::getPlayer,
                this::updatePlayer,
                this::getCompanion,
                new NpcRegistry(),
                this::getSocialAgent,
                new java.security.SecureRandom()
        );
    }

    /** Returns the {@link RoomNode} at the player's current coordinates. */
    public RoomNode getCurrentRoom() {
        return spatialGraph.getRoomForPlayer(player)
                .orElseThrow(() -> new IllegalStateException(
                        "No room at player coordinates " + SpatialGraph.coordinateKey(player.x(), player.y(), player.z())
                ));
    }

    /**
     * Returns formatted lines describing the player's current room at startup or after loading.
     */
    public List<String> describeCurrentLocation() {
        RoomNode room = getCurrentRoom();
        List<String> lines = new ArrayList<>();
        lines.add(room.title() + " — " + room.district()
                + " (" + SpatialGraph.coordinateKey(room.x(), room.y(), room.z()) + ")");
        lines.add(room.description());
        if (!room.containers().isEmpty()) {
            lines.add("Visible containers: " + String.join(", ", room.containers().keySet()));
        }
        if (!room.exits().isEmpty()) {
            lines.add("Exits: " + formatExits(room));
        }
        return List.copyOf(lines);
    }

    /**
     * Parses meta-commands and directional movement directly; forwards narrative actions to the LLM GM.
     */
    public TurnResponse handleInput(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) {
            return TurnResponse.notices(List.of());
        }
        String trimmed = rawInput.trim();

        // Split-brain boundary: slash commands and cardinal movement stay 100% deterministic
        // and never spend an LLM turn.
        if (trimmed.startsWith("/")) {
            return handleMetaCommand(trimmed);
        }

        Optional<SpatialGraph.Direction> direction = SpatialGraph.Direction.parse(trimmed);
        if (direction.isPresent()) {
            return handleMove(direction.get());
        }

        return handleNarrativeTurn(trimmed);
    }

    /** Dispatches deterministic {@code /command} utilities (saves, stats, inventory, item use). */
    private TurnResponse handleMetaCommand(String commandLine) {
        String[] parts = commandLine.split("\\s+", 2);
        String cmd = parts[0].toLowerCase(Locale.ROOT);
        String arg = parts.length > 1 ? parts[1].trim() : "";

        return switch (cmd) {
            case "/quicksave" -> {
                Path saved = saveManager.quickSave(buildSavePayload(SaveType.QUICKSAVE, "quicksave"));
                yield TurnResponse.notice("[Saved to " + saved.getFileName() + "]");
            }
            case "/quickload" -> {
                try {
                    GameSavePayload payload = saveManager.loadQuickSave();
                    applyLoadedPayload(payload);
                    List<String> lines = new ArrayList<>();
                    lines.add("[Loaded " + SaveManager.QUICKSAVE_FILENAME + "]");
                    lines.addAll(describeCurrentLocation());
                    yield TurnResponse.notices(lines);
                } catch (RuntimeException e) {
                    yield TurnResponse.notice("[Quickload failed: " + e.getMessage() + "]");
                }
            }
            case "/save" -> {
                if (arg.isBlank()) {
                    yield TurnResponse.notice("[Usage: /save <name>]");
                }
                try {
                    Path saved = saveManager.manualSave(arg, buildSavePayload(SaveType.MANUAL, arg));
                    yield TurnResponse.notice("[Saved to " + saved.getFileName() + "]");
                } catch (RuntimeException e) {
                    yield TurnResponse.notice("[Save failed: " + e.getMessage() + "]");
                }
            }
            case "/load" -> {
                if (arg.isBlank()) {
                    yield TurnResponse.notice("[Usage: /load <name>]");
                }
                try {
                    GameSavePayload payload = saveManager.loadManualSave(arg);
                    applyLoadedPayload(payload);
                    List<String> lines = new ArrayList<>();
                    lines.add("[Loaded " + arg + ".sav]");
                    lines.addAll(describeCurrentLocation());
                    yield TurnResponse.notices(lines);
                } catch (RuntimeException e) {
                    yield TurnResponse.notice("[Load failed: " + e.getMessage() + "]");
                }
            }
            case "/inventory", "/inv" -> TurnResponse.notices(formatInventoryLines());
            case "/stats", "/stat", "/status" -> TurnResponse.notices(formatStatsLines());
            case "/use", "/drink", "/consume" -> handleUseItem(arg);
            case "/help" -> TurnResponse.notices(List.of(
                    "[Meta-commands: /stats, /inventory, /use <item>, /quicksave, /quickload, /save <name>, /load <name>, /help, /quit]",
                    "[Navigation: north, south, east, west, up, down]"
            ));
            case "/quit", "/exit" -> new TurnResponse(List.of("[Stepping back into the London fog. Farewell.]"), null, true);
            default -> TurnResponse.notice("[Unknown command: " + cmd + ". Type /help for options.]");
        };
    }

    /**
     * Resolves {@code /use <item>} against carried items, applying any meter effects
     * (Health, Intoxication, Composure, Gentleman) and removing consumable items.
     */
    private TurnResponse handleUseItem(String rawTarget) {
        if (rawTarget == null || rawTarget.isBlank()) {
            return TurnResponse.notice("[Usage: /use <item>]");
        }
        String query = normalizeKey(rawTarget);
        String matchedId = null;
        Item matchedItem = null;

        // Match by exact ID/name first, then normalized substring against items in the player's bag
        for (String itemId : player.inventory()) {
            Optional<Item> itemOpt = itemRepository.findById(itemId);
            if (itemOpt.isPresent()) {
                Item candidate = itemOpt.get();
                if (normalizeKey(candidate.id()).equals(query)
                        || normalizeKey(candidate.name()).equals(query)
                        || normalizeKey(candidate.name()).contains(query)
                        || normalizeKey(candidate.id()).contains(query)) {
                    matchedId = itemId;
                    matchedItem = candidate;
                    break;
                }
            } else if (normalizeKey(itemId).equals(query)) {
                matchedId = itemId;
                break;
            }
        }

        if (matchedId == null) {
            return TurnResponse.notice("[You do not carry anything matching '" + rawTarget.trim() + "'.]");
        }
        if (matchedItem == null || matchedItem.meterEffects().isEmpty()) {
            String displayName = matchedItem != null ? matchedItem.name() : matchedId;
            return TurnResponse.notice("[" + displayName + " grants passive bonuses while carried and cannot be directly consumed.]");
        }

        int healthDelta = matchedItem.meterEffects().getOrDefault("health", 0);
        int intoxDelta = matchedItem.meterEffects().getOrDefault("intoxication", 0);
        int composureDelta = matchedItem.meterEffects().getOrDefault("composure", 0);
        int gentlemanDelta = matchedItem.meterEffects().getOrDefault("gentleman", 0);

        PlayerState before = player;
        PlayerState after = before.withMetersAdjusted(healthDelta, intoxDelta, composureDelta, gentlemanDelta);
        if (matchedItem.isConsumable()) {
            // Remove only a single stack/copy of the consumed item
            List<String> updatedInventory = new ArrayList<>(after.inventory());
            updatedInventory.remove(matchedId);
            after = after.withInventory(updatedInventory);
        }
        this.player = after;

        List<String> lines = new ArrayList<>();
        lines.add("[Used " + matchedItem.name() + (matchedItem.isConsumable() ? " (consumed)" : "") + "]");
        lines.add(String.format(
                Locale.ROOT,
                "  Health: %d -> %d/%d | Intoxication: %d -> %d/100 (%s) | Composure: %d -> %d/100 | Gentleman: %d%% -> %d%% (%s)",
                before.health(), after.health(), after.maxHealth(),
                before.intoxication(), after.intoxication(), after.intoxicationStateLabel(),
                before.composure(), after.composure(),
                before.gentleman(), after.gentleman(), after.gentlemanTierLabel()
        ));
        return TurnResponse.notices(lines);
    }

    /** Moves the player one step in {@code direction}, advancing the world clock and ticking NPC lives. */
    private TurnResponse handleMove(SpatialGraph.Direction direction) {
        Optional<PlayerState> moved = spatialGraph.movePlayer(player, direction.key());
        if (moved.isEmpty()) {
            RoomNode current = getCurrentRoom();
            return TurnResponse.notice("[No passage leads " + direction.key() + " from " + current.title() + ".]");
        }
        this.player = moved.get();
        this.clock = clock.advanceMinutes(MINUTES_PER_MOVE);
        this.socialAgent.tickWorld(clock, player);
        List<String> lines = new ArrayList<>();
        lines.add("[Moved " + direction.key() + "]");
        lines.addAll(describeCurrentLocation());
        return TurnResponse.notices(lines);
    }

    /**
     * Sends grounded scene, stats, meters, co-located NPC cues, and memory context to the AI Game Master,
     * then advances the world clock and lets {@link SocialAgent} evolve relationships off-load from the GM.
     */
    private TurnResponse handleNarrativeTurn(String playerInput) {
        RoomNode room = getCurrentRoom();
        GmTurnResult result = gameMasterService.processTurn(
                clock.formatted(),
                room.district(),
                room.title(),
                SpatialGraph.coordinateKey(room.x(), room.y(), room.z()),
                room.description(),
                formatExits(room),
                room.containers().isEmpty() ? "none" : String.join(", ", room.containers().keySet()),
                formatItemList(room.floorItemIds()),
                player.stats().formatCompact(),
                player.health(),
                player.maxHealth(),
                player.intoxication() + "/100 (" + player.intoxicationStateLabel()
                        + ", check penalty " + player.intoxicationPenalty() + ")",
                player.composure(),
                player.gentlemanFilterGuidance(),
                player.shillings(),
                formatItemList(player.inventory()),
                formatActiveItemBonuses(player.inventory()),
                companion.name(),
                companion.archetype(),
                companion.disposition(),
                companion.stats().formatCompact(),
                formatItemList(companion.inventory()),
                socialAgent.coLocatedNpcContext(player),
                narrativeMemory.formatForPrompt(),
                playerInput
        );
        narrativeMemory.recordTurn(playerInput, result);
        this.clock = clock.advanceMinutes(MINUTES_PER_TURN);
        this.socialAgent.observePlayerTurn(clock, player, playerInput, result.narration());
        this.socialAgent.tickWorld(clock, player);
        return TurnResponse.narrative(result);
    }

    /** Captures a full immutable save snapshot of the player, companion, map, memory, and hidden NPC state. */
    private GameSavePayload buildSavePayload(SaveType saveType, String slotName) {
        RoomNode room = getCurrentRoom();
        String location = room.district() + " — " + room.title()
                + " (" + SpatialGraph.coordinateKey(room.x(), room.y(), room.z()) + ")";
        SaveMetadata metadata = new SaveMetadata(
                UUID.randomUUID(),
                saveType,
                slotName,
                Instant.now(),
                clock.formatted(),
                location,
                player.health()
        );
        return new GameSavePayload(
                metadata,
                player,
                companion,
                spatialGraph.getWorldMap(),
                narrativeMemory.toSaveSnapshot(),
                socialAgent.getNpcStates(),
                socialAgent.getRelationships()
        );
    }

    /** Restores live engine state in-place from a deserialized save payload. */
    private void applyLoadedPayload(GameSavePayload payload) {
        this.player = payload.player();
        this.companion = payload.companion();
        this.spatialGraph.restore(payload.worldGraph());
        this.narrativeMemory = NarrativeMemory.fromSaveSnapshot(payload.narrativeMemory());
        this.clock = WorldClock.parse(payload.metadata().inGameTime());
        this.socialAgent.restore(payload.npcStates(), payload.relationships());
    }

    private List<String> formatInventoryLines() {
        List<String> lines = new ArrayList<>();
        lines.add(String.format(
                Locale.ROOT,
                "[Player — Health: %d/%d | Intoxication: %d%% | Composure: %d%% | Gentleman: %d%% | Shillings: %ds]",
                player.health(), player.maxHealth(),
                player.intoxication(), player.composure(), player.gentleman(), player.shillings()
        ));
        lines.add("  Bag: " + formatItemList(player.inventory()));
        String bonuses = formatActiveItemBonuses(player.inventory());
        if (!"none".equals(bonuses)) {
            lines.add("  Item Bonuses: " + bonuses);
        }
        lines.add("[" + companion.name() + " (" + companion.archetype() + ")]");
        lines.add("  Kit: " + formatItemList(companion.inventory()));
        return List.copyOf(lines);
    }

    private List<String> formatStatsLines() {
        List<String> lines = new ArrayList<>();
        lines.add("[Player Attributes (D&D 1-20, fixed)]");
        lines.add("  " + player.stats().formatCompact());
        lines.add("[Player Meters]");
        lines.add(String.format(
                Locale.ROOT,
                "  Health: %d/%d | Intoxication: %d/100 (%s, check penalty %d) | Composure: %d/100",
                player.health(), player.maxHealth(),
                player.intoxication(), player.intoxicationStateLabel(), player.intoxicationPenalty(),
                player.composure()
        ));
        lines.add(String.format(
                Locale.ROOT,
                "  Gentleman: %d%% (%s, social mod %s) | Shillings: %ds",
                player.gentleman(), player.gentlemanTierLabel(),
                CharacterStats.formatMod(player.gentlemanModifier()),
                player.shillings()
        ));
        lines.add("  Active Item Bonuses: " + formatActiveItemBonuses(player.inventory()));
        lines.add("[" + companion.name() + " (" + companion.archetype() + ") — Fixed Stats]");
        lines.add("  " + companion.stats().formatCompact()
                + " | Health: " + companion.health() + "/" + companion.maxHealth()
                + " | Gentleman: " + companion.gentleman() + "%");
        return List.copyOf(lines);
    }

    private String formatActiveItemBonuses(List<String> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return "none";
        }
        Set<String> uniqueIds = new LinkedHashSet<>(itemIds);
        List<String> parts = new ArrayList<>();
        for (String id : uniqueIds) {
            itemRepository.findById(id).ifPresent(item -> {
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

    private String formatItemList(List<String> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return "none";
        }
        return itemIds.stream()
                .map(id -> itemRepository.findById(id)
                        .map(item -> item.name() + " (" + item.id() + ")")
                        .orElse(id))
                .collect(Collectors.joining(", "));
    }

    private static String formatExits(RoomNode room) {
        if (room.exits().isEmpty()) {
            return "none";
        }
        return room.exits().entrySet().stream()
                .map(e -> e.getKey() + " -> " + e.getValue())
                .collect(Collectors.joining(", "));
    }

    private static String normalizeKey(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }
}
