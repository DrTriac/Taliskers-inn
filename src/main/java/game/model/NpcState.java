package game.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Mutable-over-time live snapshot of an NPC's whereabouts, daily routine, and private memories.
 * Core D&amp;D {@link CharacterStats} remain fixed; coordinates, activity, and memories evolve.
 */
public record NpcState(
        String id,
        String name,
        String archetype,
        CharacterStats stats,
        int gentleman,
        int x,
        int y,
        int z,
        String currentActivity,
        List<NpcScheduleSlot> schedule,
        List<String> recentMemories
) {
    public static final int MAX_MEMORIES = 6;

    public NpcState {
        Objects.requireNonNull(id, "NpcState id must not be null");
        Objects.requireNonNull(name, "NpcState name must not be null");
        archetype = archetype == null ? "" : archetype;
        stats = stats == null ? CharacterStats.DEFAULT_AVERAGE : stats;
        if (gentleman < 0 || gentleman > 100) {
            throw new IllegalArgumentException("NPC gentleman must be between 0 and 100: " + gentleman);
        }
        currentActivity = currentActivity == null ? "" : currentActivity;
        schedule = schedule == null ? List.of() : List.copyOf(schedule);
        recentMemories = clampMemories(recentMemories);
    }

    /** Creates a live NPC state initialized from a fixed {@link NpcProfile} template. */
    public static NpcState fromProfile(
            NpcProfile profile,
            int x,
            int y,
            int z,
            String initialActivity,
            List<NpcScheduleSlot> schedule
    ) {
        Objects.requireNonNull(profile, "profile must not be null");
        return new NpcState(
                profile.id(),
                profile.name(),
                profile.archetype(),
                profile.stats(),
                profile.gentleman(),
                x, y, z,
                initialActivity,
                schedule,
                List.of()
        );
    }

    public NpcState withLocationAndActivity(int newX, int newY, int newZ, String newActivity) {
        return new NpcState(
                id, name, archetype, stats, gentleman,
                newX, newY, newZ, newActivity, schedule, recentMemories
        );
    }

    /** Appends a memory/rumour to this NPC's bounded private ring buffer. */
    public NpcState withMemoryAdded(String memory) {
        if (memory == null || memory.isBlank()) {
            return this;
        }
        String trimmed = memory.trim();
        if (!recentMemories.isEmpty() && recentMemories.getLast().equals(trimmed)) {
            return this;
        }
        List<String> updated = new ArrayList<>(recentMemories);
        updated.add(trimmed);
        return new NpcState(
                id, name, archetype, stats, gentleman,
                x, y, z, currentActivity, schedule, updated
        );
    }

    /** Looks up the scheduled slot for the given time of day, if configured. */
    public Optional<NpcScheduleSlot> scheduledFor(WorldClock.TimeOfDay timeOfDay) {
        if (timeOfDay == null) {
            return Optional.empty();
        }
        return schedule.stream()
                .filter(slot -> slot.timeOfDay() == timeOfDay)
                .findFirst();
    }

    public boolean isAt(int targetX, int targetY, int targetZ) {
        return x == targetX && y == targetY && z == targetZ;
    }

    private static List<String> clampMemories(List<String> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        int start = Math.max(0, source.size() - MAX_MEMORIES);
        return List.copyOf(source.subList(start, source.size()));
    }
}
