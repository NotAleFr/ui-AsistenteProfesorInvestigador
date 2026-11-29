package mx.unison.assistant.data;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

public final class AppPaths {

    public static final String DATA_DIR_PROPERTY = "asistente.dataDir";
    public static final String ATTACHMENTS_DIRECTORY = "archivos_adjuntos";
    static final String APP_DIRECTORY = "AsistenteProfesor";

    private AppPaths() {
    }

    // -Dasistente.dataDir tiene prioridad (mvn exec:java usa "."); si no, la carpeta de datos del sistema
    public static Path getDataDir() {
        String configuredDir = System.getProperty(DATA_DIR_PROPERTY);
        if (configuredDir != null && !configuredDir.isBlank()) {
            return Paths.get(configuredDir);
        }
        return resolveDefaultDataDir(System.getProperty("os.name"), System.getProperty("user.home"),
                System.getenv("LOCALAPPDATA"));
    }

    // En Windows se usa LOCALAPPDATA y no APPDATA: la carpeta roaming puede estar en red y SQLite WAL no es seguro ahí
    static Path resolveDefaultDataDir(String osName, String userHome, String localAppData) {
        String lowerOsName = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        if (lowerOsName.startsWith("mac")) {
            return Paths.get(userHome, "Library", "Application Support", APP_DIRECTORY);
        }
        if (lowerOsName.startsWith("windows")) {
            if (localAppData != null && !localAppData.isBlank()) {
                return Paths.get(localAppData, APP_DIRECTORY);
            }
            return Paths.get(userHome, "AppData", "Local", APP_DIRECTORY);
        }
        return Paths.get(userHome, ".local", "share", APP_DIRECTORY);
    }

    public static Path getDatabasePath() {
        return getDataDir().resolve("base_datos.db");
    }

    public static Path getAttachmentsDir() {
        return getDataDir().resolve(ATTACHMENTS_DIRECTORY);
    }
}
