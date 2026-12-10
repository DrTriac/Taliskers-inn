package game.social;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import game.model.NpcProfile;
import game.model.NpcScheduleSlot;
import game.model.NpcState;
import game.model.PlayerState;
import game.model.Relationship;
import game.model.RelationshipGraph;
import game.model.WorldClock;
import game.repository.NpcRegistry;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Dedicated Social &amp; Relationship Agent handling off-screen NPC lives, daily schedules,
 * rumour propagation, and bidirectional relationship evolution so {@code GameMasterService}
 * stays focused strictly on narration and dialogue.
 * <p>
 * All relationship scores remain hidden from direct UI output and are only surfaced
 * diegetically when the player asks a trusting NPC during conversation.
 */
public class SocialAgent {

    public static final String PLAYER_ID = "player";
    public static final int MAX_DELTA_PER_ENCOUNTER = 8;
    public static final int MAX_DELTA_PER_TURN = 10;
    public static final int DISCLOSURE_RAPPORT_THRESHOLD = 15;
    private static final int MIN_MINUTES_BETWEEN_OFFSCREEN_ENCOUNTERS = 30;

    /**
     * Outcome of checking whether {@code speaker} trusts the player enough to discuss {@code subject}.
     */
    public record DisclosureResult(
            boolean allowed,
            String speakerName,
            String subjectName,
            String guidance
    ) {
        public String formatForTool() {
            return (allowed ? "ALLOWED" : "WITHHELD")
                    + " [speaker=" + speakerName + ", subject=" + subjectName + "]: " + guidance;
        }
    }

    private final Map<String, NpcState> npcs = new LinkedHashMap<>();
    private RelationshipGraph relationships;
    private final Function<String, Optional<String>> llmProposer;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Map<String, LocalDateTime> lastPairEncounterAt = new HashMap<>();

    /** Creates a SocialAgent in deterministic offline mode with seeded 1888 London NPCs. */
    public SocialAgent() {
        this(null);
    }

    /**
     * Creates a SocialAgent with an optional LLM proposer ({@code prompt -> Optional JSON}).
     * Null runs deterministically offline without API calls.
     */
    public SocialAgent(Function<String, Optional<String>> llmProposer) {
        this.llmProposer = llmProposer;
        this.relationships = RelationshipGraph.empty();
        seedDefaultWorld();
    }

    /** Restores a SocialAgent from saved NPC states and relationship edges. */
    public SocialAgent(
            Map<String, NpcState> savedNpcs,
            RelationshipGraph savedRelationships,
            Function<String, Optional<String>> llmProposer
    ) {
        this.llmProposer = llmProposer;
        if (savedNpcs == null || savedNpcs.isEmpty()) {
            this.relationships = RelationshipGraph.empty();
            seedDefaultWorld();
        } else {
            savedNpcs.forEach((id, state) -> {
                if (id != null && state != null) {
                    this.npcs.put(normalize(id), state);
                }
            });
            this.relationships = savedRelationships == null ? RelationshipGraph.empty() : savedRelationships;
        }
    }

    /** Restores NPC states and relationships from a loaded save, falling back to seeded defaults for legacy saves. */
    public void restore(Map<String, NpcState> savedNpcs, RelationshipGraph savedRelationships) {
        this.npcs.clear();
        this.lastPairEncounterAt.clear();
        if (savedNpcs == null || savedNpcs.isEmpty()) {
            this.relationships = RelationshipGraph.empty();
            seedDefaultWorld();
            return;
        }
        savedNpcs.forEach((id, state) -> {
            if (id != null && state != null) {
                this.npcs.put(normalize(id), state);
            }
        });
        this.relationships = savedRelationships == null ? RelationshipGraph.empty() : savedRelationships;
    }

    /** Seeds initial NPC coordinates, schedules, and pre-existing Victorian social ties. */
    private void seedDefaultWorld() {
        NpcRegistry registry = new NpcRegistry();
        Map<String, NpcProfile> byId = registry.findAll().stream()
                .collect(Collectors.toMap(p -> normalize(p.id()), Function.identity()));

        // Companion Arthur follows the player directly
        addNpc(NpcState.fromProfile(
                byId.get("arthur"), 0, 0, 0,
                "keeping watch beside you",
                List.of()
        ));

        addNpc(NpcState.fromProfile(
                byId.get("barkeep_talisker"), 1, 0, 0,
                "tending the late taproom at Talisker's Inn",
                List.of(
                        new NpcScheduleSlot(WorldClock.TimeOfDay.MORNING, 1, 0, 1, "sleeping upstairs above Talisker's Inn"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.AFTERNOON, 1, 0, 0, "polishing tankards behind the bar at Talisker's Inn"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.EVENING, 1, 0, 0, "pouring ales and trading dockside gossip at Talisker's Inn"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.LATE_NIGHT, 1, 0, 0, "tending the late taproom at Talisker's Inn")
                )
        ));

        addNpc(NpcState.fromProfile(
                byId.get("inspector_thorne"), 1, 0, 0,
                "nursing a quiet dram in the corner of Talisker's Inn",
                List.of(
                        new NpcScheduleSlot(WorldClock.TimeOfDay.MORNING, 0, 2, 0, "reviewing case ledgers at Scotland Yard"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.AFTERNOON, 0, 1, 0, "questioning witnesses along Wapping Alley"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.EVENING, 1, 0, 0, "taking supper and listening at Talisker's Inn"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.LATE_NIGHT, 1, 0, 0, "nursing a quiet dram in the corner of Talisker's Inn")
                )
        ));

        addNpc(NpcState.fromProfile(
                byId.get("dock_watchman"), 0, 0, 0,
                "checking padlocks outside the Wapping Basin warehouse",
                List.of(
                        new NpcScheduleSlot(WorldClock.TimeOfDay.MORNING, 0, -1, 0, "clocking off shift at Wapping Quay"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.AFTERNOON, 1, 0, 0, "warming his hands by the hearth at Talisker's Inn"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.EVENING, 0, 1, 0, "swinging a lantern down Wapping Alley"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.LATE_NIGHT, 0, 0, 0, "checking padlocks outside the Wapping Basin warehouse")
                )
        ));

        addNpc(NpcState.fromProfile(
                byId.get("street_urchin"), 0, 1, 0,
                "hiding under the eaves of Wapping Alley",
                List.of(
                        new NpcScheduleSlot(WorldClock.TimeOfDay.MORNING, 0, 1, 0, "scavenging coal scraps in Wapping Alley"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.AFTERNOON, 0, 0, 0, "perched beside the tea-chests at Wapping Basin"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.EVENING, 1, 0, 0, "loitering near the kitchen door of Talisker's Inn"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.LATE_NIGHT, 0, 1, 0, "hiding under the eaves of Wapping Alley")
                )
        ));

        addNpc(NpcState.fromProfile(
                byId.get("society_gentleman"), 0, 1, 0,
                "waiting beside a hansom cab in Wapping Alley",
                List.of(
                        new NpcScheduleSlot(WorldClock.TimeOfDay.MORNING, 2, 0, 0, "reading The Times at the Mayfair Club"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.AFTERNOON, 2, 0, 0, "taking tea with peers at the Mayfair Club"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.EVENING, 2, 0, 0, "playing whist at the Mayfair Club"),
                        new NpcScheduleSlot(WorldClock.TimeOfDay.LATE_NIGHT, 0, 1, 0, "waiting beside a hansom cab in Wapping Alley")
                )
        ));

        // Pre-existing 1888 social ties (bidirectional and asymmetric)
        relationships = relationships
                .withEdge("arthur", PLAYER_ID, new Relationship(25, 15, 20, List.of("loyal_companion"), List.of("Paired for tonight's inquiry at Wapping Basin.")))
                .withEdge(PLAYER_ID, "arthur", new Relationship(20, 15, 15, List.of("trusted_partner"), List.of()))
                .withEdge("arthur", "inspector_thorne", new Relationship(10, 25, 10, List.of("former_yard_colleagues"), List.of("Served overlapping beats in H Division.")))
                .withEdge("inspector_thorne", "arthur", new Relationship(15, 20, 10, List.of("former_yard_colleagues"), List.of("Respects Arthur's Runner instincts.")))
                .withEdge("arthur", "barkeep_talisker", new Relationship(15, 10, 20, List.of("old_acquaintance"), List.of("Shares occasional pints after shift.")))
                .withEdge("barkeep_talisker", "arthur", new Relationship(15, 10, 20, List.of("old_acquaintance"), List.of()))
                .withEdge("barkeep_talisker", "dock_watchman", new Relationship(20, 10, 25, List.of("regular_patron"), List.of("Never misses his afternoon pint.")))
                .withEdge("dock_watchman", "barkeep_talisker", new Relationship(20, 15, 25, List.of("trusted_publican"), List.of()))
                .withEdge("barkeep_talisker", "inspector_thorne", new Relationship(-10, 15, -5, List.of("wary_of_constabulary"), List.of("Lawmen ask awkward questions in the taproom.")))
                .withEdge("inspector_thorne", "street_urchin", new Relationship(-20, -10, -15, List.of("petty_informant"), List.of("Useful eyes, sticky fingers.")))
                .withEdge("society_gentleman", "barkeep_talisker", new Relationship(-5, -20, -10, List.of("beneath_his_station"), List.of("Regards dockside publicans as rough company.")));
    }

    private void addNpc(NpcState npc) {
        npcs.put(normalize(npc.id()), npc);
    }

    public Map<String, NpcState> getNpcStates() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(npcs));
    }

    public RelationshipGraph getRelationships() {
        return relationships;
    }

    public Optional<NpcState> findNpc(String nameOrId) {
        if (nameOrId == null || nameOrId.isBlank()) {
            return Optional.empty();
        }
        String query = normalize(nameOrId);
        NpcState exact = npcs.get(query);
        if (exact != null) {
            return Optional.of(exact);
        }
        for (NpcState npc : npcs.values()) {
            String npcName = normalize(npc.name());
            if (npcName.equals(query) || npcName.contains(query) || query.contains(npcName)) {
                return Optional.of(npc);
            }
        }
        return Optional.empty();
    }

    /**
     * Advances NPC schedules to {@code clock.timeOfDay()} and simulates off-screen encounters
     * between co-located NPCs (updating mutual relationships and propagating rumours).
     */
    public void tickWorld(WorldClock clock, PlayerState player) {
        Objects.requireNonNull(clock, "clock must not be null");
        Objects.requireNonNull(player, "player must not be null");

        WorldClock.TimeOfDay period = clock.timeOfDay();

        // 1. Move Arthur with the player and update scheduled NPCs
        for (Map.Entry<String, NpcState> entry : new ArrayList<>(npcs.entrySet())) {
            String id = entry.getKey();
            NpcState npc = entry.getValue();
            if ("arthur".equals(id)) {
                npcs.put(id, npc.withLocationAndActivity(player.x(), player.y(), player.z(), "keeping watch beside you"));
                continue;
            }
            npc.scheduledFor(period).ifPresent(slot ->
                    npcs.put(id, npc.withLocationAndActivity(slot.x(), slot.y(), slot.z(), slot.activity()))
            );
        }

        // 2. Group non-companion NPCs by coordinate and simulate co-located encounters
        Map<String, List<NpcState>> byCoord = new LinkedHashMap<>();
        for (NpcState npc : npcs.values()) {
            if ("arthur".equals(normalize(npc.id()))) {
                continue;
            }
            String coordKey = npc.x() + ":" + npc.y() + ":" + npc.z();
            byCoord.computeIfAbsent(coordKey, k -> new ArrayList<>()).add(npc);
        }

        for (List<NpcState> group : byCoord.values()) {
            if (group.size() < 2) {
                continue;
            }
            for (int i = 0; i < group.size(); i++) {
                for (int j = i + 1; j < group.size(); j++) {
                    NpcState a = npcs.get(normalize(group.get(i).id()));
                    NpcState b = npcs.get(normalize(group.get(j).id()));
                    if (a != null && b != null && shouldInteractNow(a.id(), b.id(), clock.dateTime())) {
                        resolveNpcToNpcEncounter(a, b, clock);
                    }
                }
            }
        }
    }

    /**
     * Updates co-located NPCs' impressions of the player (and the player's impression of them)
     * after a narrative turn, keeping relationship evolution out of {@code GameMasterService}.
     */
    public void observePlayerTurn(
            WorldClock clock,
            PlayerState player,
            String playerInput,
            String narration
    ) {
        Objects.requireNonNull(clock, "clock must not be null");
        Objects.requireNonNull(player, "player must not be null");

        List<NpcState> present = npcs.values().stream()
                .filter(npc -> npc.isAt(player.x(), player.y(), player.z()))
                .toList();

        if (present.isEmpty()) {
            return;
        }

        for (NpcState npc : present) {
            if (llmProposer != null && tryLlmTurnUpdate(npc, clock, player, playerInput, narration)) {
                continue;
            }
            applyDeterministicTurnUpdate(npc, clock, player, playerInput);
        }
    }

    /**
     * Formats strictly qualitative cues for NPCs co-located with the player.
     * Never includes numeric trust/respect/warmth values.
     */
    public String coLocatedNpcContext(PlayerState player) {
        Objects.requireNonNull(player, "player must not be null");
        List<NpcState> present = npcs.values().stream()
                .filter(npc -> npc.isAt(player.x(), player.y(), player.z()))
                .filter(npc -> !"arthur".equals(normalize(npc.id())))
                .toList();

        if (present.isEmpty()) {
            return "None (only your companion is with you).";
        }

        List<String> lines = new ArrayList<>();
        for (NpcState npc : present) {
            Relationship toPlayer = relationships.get(npc.id(), PLAYER_ID);
            StringBuilder sb = new StringBuilder();
            sb.append("- ").append(npc.name()).append(" (").append(npc.archetype()).append(")")
                    .append(" — currently ").append(npc.currentActivity())
                    .append("; towards player: ").append(toPlayer.qualitativeImpression());

            // Describe qualitative attitudes toward any other NPC also in the room
            for (NpcState other : present) {
                if (!other.id().equals(npc.id())) {
                    Relationship toOther = relationships.get(npc.id(), other.id());
                    if (toOther.overallDisposition() != 0 || !toOther.tags().isEmpty()) {
                        sb.append("; towards ").append(other.name()).append(": ")
                                .append(toOther.qualitativeImpression());
                    }
                }
            }
            lines.add(sb.toString());
        }
        return String.join("\n", lines);
    }

    /**
     * Checks whether {@code speakerQuery} trusts the player enough to discuss {@code subjectQuery}.
     * Used by {@code GmTools.askNpcAbout} so NPC-to-NPC dynamics stay hidden unless earned in dialogue.
     */
    public DisclosureResult askNpcAbout(String speakerQuery, String subjectQuery, PlayerState player) {
        Objects.requireNonNull(player, "player must not be null");
        Optional<NpcState> speakerOpt = findNpc(speakerQuery);
        if (speakerOpt.isEmpty()) {
            return new DisclosureResult(
                    false,
                    speakerQuery == null ? "unknown" : speakerQuery,
                    subjectQuery == null ? "unknown" : subjectQuery,
                    "No NPC matching '" + speakerQuery + "' is known."
            );
        }

        NpcState speaker = speakerOpt.get();
        Optional<NpcState> subjectOpt = findNpc(subjectQuery);
        if (subjectOpt.isEmpty()) {
            return new DisclosureResult(
                    false,
                    speaker.name(),
                    subjectQuery == null ? "unknown" : subjectQuery,
                    speaker.name() + " has no reliable knowledge of '" + subjectQuery + "'."
            );
        }

        NpcState subject = subjectOpt.get();
        Relationship speakerToPlayer = relationships.get(speaker.id(), PLAYER_ID);
        int effectiveRapport = speakerToPlayer.trust()
                + (speakerToPlayer.warmth() / 2)
                + (player.gentlemanModifier() * 2);

        // Gate: speaker must either explicitly trust the player or have enough combined rapport
        boolean canConfide = speakerToPlayer.trust() >= DISCLOSURE_RAPPORT_THRESHOLD
                || effectiveRapport >= DISCLOSURE_RAPPORT_THRESHOLD;

        if (!canConfide) {
            return new DisclosureResult(
                    false,
                    speaker.name(),
                    subject.name(),
                    speaker.name() + " does not trust or know the player well enough ("
                            + speakerToPlayer.qualitativeImpression()
                            + ") to discuss " + subject.name()
                            + ". Have " + speaker.name() + " deflect, change the subject, or refuse politely/curtly in character."
            );
        }

        Relationship speakerToSubject = relationships.get(speaker.id(), subject.id());
        StringBuilder details = new StringBuilder();
        details.append(speaker.name()).append(" regards ").append(subject.name())
                .append(" as ").append(speakerToSubject.qualitativeImpression());
        if (!speakerToSubject.tags().isEmpty()) {
            details.append(" (").append(String.join(", ", speakerToSubject.tags())).append(")");
        }
        details.append(".");

        List<String> matchingMemories = speaker.recentMemories().stream()
                .filter(m -> m.toLowerCase(Locale.ROOT).contains(subject.name().toLowerCase(Locale.ROOT))
                        || m.toLowerCase(Locale.ROOT).contains(subject.id().toLowerCase(Locale.ROOT)))
                .toList();
        if (!matchingMemories.isEmpty()) {
            details.append(" Recent impressions/rumours: ").append(String.join(" | ", matchingMemories));
        } else if (!speakerToSubject.recentNotes().isEmpty()) {
            details.append(" Background: ").append(String.join(" | ", speakerToSubject.recentNotes()));
        }

        return new DisclosureResult(true, speaker.name(), subject.name(), details.toString());
    }

    /** Returns qualitative cue for a single NPC's current attitude toward the player. */
    public String inspectNpcAttitude(String npcQuery, PlayerState player) {
        Optional<NpcState> npcOpt = findNpc(npcQuery);
        if (npcOpt.isEmpty()) {
            return "No NPC matching '" + npcQuery + "' is present or registered.";
        }
        NpcState npc = npcOpt.get();
        Relationship rel = relationships.get(npc.id(), PLAYER_ID);
        boolean coLocated = npc.isAt(player.x(), player.y(), player.z());
        return npc.name() + " (" + npc.archetype() + ", "
                + (coLocated ? "present here: " + npc.currentActivity() : "elsewhere")
                + ") currently seems " + rel.qualitativeImpression() + " toward the player.";
    }

    private boolean shouldInteractNow(String idA, String idB, LocalDateTime now) {
        String pairKey = orderedPairKey(idA, idB);
        LocalDateTime last = lastPairEncounterAt.get(pairKey);
        if (last == null) {
            return true;
        }
        return Duration.between(last, now).toMinutes() >= MIN_MINUTES_BETWEEN_OFFSCREEN_ENCOUNTERS;
    }

    private void resolveNpcToNpcEncounter(NpcState a, NpcState b, WorldClock clock) {
        lastPairEncounterAt.put(orderedPairKey(a.id(), b.id()), clock.dateTime());

        if (llmProposer != null && tryLlmNpcEncounter(a, b, clock)) {
            return;
        }
        applyDeterministicNpcEncounter(a, b, clock);
    }

    private void applyDeterministicNpcEncounter(NpcState a, NpcState b, WorldClock clock) {
        Relationship aToB = relationships.get(a.id(), b.id());
        Relationship bToA = relationships.get(b.id(), a.id());

        int gentlemanGap = Math.abs(a.gentleman() - b.gentleman());
        int deltaAtoB = aToB.overallDisposition() >= 10 ? 3 : (gentlemanGap >= 45 ? -2 : 2);
        int deltaBtoA = bToA.overallDisposition() >= 10 ? 3 : (gentlemanGap >= 45 ? -2 : 2);

        String stamp = clock.formatted();
        String noteA = stamp + " — Crossed paths with " + b.name() + " (" + a.currentActivity() + ").";
        String noteB = stamp + " — Crossed paths with " + a.name() + " (" + b.currentActivity() + ").";

        relationships = relationships
                .adjust(a.id(), b.id(), Math.max(-1, deltaAtoB / 2), 0, deltaAtoB, noteA)
                .adjust(b.id(), a.id(), Math.max(-1, deltaBtoA / 2), 0, deltaBtoA, noteB);

        NpcState updatedA = a.withMemoryAdded(noteA);
        NpcState updatedB = b.withMemoryAdded(noteB);

        // Rumour propagation: if A trusts B and has a memory about the player, A tells B
        if (aToB.trust() >= 10 && !a.recentMemories().isEmpty()) {
            String latestRumour = a.recentMemories().getLast();
            if (!latestRumour.startsWith("Heard from ")) {
                updatedB = updatedB.withMemoryAdded("Heard from " + a.name() + ": " + latestRumour);
                propagateReputationRipple(a, b, latestRumour, stamp);
            }
        }
        if (bToA.trust() >= 10 && !b.recentMemories().isEmpty()) {
            String latestRumour = b.recentMemories().getLast();
            if (!latestRumour.startsWith("Heard from ")) {
                updatedA = updatedA.withMemoryAdded("Heard from " + b.name() + ": " + latestRumour);
                propagateReputationRipple(b, a, latestRumour, stamp);
            }
        }

        npcs.put(normalize(a.id()), updatedA);
        npcs.put(normalize(b.id()), updatedB);
    }

    private void propagateReputationRipple(NpcState speaker, NpcState listener, String rumour, String stamp) {
        Relationship speakerToPlayer = relationships.get(speaker.id(), PLAYER_ID);
        String lowerRumour = rumour.toLowerCase(Locale.ROOT);
        if (speakerToPlayer.overallDisposition() >= 10) {
            relationships = relationships.adjust(
                    listener.id(), PLAYER_ID, 2, 1, 2,
                    stamp + " — Heard favourable word from " + speaker.name()
            );
        } else if (speakerToPlayer.overallDisposition() <= -5
                || containsAny(lowerRumour, "drunk", "intoxicated", "hostile", "shut up", "threaten")) {
            relationships = relationships.adjust(
                    listener.id(), PLAYER_ID, -2, -1, -2,
                    stamp + " — Heard unsettling rumour from " + speaker.name()
            );
        }
    }

    private void applyDeterministicTurnUpdate(
            NpcState npc,
            WorldClock clock,
            PlayerState player,
            String playerInput
    ) {
        String lower = playerInput == null ? "" : playerInput.toLowerCase(Locale.ROOT);
        int trustDelta = 0;
        int respectDelta = 0;
        int warmthDelta = 0;

        if (containsAny(lower, "please", "thank", "pardon", "good evening", "assist", "help", "drink", "buy", "kindly")) {
            trustDelta += 3;
            warmthDelta += 3;
            respectDelta += 2;
        }
        if (containsAny(lower, "shut up", "fool", "idiot", "threaten", "punch", "strike", "steal", "rob", "damn", "curse")) {
            trustDelta -= 6;
            warmthDelta -= 6;
            respectDelta -= 4;
        }

        // High-station NPCs value Victorian etiquette; intoxicated/rough behavior erodes standing
        if (npc.gentleman() >= 60) {
            if (player.gentleman() >= 75) {
                respectDelta += 2;
            } else if (player.gentleman() < 35 || player.intoxication() >= 50) {
                respectDelta -= 3;
                warmthDelta -= 2;
            }
        } else if (player.intoxication() >= 80) {
            trustDelta -= 3;
            warmthDelta -= 2;
        }

        if (trustDelta == 0 && respectDelta == 0 && warmthDelta == 0) {
            return;
        }

        String note = clock.formatted() + " — Observed player (" + player.intoxicationStateLabel()
                + ", Gentleman " + player.gentleman() + "%): " + truncate(playerInput, 60);
        relationships = relationships
                .adjust(npc.id(), PLAYER_ID, trustDelta, respectDelta, warmthDelta, note)
                .adjust(PLAYER_ID, npc.id(), trustDelta / 2, respectDelta / 2, warmthDelta / 2, null);

        npcs.put(normalize(npc.id()), npc.withMemoryAdded(note));
    }

    private boolean tryLlmNpcEncounter(NpcState a, NpcState b, WorldClock clock) {
        String prompt = """
                Simulate a brief off-screen Victorian 1888 encounter between two NPCs. Return JSON only:
                {"trustAtoB":0,"respectAtoB":0,"warmthAtoB":0,"trustBtoA":0,"respectBtoA":0,"warmthBtoA":0,"summary":"...","rumour":""}
                NPC A: %s (%s), activity: %s, current impression of B: %s
                NPC B: %s (%s), activity: %s, current impression of A: %s
                Time: %s. Keep deltas small (-8 to +8).
                """.formatted(
                a.name(), a.archetype(), a.currentActivity(), relationships.get(a.id(), b.id()).qualitativeImpression(),
                b.name(), b.archetype(), b.currentActivity(), relationships.get(b.id(), a.id()).qualitativeImpression(),
                clock.formatted()
        );
        Optional<String> raw = llmProposer.apply(prompt);
        if (raw.isEmpty()) {
            return false;
        }
        try {
            JsonNode tree = objectMapper.readTree(raw.get());
            int tAB = clampDelta(tree.path("trustAtoB").asInt(0), MAX_DELTA_PER_ENCOUNTER);
            int rAB = clampDelta(tree.path("respectAtoB").asInt(0), MAX_DELTA_PER_ENCOUNTER);
            int wAB = clampDelta(tree.path("warmthAtoB").asInt(0), MAX_DELTA_PER_ENCOUNTER);
            int tBA = clampDelta(tree.path("trustBtoA").asInt(0), MAX_DELTA_PER_ENCOUNTER);
            int rBA = clampDelta(tree.path("respectBtoA").asInt(0), MAX_DELTA_PER_ENCOUNTER);
            int wBA = clampDelta(tree.path("warmthBtoA").asInt(0), MAX_DELTA_PER_ENCOUNTER);
            String summary = truncate(tree.path("summary").asText("Met briefly."), 120);
            String rumour = truncate(tree.path("rumour").asText(""), 120);

            String stamped = clock.formatted() + " — " + summary;
            relationships = relationships
                    .adjust(a.id(), b.id(), tAB, rAB, wAB, stamped)
                    .adjust(b.id(), a.id(), tBA, rBA, wBA, stamped);

            NpcState updatedA = a.withMemoryAdded(stamped);
            NpcState updatedB = b.withMemoryAdded(stamped);
            if (!rumour.isBlank()) {
                updatedA = updatedA.withMemoryAdded(rumour);
                updatedB = updatedB.withMemoryAdded(rumour);
            }
            npcs.put(normalize(a.id()), updatedA);
            npcs.put(normalize(b.id()), updatedB);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean tryLlmTurnUpdate(
            NpcState npc,
            WorldClock clock,
            PlayerState player,
            String playerInput,
            String narration
    ) {
        String prompt = """
                Evaluate how an 1888 Victorian NPC's opinion of the player changes after one turn. Return JSON only:
                {"trustDelta":0,"respectDelta":0,"warmthDelta":0,"memory":"..."}
                NPC: %s (%s), Gentleman standard: %d%%, current view: %s
                Player Gentleman: %d%%, Intoxication: %d%%
                Player said/did: %s
                Outcome: %s
                Keep deltas within -10 to +10.
                """.formatted(
                npc.name(), npc.archetype(), npc.gentleman(),
                relationships.get(npc.id(), PLAYER_ID).qualitativeImpression(),
                player.gentleman(), player.intoxication(),
                truncate(playerInput, 120), truncate(narration, 180)
        );
        Optional<String> raw = llmProposer.apply(prompt);
        if (raw.isEmpty()) {
            return false;
        }
        try {
            JsonNode tree = objectMapper.readTree(raw.get());
            int t = clampDelta(tree.path("trustDelta").asInt(0), MAX_DELTA_PER_TURN);
            int r = clampDelta(tree.path("respectDelta").asInt(0), MAX_DELTA_PER_TURN);
            int w = clampDelta(tree.path("warmthDelta").asInt(0), MAX_DELTA_PER_TURN);
            String mem = truncate(tree.path("memory").asText(""), 120);
            String note = mem.isBlank() ? "" : clock.formatted() + " — " + mem;
            relationships = relationships
                    .adjust(npc.id(), PLAYER_ID, t, r, w, note)
                    .adjust(PLAYER_ID, npc.id(), t / 2, r / 2, w / 2, null);
            if (!note.isBlank()) {
                npcs.put(normalize(npc.id()), npc.withMemoryAdded(note));
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static int clampDelta(int val, int maxAbs) {
        return Math.max(-maxAbs, Math.min(maxAbs, val));
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) {
                return true;
            }
        }
        return false;
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        String trimmed = s.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen) + "...";
    }

    private static String orderedPairKey(String a, String b) {
        String na = normalize(a);
        String nb = normalize(b);
        return na.compareTo(nb) <= 0 ? na + "|" + nb : nb + "|" + na;
    }

    private static String normalize(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }
}
