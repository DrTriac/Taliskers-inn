package game.save;

import game.engine.SpatialGraph;
import game.model.CompanionState;
import game.model.NarrativeMemory;
import game.model.PlayerState;
import game.repository.ItemRepository;
import game.social.SocialAgent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SaveManagerTest {

    @TempDir
    Path tempDir;

    @Test
    void quickSaveGzipRoundTripYieldsIdenticalPayload() throws Exception {
        ItemRepository itemRepository = new ItemRepository();
        SpatialGraph graph = new SpatialGraph(itemRepository);
        SaveManager saveManager = new SaveManager(tempDir);

        GameSavePayload original = samplePayload(
                SaveType.QUICKSAVE,
                "quicksave",
                graph
        );

        Path savedPath = saveManager.quickSave(original);
        assertEquals(tempDir.resolve("quicksave.sav"), savedPath);
        assertTrue(Files.exists(savedPath));

        // Verify the file on disk is actually GZIP-compressed
        byte[] header = new byte[2];
        try (InputStream raw = Files.newInputStream(savedPath)) {
            assertEquals(2, raw.read(header));
        }
        assertEquals((byte) 0x1f, header[0]);
        assertEquals((byte) 0x8b, header[1]);
        try (GZIPInputStream gzip = new GZIPInputStream(Files.newInputStream(savedPath))) {
            assertTrue(gzip.readAllBytes().length > 0);
        }

        GameSavePayload loaded = saveManager.loadQuickSave();
        assertEquals(original, loaded);
    }

    @Test
    void autoSaveRotatesBetweenThreeSlotsAndManualSaveWritesNamedFile() {
        SpatialGraph graph = new SpatialGraph(new ItemRepository());
        SaveManager saveManager = new SaveManager(tempDir);

        Path slot1 = saveManager.autoSave(samplePayload(SaveType.AUTOSAVE, "autosave_1", graph));
        Path slot2 = saveManager.autoSave(samplePayload(SaveType.AUTOSAVE, "autosave_2", graph));
        Path slot3 = saveManager.autoSave(samplePayload(SaveType.AUTOSAVE, "autosave_3", graph));
        Path slot4 = saveManager.autoSave(samplePayload(SaveType.AUTOSAVE, "autosave_1", graph));

        assertEquals("autosave_1.sav", slot1.getFileName().toString());
        assertEquals("autosave_2.sav", slot2.getFileName().toString());
        assertEquals("autosave_3.sav", slot3.getFileName().toString());
        assertEquals("autosave_1.sav", slot4.getFileName().toString());

        GameSavePayload manualPayload = samplePayload(SaveType.MANUAL, "Wapping Arrival", graph);
        Path manualPath = saveManager.manualSave("Wapping Arrival", manualPayload);
        assertEquals("Wapping_Arrival.sav", manualPath.getFileName().toString());
        assertEquals(manualPayload, saveManager.load(manualPath));

        assertThrows(IllegalArgumentException.class, () -> saveManager.manualSave("../evil", manualPayload));
    }

    private static GameSavePayload samplePayload(SaveType type, String slotName, SpatialGraph graph) {
        SaveMetadata metadata = new SaveMetadata(
                UUID.fromString("123e4567-e89b-12d3-a456-426614174000"),
                type,
                slotName,
                Instant.parse("2026-11-26T18:30:00.123456Z"),
                "1888-11-09 22:15",
                "London Docks — Damp Warehouse, Wapping Basin (0, 0, 0)",
                92
        );
        PlayerState player = new PlayerState(
                92,
                18,
                List.of("brass_watch", "pocket_derringer"),
                0, 0, 0
        );
        CompanionState companion = new CompanionState(
                "Inspector Thorne",
                "Scotland Yard Detective",
                "cautious",
                List.of("bulls_eye_lantern", "bobbies_truncheon")
        );
        NarrativeMemory memory = new NarrativeMemory(
                "Arrived at Wapping Basin under thick river fog after receiving a ciphered telegram.",
                List.of("Turn 1: Examined the timber doors and spotted the rusted locker."),
                List.of("Telegram signed with initial 'M'")
        );
        SocialAgent socialAgent = new SocialAgent();
        return new GameSavePayload(
                metadata,
                player,
                companion,
                graph.getWorldMap(),
                memory,
                socialAgent.getNpcStates(),
                socialAgent.getRelationships()
        );
    }
}
