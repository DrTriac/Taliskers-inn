package game.gm;

import game.model.GmTurnResult;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/**
 * Rolling narrative memory storing the last 6 turns (player inputs, GM narration,
 * and companion dialogue) to maintain LLM continuity within bounded context size.
 */
public class NarrativeMemory {

    public static final int DEFAULT_MAX_TURNS = 6;

    /** Single recorded turn entry containing player action, GM narration, and companion dialogue. */
    public record TurnEntry(
            int turnNumber,
            String playerInput,
            String narration,
            String companionDialogue
    ) {
        public TurnEntry {
            playerInput = playerInput == null ? "" : playerInput;
            narration = narration == null ? "" : narration;
            companionDialogue = companionDialogue == null ? "" : companionDialogue;
        }

        /** Formats this turn into a compact single-line summary for the LLM prompt. */
        public String formatLine() {
            StringBuilder sb = new StringBuilder();
            sb.append("Turn ").append(turnNumber)
                    .append(" | Player: ").append(playerInput)
                    .append(" | GM: ").append(narration);
            if (!companionDialogue.isBlank()) {
                sb.append(" | Companion: \"").append(companionDialogue).append("\"");
            }
            return sb.toString();
        }
    }

    private final int maxTurns;
    private final Deque<TurnEntry> recentTurns = new ArrayDeque<>();
    private final List<String> discoveredClues = new ArrayList<>();
    private String rollingSummary = "";
    private int turnCounter = 0;

    public NarrativeMemory() {
        this(DEFAULT_MAX_TURNS);
    }

    public NarrativeMemory(int maxTurns) {
        if (maxTurns <= 0) {
            throw new IllegalArgumentException("maxTurns must be positive: " + maxTurns);
        }
        this.maxTurns = maxTurns;
    }

    /** Appends a completed GM turn and evicts the oldest entry when exceeding {@code maxTurns}. */
    public synchronized void recordTurn(String playerInput, GmTurnResult result) {
        Objects.requireNonNull(result, "result must not be null");
        recordTurn(playerInput, result.narration(), result.companionDialogue());
    }

    public synchronized void recordTurn(String playerInput, String narration, String companionDialogue) {
        turnCounter++;
        TurnEntry entry = new TurnEntry(turnCounter, playerInput, narration, companionDialogue);
        recentTurns.addLast(entry);
        // Keep prompt context bounded to the most recent N turns
        while (recentTurns.size() > maxTurns) {
            recentTurns.removeFirst();
        }
    }

    public synchronized List<TurnEntry> getRecentTurns() {
        return List.copyOf(recentTurns);
    }

    public synchronized int size() {
        return recentTurns.size();
    }

    public int getMaxTurns() {
        return maxTurns;
    }

    public synchronized String getRollingSummary() {
        return rollingSummary;
    }

    public synchronized void setRollingSummary(String rollingSummary) {
        this.rollingSummary = rollingSummary == null ? "" : rollingSummary;
    }

    /** Records a unique clue discovered by the player so the GM remembers confirmed facts. */
    public synchronized void addClue(String clue) {
        if (clue != null && !clue.isBlank() && !discoveredClues.contains(clue.trim())) {
            discoveredClues.add(clue.trim());
        }
    }

    public synchronized List<String> getDiscoveredClues() {
        return List.copyOf(discoveredClues);
    }

    public synchronized void clear() {
        recentTurns.clear();
        discoveredClues.clear();
        rollingSummary = "";
        turnCounter = 0;
    }

    /** Renders the rolling summary, confirmed clues, and recent turns for the GM prompt. */
    public synchronized String formatForPrompt() {
        if (rollingSummary.isBlank() && recentTurns.isEmpty() && discoveredClues.isEmpty()) {
            return "No prior turns recorded.";
        }
        StringBuilder sb = new StringBuilder();
        if (!rollingSummary.isBlank()) {
            sb.append("Earlier Summary: ").append(rollingSummary).append("\n");
        }
        if (!discoveredClues.isEmpty()) {
            sb.append("Confirmed Clues: ").append(String.join("; ", discoveredClues)).append("\n");
        }
        for (TurnEntry entry : recentTurns) {
            sb.append(entry.formatLine()).append("\n");
        }
        return sb.toString().trim();
    }

    /** Converts mutable in-memory turn history into an immutable {@link game.model.NarrativeMemory} save DTO. */
    public synchronized game.model.NarrativeMemory toSaveSnapshot() {
        List<String> serializedTurns = recentTurns.stream()
                .map(TurnEntry::formatLine)
                .toList();
        return new game.model.NarrativeMemory(rollingSummary, serializedTurns, discoveredClues);
    }

    /** Rebuilds live memory from a loaded save snapshot, retaining up to {@value #DEFAULT_MAX_TURNS} turns. */
    public static NarrativeMemory fromSaveSnapshot(game.model.NarrativeMemory snapshot) {
        NarrativeMemory memory = new NarrativeMemory(DEFAULT_MAX_TURNS);
        if (snapshot == null) {
            return memory;
        }
        memory.setRollingSummary(snapshot.rollingSummary());
        snapshot.discoveredClues().forEach(memory::addClue);
        List<String> turns = snapshot.recentTurns();
        int start = Math.max(0, turns.size() - DEFAULT_MAX_TURNS);
        for (int i = start; i < turns.size(); i++) {
            memory.recordTurn("(restored)", turns.get(i), "");
        }
        return memory;
    }
}
