package game.model;

import java.util.Objects;

/**
 * One scheduled location and activity for an NPC during a {@link WorldClock.TimeOfDay} window.
 */
public record NpcScheduleSlot(
        WorldClock.TimeOfDay timeOfDay,
        int x,
        int y,
        int z,
        String activity
) {
    public NpcScheduleSlot {
        Objects.requireNonNull(timeOfDay, "timeOfDay must not be null");
        activity = activity == null ? "going about their business" : activity;
    }
}
