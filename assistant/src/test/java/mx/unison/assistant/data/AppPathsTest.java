package mx.unison.assistant.data;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AppPathsTest {

    private static final String USER_HOME = "home";

    @AfterEach
    void tearDown() {
        System.clearProperty(AppPaths.DATA_DIR_PROPERTY);
    }

    @Test
    void testDataDirConfiguradoTienePrioridad() {
        System.setProperty(AppPaths.DATA_DIR_PROPERTY, "datos-prueba");
        assertEquals(Paths.get("datos-prueba"), AppPaths.getDataDir());
        assertEquals(Paths.get("datos-prueba", "base_datos.db"), AppPaths.getDatabasePath());
        assertEquals(Paths.get("datos-prueba", AppPaths.ATTACHMENTS_DIRECTORY), AppPaths.getAttachmentsDir());
    }

    @Test
    void testCarpetaDeDatosEnMac() {
        Path dataDir = AppPaths.resolveDefaultDataDir("Mac OS X", USER_HOME, null);
        assertEquals(Paths.get(USER_HOME, "Library", "Application Support", "AsistenteProfesor"), dataDir);
    }

    @Test
    void testCarpetaDeDatosEnWindowsUsaLocalAppData() {
        Path dataDir = AppPaths.resolveDefaultDataDir("Windows 11", USER_HOME, "local-app-data");
        assertEquals(Paths.get("local-app-data", "AsistenteProfesor"), dataDir);
    }

    @Test
    void testCarpetaDeDatosEnWindowsSinLocalAppData() {
        Path dataDir = AppPaths.resolveDefaultDataDir("Windows 11", USER_HOME, " ");
        assertEquals(Paths.get(USER_HOME, "AppData", "Local", "AsistenteProfesor"), dataDir);
    }

    @Test
    void testCarpetaDeDatosEnLinux() {
        Path dataDir = AppPaths.resolveDefaultDataDir("Linux", USER_HOME, null);
        assertEquals(Paths.get(USER_HOME, ".local", "share", "AsistenteProfesor"), dataDir);
    }
}
