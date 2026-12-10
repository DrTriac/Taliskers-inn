package game;

import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import game.engine.CharacterCreator;
import game.engine.GameEngine;
import game.engine.SpatialGraph;
import game.gm.GameMasterService;
import game.gm.GmTools;
import game.gm.NarrativeMemory;
import game.model.CompanionState;
import game.model.GmTurnResult;
import game.model.PlayerState;
import game.repository.ItemRepository;
import game.repository.NpcRegistry;
import game.save.SaveManager;
import game.social.SocialAgent;
import game.world.GeminiWorldProposer;
import game.world.NodeStore;
import game.world.OpenAiWorldProposer;
import game.world.WorldAgent;
import game.world.WorldNode;
import org.jline.reader.EndOfFileException;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.UserInterruptException;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.utils.AttributedStringBuilder;
import org.jline.utils.AttributedStyle;

import java.io.IOException;
import java.io.PrintWriter;
import java.security.SecureRandom;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * CLI entry point for Victorian RPG (London, 1888) powered by JLine 3 and LangChain4j.
 */
public class Main {

    private static final String DEFAULT_OPENAI_MODEL = "gpt-4o-mini";
    private static final String DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite";

    private static final AttributedStyle NARRATION_STYLE =
            AttributedStyle.DEFAULT.foreground(AttributedStyle.WHITE);
    private static final AttributedStyle COMPANION_LABEL_STYLE =
            AttributedStyle.DEFAULT.foreground(AttributedStyle.YELLOW).bold();
    private static final AttributedStyle COMPANION_TEXT_STYLE =
            AttributedStyle.DEFAULT.foreground(AttributedStyle.YELLOW);
    private static final AttributedStyle NOTICE_STYLE =
            AttributedStyle.DEFAULT.foreground(AttributedStyle.CYAN).faint();
    private static final AttributedStyle SUBTLE_STYLE =
            AttributedStyle.DEFAULT.foreground(AttributedStyle.WHITE).faint();

    public static void main(String[] args) throws IOException {
        // 1. Core deterministic engine repositories and state managers
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph spatialGraph = new SpatialGraph(itemRepository);
        SaveManager saveManager = new SaveManager();
        NarrativeMemory narrativeMemory = new NarrativeMemory();
        CompanionState arthur = GameEngine.defaultCompanion();

        // Mutable single-element holder lets GmTools lazily read/update the active engine
        // even though GmTools is constructed before GameEngine (which depends on gmService).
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

        // 2. Game Master service (live LLM if configured, deterministic offline stub otherwise)
        String apiKey = resolveApiKey();
        GameMasterService gmService = buildGameMasterService(apiKey, gmTools);

        // 3. World generation cartography agent & SocialAgent (LLM proposals guarded by validators, or offline mode)
        Function<String, Optional<String>> auxLlmProposer = null;
        try {
            auxLlmProposer = isOpenAiKey() ? new OpenAiWorldProposer() : new GeminiWorldProposer();
        } catch (IllegalStateException ignored) {
            // Offline mode: both agents use deterministic rules/templates
        }

        NodeStore nodeStore = new NodeStore("data/world_nodes.jsonl");
        WorldAgent worldAgent = new WorldAgent(nodeStore, auxLlmProposer);
        SocialAgent socialAgent = new SocialAgent(auxLlmProposer);
        if (auxLlmProposer != null) {
            System.out.println("[WorldAgent & SocialAgent ready — LLM mode ("
                    + (isOpenAiKey() ? "OpenAI" : "Gemini") + ") | nodes: " + worldAgent.nodeCount() + "]");
        } else {
            System.out.println("[WorldAgent & SocialAgent ready — offline deterministic mode | nodes: "
                    + worldAgent.nodeCount() + "]");
        }

        // 4. Startup LLM connectivity check (fail fast on invalid keys or unreachable endpoints)
        if (apiKey != null) {
            String provider = isOpenAiKey() ? "OpenAI" : "Gemini";
            System.out.print("[Checking " + provider + " API connectivity...]");
            try {
                ChatModel healthCheck;
                if (isOpenAiKey()) {
                    String modelName = System.getenv("OPENAI_MODEL");
                    healthCheck = OpenAiChatModel.builder()
                            .apiKey(apiKey)
                            .modelName(modelName != null && !modelName.isBlank() ? modelName.trim() : DEFAULT_OPENAI_MODEL)
                            .build();
                } else {
                    String modelName = System.getenv("GEMINI_MODEL");
                    healthCheck = GoogleAiGeminiChatModel.builder()
                            .apiKey(apiKey)
                            .modelName(modelName != null && !modelName.isBlank() ? modelName.trim() : DEFAULT_GEMINI_MODEL)
                            .build();
                }
                String response = healthCheck.chat("Reply with exactly: OK");
                if (response != null && response.contains("OK")) {
                    System.out.println(" ✓ Connected");
                } else {
                    System.out.println(" ⚠ Unexpected response: " + response);
                }
            } catch (Exception e) {
                System.out.println(" ✗ FAILED");
                System.err.println(provider + " API error: " + e.getMessage());
                System.err.println("Check your API key and model environment variables.");
                System.exit(1);
            }
        }

        // 5. Interactive JLine terminal session, character creation, and opening scene
        try (Terminal terminal = TerminalBuilder.builder().system(true).build()) {
            LineReader reader = LineReaderBuilder.builder().terminal(terminal).build();
            PrintWriter out = terminal.writer();

            printNotice(out, "=== LONDON, NOVEMBER 1888 ===");
            if (apiKey == null) {
                printNotice(out, "[No API key set — running in offline mode. "
                        + "Meta-commands and navigation work; set OPENAI_API_KEY or GEMINI_API_KEY for live GM narration.]");
            }
            printNotice(out, "[Type /help for meta-commands (/stats, /inventory, /use, /quicksave, /quickload, /save, /load, /quit)]");
            out.println();

            // Prompt the player to choose a preset or allocate custom D&D 1-20 attributes
            PlayerState initialPlayer;
            try {
                initialPlayer = CharacterCreator.runCreation(reader::readLine, out);
            } catch (UserInterruptException | EndOfFileException e) {
                initialPlayer = GameEngine.defaultPlayer();
                printNotice(out, "[Defaulting to Average Londoner stats.]");
            }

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

            for (String line : engine.describeCurrentLocation()) {
                printNarration(out, line);
            }
            printCompanion(out, arthur.name(), "Keep your collar turned up. Fog like pea-soup down by Wapping Basin.");
            out.println();
            out.flush();

            runGameLoop(reader, out, engine, worldAgent);
        }
    }

    /**
     * Reads player commands in a loop, delegating meta-commands and directions to {@link GameEngine}
     * and rendering GM narration and travel intents.
     */
    private static void runGameLoop(LineReader reader, PrintWriter out, GameEngine engine, WorldAgent worldAgent) {
        while (true) {
            String input;
            try {
                input = reader.readLine("1888> ");
            } catch (UserInterruptException | EndOfFileException e) {
                printNotice(out, "[Session closed.]");
                out.flush();
                break;
            }

            GameEngine.TurnResponse response;
            try {
                response = engine.handleInput(input);
            } catch (RuntimeException e) {
                printNotice(out, "[Game Master error: " + e.getMessage() + "]");
                out.flush();
                continue;
            }
            for (String notice : response.notices()) {
                printNotice(out, notice);
            }

            if (response.gmResult() != null) {
                renderGmResult(out, engine.getCompanion().name(), response.gmResult());

                // Natural-language travel intent from the GM (e.g. "let's go to Whitechapel")
                if (response.gmResult().hasTravelIntent()) {
                    handleTravelIntent(response.gmResult().travelIntent(), out, engine, worldAgent);
                }
            }

            out.flush();
            if (response.shouldExit()) {
                break;
            }
        }
    }

    /** Prints objective GM narration followed by optional companion dialogue. */
    private static void renderGmResult(PrintWriter out, String companionName, GmTurnResult result) {
        if (!result.narration().isBlank()) {
            printNarration(out, result.narration());
        }
        if (!result.companionDialogue().isBlank()) {
            printCompanion(out, companionName, result.companionDialogue());
        }
        out.println();
    }

    private static void printNarration(PrintWriter out, String text) {
        out.println(new AttributedStringBuilder().style(NARRATION_STYLE).append(text).toAnsi());
    }

    private static void printCompanion(PrintWriter out, String name, String speech) {
        String formatted = new AttributedStringBuilder()
                .style(COMPANION_LABEL_STYLE).append("[").append(name).append("]: ")
                .style(COMPANION_TEXT_STYLE).append("\"").append(speech).append("\"")
                .toAnsi();
        out.println(formatted);
    }

    private static void printNotice(PrintWriter out, String text) {
        out.println(new AttributedStringBuilder().style(NOTICE_STYLE).append(text).toAnsi());
    }

    private static void printSubtle(PrintWriter out, String text) {
        out.println(new AttributedStringBuilder().style(SUBTLE_STYLE).append(text).toAnsi());
    }

    /** Resolves an LLM API key from environment variables, preferring OpenAI then Gemini. */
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

    /** Returns true if the resolved API key is for OpenAI. */
    private static boolean isOpenAiKey() {
        String key = System.getenv("OPENAI_API_KEY");
        return key != null && !key.isBlank();
    }

    /** Builds either a live LangChain4j Game Master or a deterministic offline fallback stub. */
    private static GameMasterService buildGameMasterService(String apiKey, GmTools gmTools) {
        if (apiKey != null) {
            ChatModel chatModel;
            if (isOpenAiKey()) {
                String modelName = System.getenv("OPENAI_MODEL");
                if (modelName == null || modelName.isBlank()) {
                    modelName = DEFAULT_OPENAI_MODEL;
                }
                chatModel = OpenAiChatModel.builder()
                        .apiKey(apiKey)
                        .modelName(modelName.trim())
                        .temperature(0.4)
                        .build();
            } else {
                String modelName = System.getenv("GEMINI_MODEL");
                if (modelName == null || modelName.isBlank()) {
                    modelName = DEFAULT_GEMINI_MODEL;
                }
                chatModel = GoogleAiGeminiChatModel.builder()
                        .apiKey(apiKey)
                        .modelName(modelName.trim())
                        .temperature(0.4)
                        .supportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA)
                        .build();
            }
            return GameMasterService.create(chatModel, gmTools);
        }

        // Offline mode: keeps meta-commands and movement usable without any API key
        return (inGameTime, district, roomTitle, coordinates, roomDescription, exits, containers, floorItems,
                playerStats, playerHealth, playerMaxHealth, playerIntoxication, playerComposure,
                playerGentleman, playerShillings, playerInventory, playerItemBonuses,
                companionName, companionArchetype, companionDisposition, companionStats,
                companionInventory, coLocatedNpcs, narrativeMemory, playerInput) -> new GmTurnResult(
                "No API key is configured, so the AI Referee cannot improvise '" + playerInput
                        + "'. You remain in " + roomTitle + " (" + district + ").",
                "Set OPENAI_API_KEY or GEMINI_API_KEY in your environment if you want me to weigh in, guv.",
                List.of("damp brickwork", "lantern hiss"),
                List.of("/stats", "/inventory", "/quicksave", "/help"),
                ""
        );
    }

    /* --------------------------------------------------------------- Travel intent from natural language */

    /**
     * Resolves a travel destination named by the Game Master after detecting natural-language
     * intent (e.g. "let's go to Whitechapel"). Visited places can be teleported to;
     * discovered places are approached street-by-street; unknown places require hearing
     * about them first.
     */
    private static void handleTravelIntent(
            String destination, PrintWriter out, GameEngine engine, WorldAgent worldAgent) {

        if (destination == null || destination.isBlank()) {
            return;
        }

        Optional<WorldAgent.TravelResult> result = worldAgent.travelTo(destination, engine.getPlayer());
        if (result.isEmpty()) {
            printNotice(out, "[You can't find a way to '" + destination + "' just yet.]");
            return;
        }

        WorldAgent.TravelResult travel = result.get();
        WorldNode node = travel.arrivedAt();

        // Register the destination in the spatial graph and move the player onto it
        worldAgent.toRoomNode(node.id()).ifPresent(engine.getSpatialGraph()::addRoom);
        engine.teleportPlayer(node.x(), node.y(), node.z());

        if (travel.teleported()) {
            printNarration(out, "[You make your way back to " + node.name() + ".]");
        } else if (travel.newlyGenerated()) {
            printNarration(out, "[You set off through the fog and arrive at " + node.name() + ".]");
        } else {
            printNarration(out, "[You travel to " + node.name() + ".]");
        }
        for (String line : engine.describeCurrentLocation()) {
            printNarration(out, line);
        }
    }

}