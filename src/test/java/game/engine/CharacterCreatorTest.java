package game.engine;

import game.model.CharacterArchetype;
import game.model.PlayerState;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CharacterCreatorTest {

    @Test
    void blankChoiceDefaultsToAverageLondoner() {
        StringWriter buffer = new StringWriter();
        Queue<String> inputs = new ArrayDeque<>(List.of(""));

        PlayerState player = CharacterCreator.runCreation(prompt -> inputs.poll(), new PrintWriter(buffer));

        assertEquals(CharacterArchetype.AVERAGE_LONDONER.stats(), player.stats());
        assertEquals(100, player.maxHealth());
        assertEquals(50, player.gentleman());
        assertEquals(0, player.intoxication());
        assertEquals(100, player.composure());
    }

    @Test
    void archetypeSelectionAppliesPresetAndDerivedMaxHealth() {
        StringWriter buffer = new StringWriter();
        Queue<String> inputs = new ArrayDeque<>(List.of("3")); // Former Constable (CON 14 -> 120 HP)

        PlayerState player = CharacterCreator.runCreation(prompt -> inputs.poll(), new PrintWriter(buffer));

        assertEquals(CharacterArchetype.FORMER_CONSTABLE.stats(), player.stats());
        assertEquals(14, player.stats().strength());
        assertEquals(120, player.maxHealth());
        assertEquals(120, player.health());
    }

    @Test
    void customPointBuyAllocatesSixtyPointsAcrossFiveStats() {
        StringWriter buffer = new StringWriter();
        // Option 6 = Custom, then STR=14, DEX=12, CON=12, WIS=12 -> INT=10 (total 60)
        Queue<String> inputs = new ArrayDeque<>(List.of("6", "14", "12", "12", "12"));

        PlayerState player = CharacterCreator.runCreation(prompt -> inputs.poll(), new PrintWriter(buffer));

        assertEquals(14, player.stats().strength());
        assertEquals(12, player.stats().dexterity());
        assertEquals(12, player.stats().constitution());
        assertEquals(12, player.stats().wisdom());
        assertEquals(10, player.stats().intelligence());
        assertEquals(110, player.maxHealth());
    }
}
