package game.social;

import game.engine.SpatialGraph;
import game.gm.GmTools;
import game.model.CharacterStats;
import game.model.NpcState;
import game.model.PlayerState;
import game.model.Relationship;
import game.model.WorldClock;
import game.repository.ItemRepository;
import game.repository.NpcRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SocialAgentTest {

    @Test
    void worldClockAdvancesSchedulesAndResolvesOffScreenNpcEncounters() {
        SocialAgent agent = new SocialAgent();
        PlayerState player = PlayerState.withStartingStats(
                CharacterStats.DEFAULT_AVERAGE, 12, List.of(), 0, 0, 0
        );
        WorldClock lateNight = WorldClock.initial(); // 22:15 LATE_NIGHT

        // At 22:15, Talisker and Thorne are co-located off-screen at (1, 0, 0)
        Relationship initialTaliskerToThorne = agent.getRelationships().get("barkeep_talisker", "inspector_thorne");
        agent.tickWorld(lateNight, player);

        Relationship afterEncounter = agent.getRelationships().get("barkeep_talisker", "inspector_thorne");
        assertNotEquals(initialTaliskerToThorne, afterEncounter,
                "Co-located NPCs should evolve their relationship off-screen");

        NpcState talisker = agent.findNpc("barkeep_talisker").orElseThrow();
        assertFalse(talisker.recentMemories().isEmpty(), "Encounter should leave a private memory on NPC");

        // Advance to afternoon -> Thorne moves to Wapping Alley (0, 1, 0) and Watchman moves to Talisker's Inn (1, 0, 0)
        WorldClock afternoon = WorldClock.parse("1888-11-10 14:00");
        agent.tickWorld(afternoon, player);
        NpcState thorneAfternoon = agent.findNpc("inspector_thorne").orElseThrow();
        NpcState watchmanAfternoon = agent.findNpc("dock_watchman").orElseThrow();
        assertTrue(thorneAfternoon.isAt(0, 1, 0));
        assertTrue(watchmanAfternoon.isAt(1, 0, 0));
    }

    @Test
    void offScreenGossipPropagatesRumoursAndReputationRippleWhenNpcsTrustEachOther() {
        SocialAgent agent = new SocialAgent();
        PlayerState roughPlayer = new PlayerState(
                100, 100, 85, 90, 15, CharacterStats.DEFAULT_AVERAGE, 12, List.of(), 0, 0, 0
        );
        WorldClock clock = WorldClock.initial();

        // Player at (0, 0, 0) behaves rudely while heavily intoxicated in front of Dock Watchman
        agent.observePlayerTurn(clock, roughPlayer, "shut up you fool", "You slur and shove past the watchman.");
        Relationship watchmanToPlayer = agent.getRelationships().get("dock_watchman", SocialAgent.PLAYER_ID);
        assertTrue(watchmanToPlayer.overallDisposition() < 0);

        // Advance to afternoon: Watchman goes to Talisker's Inn (1, 0, 0) where Barkeep Talisker trusts him (+20)
        WorldClock afternoon = clock.advanceMinutes(16 * 60);
        agent.tickWorld(afternoon, roughPlayer);

        NpcState talisker = agent.findNpc("barkeep_talisker").orElseThrow();
        assertTrue(talisker.recentMemories().stream().anyMatch(m -> m.contains("Heard from Dock Watchman")),
                "Talisker should hear Watchman's rumour when they meet off-screen");
        Relationship taliskerToPlayer = agent.getRelationships().get("barkeep_talisker", SocialAgent.PLAYER_ID);
        assertTrue(taliskerToPlayer.overallDisposition() < 0,
                "Negative rumour from a trusted patron should ripple to Talisker's view of the player");
    }

    @Test
    void conversationDisclosureIsGatedByPlayerTrustAndExposesNoNumbers() {
        SocialAgent agent = new SocialAgent();
        PlayerState player = PlayerState.withStartingStats(
                CharacterStats.DEFAULT_AVERAGE, 12, List.of(), 0, 0, 0
        );

        // Stranger asking Barkeep Talisker about Inspector Thorne -> WITHHELD
        SocialAgent.DisclosureResult strangerAsk = agent.askNpcAbout("Barkeep Talisker", "Inspector Thorne", player);
        assertFalse(strangerAsk.allowed());
        assertTrue(strangerAsk.formatForTool().startsWith("WITHHELD"));

        // Arthur trusts the player (+25) -> ALLOWED to discuss Inspector Thorne
        SocialAgent.DisclosureResult companionAsk = agent.askNpcAbout("Arthur", "Inspector Thorne", player);
        assertTrue(companionAsk.allowed());
        assertTrue(companionAsk.formatForTool().startsWith("ALLOWED"));
        assertTrue(companionAsk.guidance().contains("Inspector Thorne"));

        // Qualitative co-located context never leaks numeric scores
        String cues = agent.coLocatedNpcContext(player);
        assertTrue(cues.contains("Dock Watchman"));
        assertFalse(cues.contains("trust="));
        assertFalse(cues.contains("warmth="));
    }

    @Test
    void gmToolsAskNpcAboutDelegatesToSocialAgentAndClampsLlmDeltas() {
        SocialAgent llmClampedAgent = new SocialAgent(prompt -> Optional.of("""
                {
                  "trustAtoB": 99,
                  "respectAtoB": -99,
                  "warmthAtoB": 5,
                  "trustBtoA": 2,
                  "respectBtoA": 2,
                  "warmthBtoA": 2,
                  "summary": "Debated dockside smuggling over bitter.",
                  "rumour": ""
                }
                """));
        PlayerState player = PlayerState.withStartingStats(
                CharacterStats.DEFAULT_AVERAGE, 12, List.of(), 0, 0, 0
        );
        llmClampedAgent.tickWorld(WorldClock.initial(), player);

        // Even though LLM proposed +99 / -99, SocialAgent clamps each delta to +/-8
        Relationship taliskerToThorne = llmClampedAgent.getRelationships().get("barkeep_talisker", "inspector_thorne");
        assertEquals(-2, taliskerToThorne.trust());    // started at -10, +8 clamped = -2
        assertEquals(7, taliskerToThorne.respect());   // started at +15, -8 clamped = +7

        ItemRepository itemRepo = new ItemRepository();
        GmTools tools = new GmTools(
                new SpatialGraph(itemRepo),
                itemRepo,
                () -> player,
                p -> {},
                () -> null,
                new NpcRegistry(),
                () -> llmClampedAgent,
                new Random(1)
        );
        String arthurAnswer = tools.askNpcAbout("Arthur", "Inspector Thorne");
        assertTrue(arthurAnswer.startsWith("ALLOWED"));
        String attitude = tools.inspectNpcAttitude("Dock Watchman");
        assertTrue(attitude.contains("Dock Watchman"));
    }
}
