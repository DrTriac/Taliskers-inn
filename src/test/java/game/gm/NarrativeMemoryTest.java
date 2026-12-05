package game.gm;

import game.model.GmTurnResult;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NarrativeMemoryTest {

    @Test
    void retainsOnlyLastSixTurnsInRollingWindow() {
        NarrativeMemory memory = new NarrativeMemory();
        assertEquals(6, memory.getMaxTurns());

        for (int i = 1; i <= 8; i++) {
            GmTurnResult result = new GmTurnResult(
                    "Narration " + i,
                    "Dialogue " + i,
                    List.of("cue"),
                    List.of("action"),
                    ""
            );
            memory.recordTurn("Input " + i, result);
        }

        assertEquals(6, memory.size());
        List<NarrativeMemory.TurnEntry> turns = memory.getRecentTurns();
        assertEquals(3, turns.getFirst().turnNumber());
        assertEquals("Input 3", turns.getFirst().playerInput());
        assertEquals(8, turns.getLast().turnNumber());
        assertEquals("Input 8", turns.getLast().playerInput());

        String promptBlock = memory.formatForPrompt();
        assertFalse(promptBlock.contains("Input 1"));
        assertFalse(promptBlock.contains("Input 2"));
        assertTrue(promptBlock.contains("Input 3"));
        assertTrue(promptBlock.contains("Dialogue 8"));
    }

    @Test
    void bridgesCleanlyToAndFromSaveSnapshot() {
        NarrativeMemory memory = new NarrativeMemory();
        memory.setRollingSummary("Entered Wapping Basin at dusk.");
        memory.addClue("Crates stamped with a red crescent");
        memory.recordTurn("look around", "Damp brick walls sweat beneath gaslight.", "Stay sharp.");

        game.model.NarrativeMemory snapshot = memory.toSaveSnapshot();
        assertEquals("Entered Wapping Basin at dusk.", snapshot.rollingSummary());
        assertEquals(1, snapshot.recentTurns().size());
        assertEquals(List.of("Crates stamped with a red crescent"), snapshot.discoveredClues());

        NarrativeMemory restored = NarrativeMemory.fromSaveSnapshot(snapshot);
        assertEquals("Entered Wapping Basin at dusk.", restored.getRollingSummary());
        assertEquals(1, restored.size());
        assertEquals(List.of("Crates stamped with a red crescent"), restored.getDiscoveredClues());
    }
}
