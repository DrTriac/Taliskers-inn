package game.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CharacterStatsTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void enforcesDndScaleAndComputesStandardModifiers() {
        CharacterStats stats = new CharacterStats(16, 15, 14, 9, 8);

        assertEquals(3, stats.modifier(CharacterStats.Stat.STRENGTH));
        assertEquals(2, stats.modifier(CharacterStats.Stat.DEXTERITY));
        assertEquals(2, stats.modifier(CharacterStats.Stat.CONSTITUTION));
        assertEquals(-1, stats.modifier(CharacterStats.Stat.WISDOM));
        assertEquals(-1, stats.modifier(CharacterStats.Stat.INTELLIGENCE));
        assertEquals(120, stats.maxHealth());

        assertEquals(2, stats.modifierFor("lockpicking").orElseThrow());
        assertEquals(-1, stats.modifierFor("perception").orElseThrow());
        assertEquals(-1, stats.modifierFor("medicine").orElseThrow());

        assertThrows(IllegalArgumentException.class, () -> new CharacterStats(0, 10, 10, 10, 10));
        assertThrows(IllegalArgumentException.class, () -> new CharacterStats(10, 21, 10, 10, 10));
    }

    @Test
    void intoxicationAutomaticallyReducesGentlemanAndUpdatesFilterGuidance() {
        PlayerState player = PlayerState.withStartingStats(
                CharacterStats.DEFAULT_AVERAGE, 12, List.of(), 0, 0, 0
        );
        assertEquals(50, player.gentleman());
        assertEquals(0, player.gentlemanModifier());
        assertTrue(player.gentlemanFilterGuidance().contains("slightly adjust"));

        PlayerState highSociety = player.withMetersAdjusted(0, 0, 0, 35);
        assertEquals(85, highSociety.gentleman());
        assertEquals(3, highSociety.gentlemanModifier());
        assertTrue(highSociety.gentlemanFilterGuidance().contains("High Society Etiquette"));

        PlayerState upperBoundary = player.withMetersAdjusted(0, 0, 0, 40);
        assertEquals(90, upperBoundary.gentleman());
        assertEquals("High Society Etiquette", upperBoundary.gentlemanTierLabel());

        PlayerState royalty = player.withMetersAdjusted(0, 0, 0, 41);
        assertEquals(91, royalty.gentleman());
        assertEquals(4, royalty.gentlemanModifier());
        assertEquals("Elite & Royal Court Etiquette", royalty.gentlemanTierLabel());
        assertTrue(royalty.gentlemanFilterGuidance().contains("royalty"));

        PlayerState drunk = player.withMetersAdjusted(0, 60, 0, 0);
        assertEquals(60, drunk.intoxication());
        assertEquals(-2, drunk.intoxicationPenalty());
        assertEquals(20, drunk.gentleman());
        assertEquals(-3, drunk.gentlemanModifier());
        assertTrue(drunk.gentlemanFilterGuidance().contains("unpolished"));
    }

    @Test
    void deserializesLegacySaveJsonWithoutStatsOrMetersGracefully() throws Exception {
        String legacyPlayerJson = """
                {
                  "health": 88,
                  "shillings": 15,
                  "inventory": ["brass_watch"],
                  "x": 1,
                  "y": 2,
                  "z": 0
                }
                """;
        PlayerState player = objectMapper.readValue(legacyPlayerJson, PlayerState.class);
        assertEquals(88, player.health());
        assertEquals(100, player.maxHealth());
        assertEquals(0, player.intoxication());
        assertEquals(100, player.composure());
        assertEquals(50, player.gentleman());
        assertEquals(CharacterStats.DEFAULT_AVERAGE, player.stats());

        String legacyCompanionJson = """
                {
                  "name": "Arthur",
                  "archetype": "Former Bow Street Runner",
                  "disposition": "loyal",
                  "inventory": ["bulls_eye_lantern"]
                }
                """;
        CompanionState arthur = objectMapper.readValue(legacyCompanionJson, CompanionState.class);
        assertEquals(14, arthur.stats().strength());
        assertEquals(120, arthur.maxHealth());
        assertEquals(45, arthur.gentleman());
    }
}
