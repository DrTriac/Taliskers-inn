package game.engine;

import game.gm.GameMasterService;
import game.gm.NarrativeMemory;
import game.model.CharacterStats;
import game.model.GmTurnResult;
import game.model.PlayerState;
import game.model.RoomNode;
import game.repository.ItemRepository;
import game.save.SaveManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameEngineTest {

    @TempDir
    Path tempDir;

    @Test
    void handlesMetaCommandsAndDirectionMovesWithoutInvokingLlm() {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph spatialGraph = new SpatialGraph(itemRepository);
        spatialGraph.addRoom(new RoomNode(
                "wapping_alley", 0, 1, 0, "London Docks", "Wapping Cobble Alley",
                "Gaslamps hiss through thick yellow fog.", Map.of(), Map.of(), List.of()
        ));

        AtomicInteger llmCalls = new AtomicInteger();
        GameMasterService countingGm = (t, d, rt, c, rd, e, cnt, fi, ps, hp, mhp, intox, comp, gent, sh, inv, ib, cn, ca, cd, cs, ci, npcs, nm, in) -> {
            llmCalls.incrementAndGet();
            return new GmTurnResult("ok", "", List.of(), List.of(), "");
        };

        GameEngine engine = new GameEngine(
                itemRepository, spatialGraph, new SaveManager(tempDir), new NarrativeMemory(),
                GameEngine.defaultPlayer(), GameEngine.defaultCompanion(), countingGm
        );

        GameEngine.TurnResponse statsResp = engine.handleInput("/stats");
        assertNull(statsResp.gmResult());
        String joinedStats = String.join("\n", statsResp.notices());
        assertTrue(joinedStats.contains("STR 10 (+0)"));
        assertTrue(joinedStats.contains("Gentleman: 50%"));
        assertTrue(joinedStats.contains("Arthur"));
        assertTrue(joinedStats.contains("STR 14 (+2)"));

        GameEngine.TurnResponse invResp = engine.handleInput("/inventory");
        assertNull(invResp.gmResult());
        String joinedInv = String.join("\n", invResp.notices());
        assertTrue(joinedInv.contains("Brass Pocket Watch"));
        assertTrue(joinedInv.contains("Arthur"));
        assertTrue(joinedInv.contains("Bull's-Eye Lantern"));

        GameEngine.TurnResponse qsResp = engine.handleInput("/quicksave");
        assertTrue(qsResp.notices().getFirst().contains("quicksave.sav"));
        assertTrue(Files.exists(tempDir.resolve("quicksave.sav")));

        GameEngine.TurnResponse moveResp = engine.handleInput("north");
        assertEquals(1, engine.getPlayer().y());
        assertEquals("1888-11-09 22:20", engine.getClock().formatted());
        assertTrue(String.join("\n", moveResp.notices()).contains("Wapping Cobble Alley"));

        GameEngine.TurnResponse saveResp = engine.handleInput("/save dock_alley");
        assertTrue(saveResp.notices().getFirst().contains("dock_alley.sav"));

        GameEngine.TurnResponse qlResp = engine.handleInput("/quickload");
        assertEquals(0, engine.getPlayer().y());
        assertEquals("1888-11-09 22:15", engine.getClock().formatted());
        assertTrue(String.join("\n", qlResp.notices()).contains("Loaded quicksave.sav"));

        GameEngine.TurnResponse loadResp = engine.handleInput("/load dock_alley");
        assertEquals(1, engine.getPlayer().y());
        assertEquals("1888-11-09 22:20", engine.getClock().formatted());
        assertTrue(String.join("\n", loadResp.notices()).contains("Loaded dock_alley.sav"));

        assertEquals(0, llmCalls.get(), "Meta-commands and movements must not invoke LLM");
    }

    @Test
    void useCommandAppliesConsumableMeterEffectsAndRemovesItem() {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph spatialGraph = new SpatialGraph(itemRepository);
        CharacterStats stats = new CharacterStats(10, 12, 14, 13, 11); // maxHealth = 120
        PlayerState hurtPlayer = new PlayerState(
                85, stats.maxHealth(), 0, 70, 50, stats, 12,
                List.of("carbolic_bandages", "talisker_whisky", "brass_watch"), 0, 0, 0
        );
        GameMasterService noopGm = (t, d, rt, c, rd, e, cnt, fi, ps, hp, mhp, intox, comp, gent, sh, inv, ib, cn, ca, cd, cs, ci, npcs, nm, in) ->
                new GmTurnResult("ok", "", List.of(), List.of(), "");

        GameEngine engine = new GameEngine(
                itemRepository, spatialGraph, new SaveManager(tempDir), new NarrativeMemory(),
                hurtPlayer, GameEngine.defaultCompanion(), noopGm
        );

        // Use bandages -> +25 HP (85 -> 110), +5 composure (70 -> 75), removed from bag
        GameEngine.TurnResponse healResp = engine.handleInput("/use carbolic bandages");
        assertTrue(String.join("\n", healResp.notices()).contains("Carbolic Linen Bandages (consumed)"));
        assertEquals(110, engine.getPlayer().health());
        assertEquals(75, engine.getPlayer().composure());
        assertFalse(engine.getPlayer().inventory().contains("carbolic_bandages"));

        // Drink whisky -> +25 intoxication, +10 composure, -15 gentleman (50% -> 35%)
        GameEngine.TurnResponse drinkResp = engine.handleInput("/use talisker_whisky");
        assertTrue(String.join("\n", drinkResp.notices()).contains("Flask of Talisker Whisky (consumed)"));
        assertEquals(25, engine.getPlayer().intoxication());
        assertEquals(85, engine.getPlayer().composure());
        assertEquals(35, engine.getPlayer().gentleman());
        assertFalse(engine.getPlayer().inventory().contains("talisker_whisky"));

        // Non-consumable item cannot be consumed
        GameEngine.TurnResponse watchResp = engine.handleInput("/use brass_watch");
        assertTrue(String.join("\n", watchResp.notices()).contains("cannot be directly consumed"));
        assertTrue(engine.getPlayer().inventory().contains("brass_watch"));
    }

    @Test
    void forwardsNarrativeActionsStatsAndGentlemanGuidanceToGameMaster() {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph spatialGraph = new SpatialGraph(itemRepository);
        NarrativeMemory memory = new NarrativeMemory();
        AtomicInteger llmCalls = new AtomicInteger();
        AtomicReference<String> capturedGentleman = new AtomicReference<>();

        GameMasterService stubGm = (t, d, rt, c, rd, e, cnt, fi, ps, hp, mhp, intox, comp, gent, sh, inv, ib, cn, ca, cd, cs, ci, npcs, nm, in) -> {
            llmCalls.incrementAndGet();
            assertEquals("1888-11-09 22:15", t);
            assertEquals("London Docks", d);
            assertEquals("Arthur", cn);
            assertTrue(ps.contains("STR 10 (+0)"));
            assertTrue(cs.contains("STR 14 (+2)"));
            assertTrue(npcs.contains("Dock Watchman"));
            assertTrue(cnt.contains("rusted_locker"));
            assertEquals("pry open the rusted locker", in);
            capturedGentleman.set(gent);
            return new GmTurnResult(
                    "Rust flakes away as the locker lid groans open.",
                    "Easy now—mind the hinges don't wake half of Wapping.",
                    List.of("metallic screech", "smell of damp tallow"),
                    List.of("search rusted_locker"),
                    ""
            );
        };

        GameEngine engine = new GameEngine(
                itemRepository, spatialGraph, new SaveManager(tempDir), memory,
                GameEngine.defaultPlayer(), GameEngine.defaultCompanion(), stubGm
        );

        GameEngine.TurnResponse response = engine.handleInput("pry open the rusted locker");
        assertEquals(1, llmCalls.get());
        assertNotNull(response.gmResult());
        assertFalse(response.shouldExit());
        assertEquals("1888-11-09 22:25", engine.getClock().formatted());
        assertTrue(capturedGentleman.get().contains("50%"));
        assertTrue(capturedGentleman.get().contains("slightly adjust"));
        assertEquals("Easy now—mind the hinges don't wake half of Wapping.", response.gmResult().companionDialogue());
        assertEquals(1, memory.size());
    }
}
