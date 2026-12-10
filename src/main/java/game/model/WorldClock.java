package game.model;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Objects;

/**
 * Immutable in-game clock tracking Victorian London date/time and coarse time-of-day blocks
 * for NPC schedules and off-screen world simulation.
 */
public record WorldClock(LocalDateTime dateTime) {

    public static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    public static final LocalDateTime INITIAL_DATE_TIME = LocalDateTime.of(1888, 11, 9, 22, 15);

    /** Coarse daily periods governing NPC locations and routines. */
    public enum TimeOfDay {
        MORNING,    // 06:00 - 11:59
        AFTERNOON,  // 12:00 - 17:59
        EVENING,    // 18:00 - 21:59
        LATE_NIGHT  // 22:00 - 05:59
    }

    public WorldClock {
        Objects.requireNonNull(dateTime, "dateTime must not be null");
    }

    /** Returns the campaign's starting timestamp: {@code 1888-11-09 22:15}. */
    public static WorldClock initial() {
        return new WorldClock(INITIAL_DATE_TIME);
    }

    /** Parses a formatted timestamp string, falling back to {@link #initial()} if blank or invalid. */
    public static WorldClock parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return initial();
        }
        try {
            return new WorldClock(LocalDateTime.parse(raw.trim(), FORMATTER));
        } catch (DateTimeParseException ignored) {
            return initial();
        }
    }

    /** Returns a new clock advanced by the given number of minutes (non-negative). */
    public WorldClock advanceMinutes(int minutes) {
        if (minutes < 0) {
            throw new IllegalArgumentException("minutes must not be negative: " + minutes);
        }
        return new WorldClock(dateTime.plusMinutes(minutes));
    }

    public int hour() {
        return dateTime.getHour();
    }

    public TimeOfDay timeOfDay() {
        int hour = dateTime.getHour();
        if (hour >= 6 && hour < 12) {
            return TimeOfDay.MORNING;
        }
        if (hour >= 12 && hour < 18) {
            return TimeOfDay.AFTERNOON;
        }
        if (hour >= 18 && hour < 22) {
            return TimeOfDay.EVENING;
        }
        return TimeOfDay.LATE_NIGHT;
    }

    public String formatted() {
        return dateTime.format(FORMATTER);
    }
}
