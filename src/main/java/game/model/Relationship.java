package game.model;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Directed interpersonal relationship from one actor toward another ({@code source -> target}).
 * Kept hidden from direct UI display; revealed diegetically via NPC behaviour and gated dialogue.
 */
public record Relationship(
        int trust,
        int respect,
        int warmth,
        List<String> tags,
        List<String> recentNotes
) {
    public static final int MIN_SCORE = -100;
    public static final int MAX_SCORE = 100;
    public static final int MAX_NOTES = 4;

    public Relationship {
        trust = clamp(trust);
        respect = clamp(respect);
        warmth = clamp(warmth);
        tags = tags == null ? List.of() : List.copyOf(tags);
        recentNotes = clampNotes(recentNotes);
    }

    public static Relationship neutral() {
        return new Relationship(0, 0, 0, List.of(), List.of());
    }

    /** Applies signed deltas to trust, respect, and warmth and optionally records a private history note. */
    public Relationship adjusted(int trustDelta, int respectDelta, int warmthDelta, String note) {
        List<String> updatedNotes = new ArrayList<>(recentNotes);
        if (note != null && !note.isBlank()) {
            String trimmed = note.trim();
            if (updatedNotes.isEmpty() || !updatedNotes.getLast().equals(trimmed)) {
                updatedNotes.add(trimmed);
            }
        }
        return new Relationship(
                trust + trustDelta,
                respect + respectDelta,
                warmth + warmthDelta,
                tags,
                updatedNotes
        );
    }

    public Relationship withTag(String tag) {
        if (tag == null || tag.isBlank()) {
            return this;
        }
        Set<String> updated = new LinkedHashSet<>(tags);
        updated.add(tag.trim());
        return new Relationship(trust, respect, warmth, List.copyOf(updated), recentNotes);
    }

    /** Mean disposition across trust, respect, and warmth (-100 to +100). */
    public int overallDisposition() {
        return (trust + respect + warmth) / 3;
    }

    /**
     * Converts numeric axes into a purely qualitative impression for GM prompting
     * so raw numbers never leak to the player.
     */
    public String qualitativeImpression() {
        int overall = overallDisposition();
        if (overall >= 50) {
            return "deeply loyal and candid";
        }
        if (overall >= 20) {
            return trust >= respect ? "warm and fairly trusting" : "respectful and cooperative";
        }
        if (overall >= 5) {
            return "cautiously civil";
        }
        if (overall > -15) {
            return trust < -5 ? "guarded and reserved" : "coolly neutral";
        }
        if (overall > -45) {
            return "distrustful and unfriendly";
        }
        return "openly hostile";
    }

    private static int clamp(int value) {
        return Math.max(MIN_SCORE, Math.min(MAX_SCORE, value));
    }

    private static List<String> clampNotes(List<String> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        int start = Math.max(0, source.size() - MAX_NOTES);
        return List.copyOf(source.subList(start, source.size()));
    }
}
