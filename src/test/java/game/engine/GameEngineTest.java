package game.engine;

import game.gm.GameMasterService;
import game.gm.NarrativeMemory;
import game.model.GmTurnResult;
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
        GameMasterService countingGm = (d, rt, c, rd, e, cnt, fi, hp, sh, inv, cn, ca, cd, ci, nm, in) -> {
            llmCalls.incrementAndGet();
            return new GmTurnResult("ok", "", List.of(), List.of(), "");
        };

        GameEngine engine = new GameEngine(
                itemRepository, spatialGraph, new SaveManager(tempDir), new NarrativeMemory(),
                GameEngine.defaultPlayer(), GameEngine.defaultCompanion(), countingGm
        );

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
        assertTrue(String.join("\n", moveResp.notices()).contains("Wapping Cobble Alley"));

        GameEngine.TurnResponse saveResp = engine.handleInput("/save dock_alley");
        assertTrue(saveResp.notices().getFirst().contains("dock_alley.sav"));

        GameEngine.TurnResponse qlResp = engine.handleInput("/quickload");
        assertEquals(0, engine.getPlayer().y());
        assertTrue(String.join("\n", qlResp.notices()).contains("Loaded quicksave.sav"));

        GameEngine.TurnResponse loadResp = engine.handleInput("/load dock_alley");
        assertEquals(1, engine.getPlayer().y());
        assertTrue(String.join("\n", loadResp.notices()).contains("Loaded dock_alley.sav"));

        assertEquals(0, llmCalls.get(), "Meta-commands and movements must not invoke LLM");
    }

    @Test
    void forwardsNarrativeActionsToGameMasterAndRecordsMemory() {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph spatialGraph = new SpatialGraph(itemRepository);
        NarrativeMemory memory = new NarrativeMemory();
        AtomicInteger llmCalls = new AtomicInteger();

        GameMasterService stubGm = (d, rt, c, rd, e, cnt, fi, hp, sh, inv, cn, ca, cd, ci, nm, in) -> {
            llmCalls.incrementAndGet();
            assertEquals("London Docks", d);
            assertEquals("Arthur", cn);
            assertTrue(cnt.contains("rusted_locker"));
            assertEquals("pry open the rusted locker", in);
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
        assertEquals("Easy now—mind the hinges don't wake half of Wapping.", response.gmResult().companionDialogue());
        assertEquals(1, memory.size());
    }
}
