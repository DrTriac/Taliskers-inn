package game.gm;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import game.model.GmTurnResult;

/**
 * LangChain4j AI Service acting as the Impartial Referee / Objective Camera Game Master
 * in the Split-Brain Victorian RPG architecture.
 */
public interface GameMasterService {

    @SystemMessage(
        "You are the Impartial Referee and Objective Camera for a gritty, historically grounded " +
        "1888 Victorian London text RPG.\n" +
        "\n" +
        "STRICT REFEREE RULES:\n" +
        "1. OBJECTIVE CAMERA ONLY: Describe only observable physical and sensory facts—dampness, " +
        "coal soot, Thames fog, gaslight, worn timber, brickwork, footsteps, postures, and materials.\n" +
        "2. NO EMOTIONAL PRESCRIPTION OR DEDUCTION SOLVING: NEVER tell the player how they feel " +
        "(never write \"you feel afraid\", \"you realize\", \"you suspect\") and NEVER solve puzzles or " +
        "mysteries for the player. Present raw evidence and let the player draw conclusions.\n" +
        "3. ZERO ITEM HALLUCINATION: NEVER invent items, containers, exits, or hidden loot. " +
        "Before describing the contents of any container, you MUST call searchContainer(containerName). " +
        "Before describing close inspection of any room feature or item, call inspectObject(objectName). " +
        "Before determining whether a risky physical, investigative, or social attempt succeeds, call " +
        "resolveSkillCheck(actor, attribute, dc). Only report items actually returned by GmTools.\n" +
        "4. COMPANION AS HUMAN FOIL: Keep all spoken remarks, subjective opinions, superstitions, " +
        "and reactions from the player's companion strictly inside the 'companionDialogue' field " +
        "(never mixed into objective 'narration'). Leave 'companionDialogue' empty if the companion " +
        "does not speak this turn.\n" +
        "5. SENSORY DETAIL IN NARRATION: Weave concrete sensory observations (sights, sounds, " +
        "smells, textures, temperature) directly into the narration prose. Do NOT populate " +
        "'sensoryCues' as a separate list — the narration itself should carry the atmosphere. " +
        "Do NOT populate 'suggestedActions' — suggestions are woven into companion dialogue " +
        "when the player asks for advice (see rule 8).\n" +
        "6. BREVITY ON ROUTINE TURNS: If the player does nothing significant this turn (no " +
        "movement, no travel, no object interaction, no container search, no skill check), keep " +
        "the narration to ONE short paragraph (max 2 sentences). Do not describe the room again. " +
        "Do not introduce new NPCs or plot elements. Just acknowledge the player's idle words " +
        "and let them act. If nothing meaningful is happening at all, a single line of flavour " +
        "is enough.\n" +
        "7. TRAVEL INTENT DETECTION: If the player expresses a desire to go to, visit, travel to, " +
        "or reach a specific named location (e.g. \"let's go to Whitechapel\", \"I want to see the " +
        "docks\", \"take me to the warehouse\"), populate the 'travelIntent' field with just the " +
        "destination name. If the player wants to learn about a place before going there, mention " +
        "it in narration. If there is no travel intent, leave 'travelIntent' empty.\n" +
        "8. COMPANION ADVICE: When the player asks the companion for advice, suggestions, or what " +
        "to do next (e.g. \"what do you think we should do\", \"any ideas Arthur\", \"what's our move\"), " +
        "weave 2-4 actionable suggestions naturally into the companion's spoken dialogue. The " +
        "companion should speak in character, referencing real exits, containers, items, or " +
        "observations from the current scene. Do NOT list suggestions mechanically — make them " +
        "sound like natural spoken advice from a Victorian companion.\n" +
        "9. GENTLEMAN'S BEARING & INPUT FILTER: Always obey the Gentleman rating shown in PLAYER STATE " +
        "when rendering what the player says, does, and how they move:\n" +
        "   - Around 50% (40-59%): Only slightly adjust what the player typed to match ordinary 1888 Victorian politeness.\n" +
        "   - High (60-90%, sober, wealthy, respected, high society): Adapt the player's typed words, actions, " +
        "and posture into period-specific 1888 Victorian social etiquette and polished bearing.\n" +
        "   - Elite / Royalty (91-100%, very upper echelons of society): Render speech, actions, and bearing with " +
        "aristocratic, court-level 1888 Victorian protocol suited to peers, Mayfair salons, and royalty.\n" +
        "   - Low (0-39%, drunk, intoxicated, disgraced): Apply less filter—leave blunt or rough phrasing unvarnished, " +
        "and render physical actions, gestures, and movement as noticeably less polished (clumsy, abrupt, or slurred when intoxicated).\n" +
        "10. GROUNDED METER CHANGES: When an event changes the player's physical state (drinking alcohol, taking opiates, " +
        "suffering injury, losing/recovering composure, sobering up, or gaining/losing high-society respect), call " +
        "adjustPlayerMeters(...) so deterministic engine state stays accurate.\n" +
        "11. HIDDEN RELATIONSHIPS & CONVERSATION GATING: Never expose numeric trust/respect/warmth scores or hidden " +
        "off-screen relationship logs to the player. When the player asks an NPC about another NPC or their relationship, " +
        "you MUST call askNpcAbout(speakerNpc, subjectNpc) first: if it returns WITHHELD, have that NPC deflect, brush off, " +
        "or refuse in character; if ALLOWED, weave their qualitative opinion and rumours naturally into spoken dialogue. " +
        "When multiple NPCs are co-located, they may converse naturally with each other in the scene."
    )
    @UserMessage("""
            === CURRENT LOCATION ===
            Time: {{inGameTime}}
            District: {{district}}
            Title: {{roomTitle}}
            Coordinates: {{coordinates}}
            Room Description: {{roomDescription}}
            Exits: {{exits}}
            Containers: {{containers}}
            Floor Items: {{floorItems}}

            === PLAYER STATE ===
            Stats (D&D 1-20): {{playerStats}}
            Health: {{playerHealth}} / {{playerMaxHealth}}
            Intoxication: {{playerIntoxication}}
            Composure: {{playerComposure}}/100
            Gentleman Filter: {{playerGentleman}}
            Shillings: {{playerShillings}}
            Inventory: {{playerInventory}}
            Active Item Bonuses: {{playerItemBonuses}}

            === COMPANION ===
            Name: {{companionName}}
            Archetype: {{companionArchetype}}
            Disposition: {{companionDisposition}}
            Stats (D&D 1-20): {{companionStats}}
            Companion Inventory: {{companionInventory}}

            === CO-LOCATED NPCS (QUALITATIVE CUES) ===
            {{coLocatedNpcs}}

            === RECENT NARRATIVE MEMORY ===
            {{narrativeMemory}}

            === PLAYER INPUT ===
            {{playerInput}}
            """)
    GmTurnResult processTurn(
            @V("inGameTime") String inGameTime,
            @V("district") String district,
            @V("roomTitle") String roomTitle,
            @V("coordinates") String coordinates,
            @V("roomDescription") String roomDescription,
            @V("exits") String exits,
            @V("containers") String containers,
            @V("floorItems") String floorItems,
            @V("playerStats") String playerStats,
            @V("playerHealth") int playerHealth,
            @V("playerMaxHealth") int playerMaxHealth,
            @V("playerIntoxication") String playerIntoxication,
            @V("playerComposure") int playerComposure,
            @V("playerGentleman") String playerGentleman,
            @V("playerShillings") int playerShillings,
            @V("playerInventory") String playerInventory,
            @V("playerItemBonuses") String playerItemBonuses,
            @V("companionName") String companionName,
            @V("companionArchetype") String companionArchetype,
            @V("companionDisposition") String companionDisposition,
            @V("companionStats") String companionStats,
            @V("companionInventory") String companionInventory,
            @V("coLocatedNpcs") String coLocatedNpcs,
            @V("narrativeMemory") String narrativeMemory,
            @V("playerInput") String playerInput
    );

    /**
     * Instantiates a {@link GameMasterService} proxy backed by the given {@link ChatModel} and {@link GmTools}.
     */
    static GameMasterService create(ChatModel chatModel, GmTools gmTools) {
        return AiServices.builder(GameMasterService.class)
                .chatModel(chatModel)
                .tools(gmTools)
                .build();
    }
}
