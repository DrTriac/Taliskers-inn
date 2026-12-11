package game.ui;

import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import game.engine.GameEngine;
import game.engine.SpatialGraph;
import game.gm.GameMasterService;
import game.gm.GmTools;
import game.gm.NarrativeMemory;
import game.model.CharacterStats;
import game.model.CompanionState;
import game.model.GmTurnResult;
import game.model.Item;
import game.model.NpcState;
import game.model.PlayerState;
import game.model.RoomNode;
import game.model.WorldClock;
import game.repository.ItemRepository;
import game.repository.NpcRegistry;
import game.save.SaveManager;
import game.save.SaveMetadata;
import game.social.SocialAgent;
import game.world.GeminiWorldProposer;
import game.world.NodeStore;
import game.world.OpenAiWorldProposer;
import game.world.WorldAgent;
import game.world.WorldNode;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * UI-agnostic session controller bridging {@link GameEngine}, {@link WorldAgent},
 * {@link SaveManager}, and {@link SocialAgent} for the JavaFX desktop UI and headless tests.
 */
public class GameSessionController {

    private static final String DEFAULT_OPENAI_MODEL = "gpt-4o-mini";
    private static final String DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite";

    public enum EntryKind {
        SYSTEM,
        COMMAND,
        NARRATION,
        COMPANION,
        SUCCESS,
        ERROR
    }

    /** Single styled entry rendered inside the JavaFX terminal log. */
    public record TerminalEntry(EntryKind kind, String speaker, String text) {
        public static TerminalEntry system(String text) {
            return new TerminalEntry(EntryKind.SYSTEM, "", text);
        }

        public static TerminalEntry command(String text) {
            return new TerminalEntry(EntryKind.COMMAND, "", "> " + text);
        }

        public static TerminalEntry narration(String text) {
            return new TerminalEntry(EntryKind.NARRATION, "", text);
        }

        public static TerminalEntry companion(String speaker, String text) {
            return new TerminalEntry(EntryKind.COMPANION, speaker, text);
        }

        public static TerminalEntry success(String text) {
            return new TerminalEntry(EntryKind.SUCCESS, "", text);
        }

        public static TerminalEntry error(String text) {
            return new TerminalEntry(EntryKind.ERROR, "", text);
        }
    }

    /** Outcome of executing one user command or action in the session. */
    public record TurnOutcome(List<TerminalEntry> entries, boolean shouldExit) {
        public TurnOutcome {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }
    }

    /** Read-only inventory projection for the JavaFX Investigator's Satchel drawer. */
    public record InventoryEntry(
            String id,
            String name,
            String description,
            String bonusSummary,
            boolean consumable
    ) {
    }

    /** Read-only map node projection for the JavaFX London Cartography drawer. */
    public record MapLocationEntry(
            String id,
            String title,
            String district,
            int x,
            int y,
            int z,
            boolean visited,
            boolean current
    ) {
        public String coordinateText() {
            return x + ":" + y + ":" + z;
        }
    }

    private final ItemRepository itemRepository;
    private final SaveManager saveManager;
    private final WorldAgent worldAgent;
    private final GameEngine engine;
    private final String llmStatusLabel;

    public GameSessionController(
            ItemRepository itemRepository,
            SaveManager saveManager,
            WorldAgent worldAgent,
            GameEngine engine,
            String llmStatusLabel
    ) {
        this.itemRepository = Objects.requireNonNull(itemRepository, "itemRepository must not be null");
        this.saveManager = Objects.requireNonNull(saveManager, "saveManager must not be null");
        this.worldAgent = Objects.requireNonNull(worldAgent, "worldAgent must not be null");
        this.engine = Objects.requireNonNull(engine, "engine must not be null");
        this.llmStatusLabel = llmStatusLabel == null ? "Offline Mode" : llmStatusLabel;
    }

    /**
     * Creates a full game session initialized with the player's chosen starting {@link CharacterStats}
     * and auto-detected LLM environment settings (falling back cleanly to offline mode).
     */
    public static GameSessionController createDefault(CharacterStats startingStats) throws IOException {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph spatialGraph = new SpatialGraph(itemRepository);
        SaveManager saveManager = new SaveManager();
        NarrativeMemory narrativeMemory = new NarrativeMemory();
        PlayerState initialPlayer = GameEngine.defaultPlayer(startingStats);
        CompanionState arthur = GameEngine.defaultCompanion();

        final GameEngine[] engineRef = new GameEngine[1];
        GmTools gmTools = new GmTools(
                spatialGraph,
                itemRepository,
                () -> engineRef[0].getPlayer(),
                updated -> engineRef[0].updatePlayer(updated),
                () -> engineRef[0].getCompanion(),
                new NpcRegistry(),
                () -> engineRef[0].getSocialAgent(),
                new SecureRandom()
        );

        String apiKey = resolveApiKey();
        String statusLabel;
        GameMasterService gmService;
        Function<String, Optional<String>> auxProposer = null;

        if (apiKey != null) {
            boolean openAi = isOpenAiKey();
            ChatModel chatModel;
            if (openAi) {
                String modelName = Optional.ofNullable(System.getenv("OPENAI_MODEL"))
                        .filter(s -> !s.isBlank()).map(String::trim).orElse(DEFAULT_OPENAI_MODEL);
                chatModel = OpenAiChatModel.builder()
                        .apiKey(apiKey)
                        .modelName(modelName)
                        .temperature(0.4)
                        .build();
                statusLabel = "Live GM (" + modelName + ")";
            } else {
                String modelName = Optional.ofNullable(System.getenv("GEMINI_MODEL"))
                        .filter(s -> !s.isBlank()).map(String::trim).orElse(DEFAULT_GEMINI_MODEL);
                chatModel = GoogleAiGeminiChatModel.builder()
                        .apiKey(apiKey)
                        .modelName(modelName)
                        .temperature(0.4)
                        .supportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA)
                        .build();
                statusLabel = "Live GM (" + modelName + ")";
            }
            gmService = GameMasterService.create(chatModel, gmTools);
            try {
                auxProposer = openAi ? new OpenAiWorldProposer() : new GeminiWorldProposer();
            } catch (IllegalStateException ignored) {
                // Fall back to deterministic mode for WorldAgent/SocialAgent
            }
        } else {
            statusLabel = "Offline Mode";
            gmService = offlineFallbackGm();
        }

        WorldAgent worldAgent = new WorldAgent(new NodeStore("data/world_nodes.jsonl"), auxProposer);
        SocialAgent socialAgent = new SocialAgent(auxProposer);

        GameEngine engine = new GameEngine(
                itemRepository,
                spatialGraph,
                saveManager,
                narrativeMemory,
                initialPlayer,
                arthur,
                gmService,
                socialAgent
        );
        engineRef[0] = engine;

        return new GameSessionController(itemRepository, saveManager, worldAgent, engine, statusLabel);
    }

    /** Returns opening banner, starting location lines, and Arthur's greeting. */
    public List<TerminalEntry> buildOpeningEntries() {
        List<TerminalEntry> entries = new ArrayList<>();
        entries.add(TerminalEntry.system("=== LONDON, NOVEMBER 1888 === (" + llmStatusLabel + ")"));
        entries.add(TerminalEntry.system("[Move exclusively via terminal commands: north, south, east, west, up, down, /travel <place>. Type /help for options.]"));
        for (String line : engine.describeCurrentLocation()) {
            entries.add(TerminalEntry.narration(line));
        }
        entries.add(TerminalEntry.companion(
                engine.getCompanion().name(),
                "Keep your collar turned up. Fog like pea-soup down by Wapping Basin."
        ));
        return List.copyOf(entries);
    }

    /**
     * Processes one terminal command, direction, or free-form narrative action and returns
     * styled terminal entries ready to append to the log.
     */
    public TurnOutcome submitInput(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) {
            return new TurnOutcome(List.of(), false);
        }
        String trimmed = rawInput.trim();
        List<TerminalEntry> entries = new ArrayList<>();
        entries.add(TerminalEntry.command(trimmed));

        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("/travel ") || lower.startsWith("/teleport ")) {
            String destination = trimmed.split("\\s+", 2)[1].trim();
            entries.addAll(handleExplicitTravel(destination));
            return new TurnOutcome(entries, false);
        }
        if (lower.equals("/world")) {
            long visited = worldAgent.allNodes().stream().filter(WorldNode::visited).count();
            long discovered = worldAgent.allNodes().stream().filter(WorldNode::discovered).count();
            entries.add(TerminalEntry.system(String.format(
                    Locale.ROOT,
                    "[World Cartography — Total nodes: %d | Visited: %d | Discovered: %d]",
                    worldAgent.nodeCount(), visited, discovered
            )));
            return new TurnOutcome(entries, false);
        }
        if (lower.equals("/whereami")) {
            RoomNode room = engine.getCurrentRoom();
            entries.add(TerminalEntry.system(String.format(
                    Locale.ROOT,
                    "[Location: %s — %s (%s) | Time: %s]",
                    room.title(), room.district(),
                    SpatialGraph.coordinateKey(room.x(), room.y(), room.z()),
                    engine.getClock().formatted()
            )));
            return new TurnOutcome(entries, false);
        }

        GameEngine.TurnResponse response;
        try {
            response = engine.handleInput(trimmed);
        } catch (RuntimeException e) {
            entries.add(TerminalEntry.error("[Game Master error: " + e.getMessage() + "]"));
            return new TurnOutcome(entries, false);
        }

        for (String notice : response.notices()) {
            EntryKind kind = notice.contains("Saved") || notice.contains("Used ") || notice.contains("Loaded")
                    ? EntryKind.SUCCESS
                    : (notice.contains("failed") || notice.contains("Unknown command") ? EntryKind.ERROR : EntryKind.SYSTEM);
            entries.add(new TerminalEntry(kind, "", notice));
        }

        if (response.gmResult() != null) {
            GmTurnResult gm = response.gmResult();
            if (!gm.narration().isBlank()) {
                entries.add(TerminalEntry.narration(gm.narration()));
            }
            if (!gm.companionDialogue().isBlank()) {
                entries.add(TerminalEntry.companion(engine.getCompanion().name(), gm.companionDialogue()));
            }
            if (gm.hasTravelIntent()) {
                entries.addAll(handleExplicitTravel(gm.travelIntent()));
            }
        }

        return new TurnOutcome(entries, response.shouldExit());
    }

    private List<TerminalEntry> handleExplicitTravel(String destination) {
        List<TerminalEntry> entries = new ArrayList<>();
        if (destination == null || destination.isBlank()) {
            entries.add(TerminalEntry.system("[Usage: /travel <place>]"));
            return entries;
        }
        Optional<WorldAgent.TravelResult> result = worldAgent.travelTo(destination, engine.getPlayer());
        if (result.isEmpty()) {
            entries.add(TerminalEntry.system("[You cannot find a way to '" + destination + "' just yet.]"));
            return entries;
        }
        WorldAgent.TravelResult travel = result.get();
        WorldNode node = travel.arrivedAt();
        worldAgent.toRoomNode(node.id()).ifPresent(engine.getSpatialGraph()::addRoom);
        engine.teleportPlayer(node.x(), node.y(), node.z());

        if (travel.teleported()) {
            entries.add(TerminalEntry.success("[You make your way back to " + node.name() + ".]"));
        } else if (travel.newlyGenerated()) {
            entries.add(TerminalEntry.success("[You set off through the fog and arrive at " + node.name() + ".]"));
        } else {
            entries.add(TerminalEntry.success("[You travel to " + node.name() + ".]"));
        }
        for (String line : engine.describeCurrentLocation()) {
            entries.add(TerminalEntry.narration(line));
        }
        return entries;
    }

    public TurnOutcome useItem(String itemId) {
        return submitInput("/use " + itemId);
    }

    public TurnOutcome quickSave() {
        return submitInput("/quicksave");
    }

    public TurnOutcome quickLoad() {
        return submitInput("/quickload");
    }

    public TurnOutcome manualSave(String slotName) {
        return submitInput("/save " + slotName);
    }

    public TurnOutcome manualLoad(String slotName) {
        return submitInput("/load " + slotName);
    }

    public List<SaveMetadata> listSavedGames() {
        return saveManager.listSaves();
    }

    public PlayerState getPlayer() {
        return engine.getPlayer();
    }

    public CompanionState getCompanion() {
        return engine.getCompanion();
    }

    public RoomNode getCurrentRoom() {
        return engine.getCurrentRoom();
    }

    public WorldClock getClock() {
        return engine.getClock();
    }

    public String getLlmStatusLabel() {
        return llmStatusLabel;
    }

    /**
     * Returns names of co-located NPCs (companion first, then any NPCs at player coordinates).
     * Never exposes hidden relationship scores.
     */
    public List<String> getCoLocatedNpcNames() {
        PlayerState player = engine.getPlayer();
        List<String> names = new ArrayList<>();
        names.add(engine.getCompanion().name());
        for (NpcState npc : engine.getSocialAgent().getNpcStates().values()) {
            if ("arthur".equalsIgnoreCase(npc.id())) {
                continue;
            }
            if (npc.isAt(player.x(), player.y(), player.z())) {
                names.add(npc.name());
            }
        }
        return List.copyOf(names);
    }

    /** Returns player's carried items enriched with descriptions and passive/consumable details. */
    public List<InventoryEntry> getPlayerInventoryItems() {
        List<InventoryEntry> entries = new ArrayList<>();
        for (String id : engine.getPlayer().inventory()) {
            Optional<Item> itemOpt = itemRepository.findById(id);
            if (itemOpt.isPresent()) {
                Item item = itemOpt.get();
                entries.add(new InventoryEntry(
                        item.id(),
                        item.name(),
                        item.description(),
                        formatItemBonusSummary(item),
                        item.isConsumable()
                ));
            } else {
                entries.add(new InventoryEntry(id, id, "Unregistered item.", "No modifiers", false));
            }
        }
        return List.copyOf(entries);
    }

    /** Returns display names for the companion's carried gear. */
    public List<String> getCompanionKitNames() {
        return engine.getCompanion().inventory().stream()
                .map(id -> itemRepository.findById(id).map(Item::name).orElse(id))
                .toList();
    }

    /**
     * Builds a read-only snapshot of known standable places (SpatialGraph rooms + WorldAgent
     * standable nodes) for the Map drawer.
     */
    public List<MapLocationEntry> getKnownMapLocations() {
        PlayerState player = engine.getPlayer();
        Map<String, MapLocationEntry> byCoord = new LinkedHashMap<>();

        for (RoomNode room : engine.getSpatialGraph().getWorldMap().values()) {
            String key = SpatialGraph.coordinateKey(room.x(), room.y(), room.z());
            boolean isCurrent = room.x() == player.x() && room.y() == player.y() && room.z() == player.z();
            byCoord.put(key, new MapLocationEntry(
                    room.id(), room.title(), room.district(),
                    room.x(), room.y(), room.z(), true, isCurrent
            ));
        }

        for (WorldNode node : worldAgent.allNodes()) {
            if (!node.isRoom() && !node.isStreet()) {
                continue;
            }
            if (!node.discovered() && !node.visited()) {
                continue;
            }
            String key = SpatialGraph.coordinateKey(node.x(), node.y(), node.z());
            boolean isCurrent = node.x() == player.x() && node.y() == player.y() && node.z() == player.z();
            byCoord.putIfAbsent(key, new MapLocationEntry(
                    node.id(), node.name(), node.district(),
                    node.x(), node.y(), node.z(), node.visited(), isCurrent
            ));
        }
        return List.copyOf(byCoord.values());
    }

    private static String formatItemBonusSummary(Item item) {
        List<String> parts = new ArrayList<>();
        if (!item.statBonuses().isEmpty()) {
            parts.add(item.statBonuses().entrySet().stream()
                    .map(e -> e.getKey() + " " + CharacterStats.formatMod(e.getValue()))
                    .collect(Collectors.joining(", ")));
        }
        if (!item.meterEffects().isEmpty()) {
            parts.add("Use: " + item.meterEffects().entrySet().stream()
                    .map(e -> e.getKey() + " " + CharacterStats.formatMod(e.getValue()))
                    .collect(Collectors.joining(", ")));
        }
        return parts.isEmpty() ? "No stat modifiers" : String.join(" · ", parts);
    }

    private static String resolveApiKey() {
        String key = System.getenv("OPENAI_API_KEY");
        if (key != null && !key.isBlank()) {
            return key.trim();
        }
        key = System.getenv("GEMINI_API_KEY");
        if (key != null && !key.isBlank()) {
            return key.trim();
        }
        key = System.getenv("GOOGLE_AI_GEMINI_API_KEY");
        return (key == null || key.isBlank()) ? null : key.trim();
    }

    private static boolean isOpenAiKey() {
        String key = System.getenv("OPENAI_API_KEY");
        return key != null && !key.isBlank();
    }

    private static GameMasterService offlineFallbackGm() {
        return (inGameTime, district, roomTitle, coordinates, roomDescription, exits, containers, floorItems,
                playerStats, playerHealth, playerMaxHealth, playerIntoxication, playerComposure,
                playerGentleman, playerShillings, playerInventory, playerItemBonuses,
                companionName, companionArchetype, companionDisposition, companionStats,
                companionInventory, coLocatedNpcs, narrativeMemory, playerInput) -> new GmTurnResult(
                "No API key is configured, so the AI Referee cannot improvise '" + playerInput
                        + "'. You remain in " + roomTitle + " (" + district + ").",
                "Set OPENAI_API_KEY or GEMINI_API_KEY in your environment if you want me to weigh in, guv.",
                List.of(),
                List.of(),
                ""
        );
    }
}
