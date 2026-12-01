package mx.unison.assistant.model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;

// La pantalla muestra 05/09/2026 y la BD guarda 2026-09-05
public class Fechas {

    // STRICT rechaza fechas que no existen, como 31/02/2026, en vez de cambiarlas a 28/02/2026.
    // En modo STRICT el año se escribe "uuuu", no "yyyy"
    static final DateTimeFormatter SCREEN =
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT);
    static final DateTimeFormatter SQLITE_TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");

    public static String toScreen(String iso) {
        if (iso == null || iso.isBlank()) {
            return "";
        }
        try {
            return LocalDate.parse(iso.trim()).format(SCREEN);
        } catch (DateTimeParseException e) {
            return iso.trim();
        }
    }

    public static String toScreen(LocalDate date) {
        if (date == null) {
            return "";
        }
        return date.format(SCREEN);
    }

    // CURRENT_TIMESTAMP de SQLite ("2026-11-30 18:05:00", en UTC) a la fecha local en pantalla
    public static String timestampToScreen(String utcTimestamp) {
        if (utcTimestamp == null || utcTimestamp.isBlank()) {
            return "";
        }
        try {
            LocalDateTime utcDateTime = LocalDateTime.parse(utcTimestamp.trim(), SQLITE_TIMESTAMP);
            LocalDate localDate = utcDateTime.atZone(ZoneOffset.UTC)
                    .withZoneSameInstant(ZoneId.systemDefault())
                    .toLocalDate();
            return toScreen(localDate);
        } catch (DateTimeParseException e) {
            return utcTimestamp;
        }
    }

    public static String toIso(String screen) {
        if (screen == null || screen.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(screen.trim(), SCREEN).toString();
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("La fecha \"" + screen.trim() + "\" no es válida. Usa el formato dd/mm/aaaa.");
        }
    }
}
