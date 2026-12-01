package mx.unison.assistant.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseMigratorTest {

    // Copia de db_schema.sql antes de agregar PRAGMA user_version
    private static final String SCHEMA_V0 = "/db/db_schema_v0.sql";

    @TempDir
    Path tempDir;

    @AfterEach
    void tearDown() {
        DatabaseConnection.setDbFilePath(null);
    }

    @Test
    void testCheckHealthMigraUnaBaseV0ConRespaldoPrevio() throws Exception {
        Path baseV0 = crearBaseV0(tempDir.resolve("v0/asistente.db"));
        DatabaseConnection.setDbFilePath(baseV0.toString());

        assertEquals(DatabaseConnection.HealthStatus.OK, DatabaseConnection.checkHealth().status());

        assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION, versionDe(baseV0));
        List<Path> respaldosPrevios = respaldosPreMigracion(baseV0);
        assertEquals(1, respaldosPrevios.size());
        assertTrue(respaldosPrevios.getFirst().getFileName().toString().startsWith("pre-migration-v0-"));
        assertEquals(0, versionDe(respaldosPrevios.getFirst()));
        // El respaldo previo no cuenta como respaldo .bak de la aplicación
        assertTrue(DatabaseConnection.listBackups().isEmpty());
    }

    @Test
    void testGetConnectionMigraUnaBaseV0() throws Exception {
        Path baseV0 = crearBaseV0(tempDir.resolve("v0/asistente.db"));
        DatabaseConnection.setDbFilePath(baseV0.toString());

        try (Connection conn = DatabaseConnection.getConnection()) {
            assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION, DatabaseMigrator.readSchemaVersion(conn));
        }
        assertEquals(1, respaldosPreMigracion(baseV0).size());
    }

    @Test
    void testBaseV0MigradaTieneElMismoEsquemaQueUnaBaseNueva() throws Exception {
        Path baseV0 = crearBaseV0(tempDir.resolve("v0/asistente.db"));
        try (Connection conn = abrir(baseV0)) {
            DatabaseMigrator.migrateIfNeeded(conn);
        }
        Path baseNueva = crearBaseNueva(tempDir.resolve("nueva/asistente.db"));

        assertEquals(esquemaDe(baseNueva), esquemaDe(baseV0));
        assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION, versionDe(baseV0));
    }

    @Test
    void testBaseV1MigradaTieneElMismoEsquemaQueUnaBaseNueva() throws Exception {
        Path baseV1 = crearBaseV1(tempDir.resolve("v1/asistente.db"));
        try (Connection conn = abrir(baseV1)) {
            DatabaseMigrator.migrateIfNeeded(conn);
        }
        Path baseNueva = crearBaseNueva(tempDir.resolve("nueva/asistente.db"));

        assertEquals(esquemaDe(baseNueva), esquemaDe(baseV1));
        assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION, versionDe(baseV1));
        assertTrue(respaldosPreMigracion(baseV1).getFirst().getFileName().toString().startsWith("pre-migration-v1-"));
    }

    @Test
    void testBaseV2MigradaTieneElMismoEsquemaYReglasQueUnaBaseNueva() throws Exception {
        Path baseV2 = crearBaseV2(tempDir.resolve("v2/asistente.db"));
        try (Connection conn = abrir(baseV2)) {
            DatabaseMigrator.migrateIfNeeded(conn);
        }
        Path baseNueva = crearBaseNueva(tempDir.resolve("nueva/asistente.db"));

        assertEquals(esquemaDe(baseNueva), esquemaDe(baseV2));
        assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION, versionDe(baseV2));
        assertEquals(reglasDeAcreditacion(baseNueva), reglasDeAcreditacion(baseV2));
        assertTrue(respaldosPreMigracion(baseV2).getFirst().getFileName().toString().startsWith("pre-migration-v2-"));
    }

    @Test
    void testMigracionV3ConservaEvidenciasYDocumentos() throws Exception {
        Path baseV2 = crearBaseV2(tempDir.resolve("v2/asistente.db"));
        try (Connection conn = abrir(baseV2);
             Statement stmt = conn.createStatement()) {
            stmt.execute("INSERT INTO PlanAcademico (IdPlanAcademico, NombrePlan, AnioPlan, PeriodoPlan, Estado) "
                    + "VALUES (1, 'Plan', 2026, '2026-2', 'ACTIVO')");
            // El tipo 82 (O.1) no usará acreditación, pero el valor guardado no debe cambiar
            stmt.execute("INSERT INTO Evidencia (IdEvidencia, Titulo, Anio, Periodo, IdTipoEvidencia, "
                    + "IdAcreditacion, IdPlanAcademico) VALUES (1, 'Otra', 2026, '2026-2', 82, 4, 1)");
            stmt.execute("INSERT INTO Documento (RutaAlmacenamiento, NombreOriginal, TamanoBytes, SHA256, IdEvidencia) "
                    + "VALUES ('Otros/a.pdf', 'a.pdf', 10, '" + "a".repeat(64) + "', 1)");
        }

        try (Connection conn = abrir(baseV2)) {
            DatabaseMigrator.migrateIfNeeded(conn);
        }

        try (Connection conn = abrir(baseV2);
             Statement stmt = conn.createStatement()) {
            try (ResultSet rs = stmt.executeQuery("SELECT IdAcreditacion FROM Evidencia WHERE IdEvidencia = 1")) {
                assertEquals(4, rs.getInt(1));
            }
            try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM Documento")) {
                assertEquals(1, rs.getInt(1));
            }
        }
    }

    @Test
    void testSemillaDeAcreditacionesPermitidas() throws Exception {
        Path baseNueva = crearBaseNueva(tempDir.resolve("nueva/asistente.db"));
        List<String> todas = List.of("Pendiente", "En revisión", "Aceptado", "Publicado");

        // Editoriales de Productividad Docente y tipos de Investigación
        for (String clave : List.of("I.1.1.6", "I.1.1.8", "I.1.1.9", "I.1.1.10", "I.1.1.11",
                "I.2.4.1", "I.2.4.2", "I.2.4.5", "I.2.7.1")) {
            assertEquals(todas, acreditacionesDe(baseNueva, clave), clave);
        }
        // Resto de Investigación
        for (String clave : List.of("I.2.1", "I.2.4.3", "I.2.5.2", "I.2.7.2", "I.2.11")) {
            assertEquals(todas, acreditacionesDe(baseNueva, clave), clave);
        }
        // Sin acreditación: resto de Productividad Docente, Tutoría, Cuerpos Colegiados y Otras evidencias
        try (Connection conn = abrir(baseNueva);
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM TipoAcreditacionPermitida tap "
                     + "JOIN TipoEvidencia t ON t.IdTipoEvidencia = tap.IdTipoEvidencia "
                     + "JOIN Categoria c ON c.IdCategoria = t.IdCategoria "
                     + "WHERE c.ClaveCategoria IN ('I.3', 'I.4', 'O.1') OR t.ClaveTipoEvidencia = 'I.1.1.1'")) {
            assertEquals(0, rs.getInt(1));
        }
    }

    @Test
    void testMigracionV5AgregaPublicadoALosTiposDeInvestigacion() throws Exception {
        Path baseV4 = crearBaseNueva(tempDir.resolve("v4/asistente.db"));
        List<String> reglasDeLaSemilla = reglasDeAcreditacion(baseV4);
        try (Connection conn = abrir(baseV4); Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("""
                    DELETE FROM TipoAcreditacionPermitida
                    WHERE IdAcreditacion = (SELECT IdAcreditacion FROM Acreditacion WHERE NombreAcreditacion = 'Publicado')
                      AND IdTipoEvidencia IN (SELECT t.IdTipoEvidencia FROM TipoEvidencia t
                          JOIN Categoria c ON c.IdCategoria = t.IdCategoria WHERE c.ClaveCategoria = 'I.2')
                    """);
        }
        cambiarVersion(baseV4, 4);
        assertEquals(List.of("Pendiente", "En revisión", "Aceptado"), acreditacionesDe(baseV4, "I.2.5.2"));

        try (Connection conn = abrir(baseV4)) {
            DatabaseMigrator.migrateIfNeeded(conn);
        }

        assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION, versionDe(baseV4));
        assertEquals(reglasDeLaSemilla, reglasDeAcreditacion(baseV4));
    }

    @Test
    void testRestaurarCatalogoYRestablecerConservanLasReglas() throws Exception {
        Path baseNueva = crearBaseNueva(tempDir.resolve("nueva/asistente.db"));
        List<String> reglasOriginales = reglasDeAcreditacion(baseNueva);
        DatabaseConnection.setDbFilePath(baseNueva.toString());

        DatabaseConnection.restoreDefaultCatalog();
        assertEquals(reglasOriginales, reglasDeAcreditacion(baseNueva));
        DatabaseConnection.resetFullDatabase();
        assertEquals(reglasOriginales, reglasDeAcreditacion(baseNueva));
    }

    @Test
    void testMigracionV2ConvierteActivoEnEstadoYConservaRegistros() throws Exception {
        Path baseV0 = crearBaseV0(tempDir.resolve("v0/asistente.db"));
        try (Connection conn = abrir(baseV0);
             Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA foreign_keys = ON");
            stmt.execute("INSERT INTO PlanAcademico (IdPlanAcademico, NombrePlan, AnioPlan, PeriodoPlan, Activo) "
                    + "VALUES (1, 'Plan activo', 2026, '2026-2', 1), (2, 'Plan borrador', 2026, '2026-1', 0), "
                    + "(5, 'Plan borrado', 2026, '2026-1', 0)");
            stmt.execute("DELETE FROM PlanAcademico WHERE IdPlanAcademico = 5");
            stmt.execute("INSERT INTO Evidencia (Titulo, Anio, Periodo, IdTipoEvidencia, IdPlanAcademico) "
                    + "VALUES ('Registro activo', 2026, '2026-2', 1, 1), ('Registro borrador', 2026, '2026-1', 1, 2)");
        }

        try (Connection conn = abrir(baseV0)) {
            DatabaseMigrator.migrateIfNeeded(conn);
        }

        try (Connection conn = abrir(baseV0);
             Statement stmt = conn.createStatement()) {
            try (ResultSet rs = stmt.executeQuery("SELECT IdPlanAcademico, Estado, EsPlantilla, IdPlanOrigen, "
                    + "FechaCreacion, FechaModificacion FROM PlanAcademico ORDER BY IdPlanAcademico")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt("IdPlanAcademico"));
                assertEquals("ACTIVO", rs.getString("Estado"));
                assertEquals(0, rs.getInt("EsPlantilla"));
                rs.getInt("IdPlanOrigen");
                assertTrue(rs.wasNull());
                assertFalse(rs.getString("FechaCreacion").isBlank());
                assertFalse(rs.getString("FechaModificacion").isBlank());
                assertTrue(rs.next());
                assertEquals(2, rs.getInt("IdPlanAcademico"));
                assertEquals("BORRADOR", rs.getString("Estado"));
                assertFalse(rs.next());
            }
            try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM Evidencia")) {
                assertEquals(2, rs.getInt(1));
            }
            try (ResultSet rs = stmt.executeQuery("PRAGMA foreign_key_check")) {
                assertFalse(rs.next());
            }
            // El contador AUTOINCREMENT no regresa a un ID ya usado por un plan borrado
            stmt.execute("INSERT INTO PlanAcademico (NombrePlan, AnioPlan, PeriodoPlan) VALUES ('Nuevo', 2026, '2026-2')");
            try (ResultSet rs = stmt.executeQuery("SELECT MAX(IdPlanAcademico) FROM PlanAcademico")) {
                assertEquals(6, rs.getInt(1));
            }
        }
    }

    @Test
    void testMigracionV2DejaLasLlavesForaneasEncendidas() throws Exception {
        Path baseV0 = crearBaseV0(tempDir.resolve("v0/asistente.db"));
        DatabaseConnection.setDbFilePath(baseV0.toString());

        try (Connection conn = DatabaseConnection.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("PRAGMA foreign_keys")) {
            assertEquals(1, rs.getInt(1));
        }
        try (Connection conn = abrir(baseV0);
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT sql FROM sqlite_master WHERE name = 'Evidencia'")) {
            // La llave foránea de Evidencia sigue apuntando a PlanAcademico tras reconstruirla
            assertTrue(rs.getString(1).contains("REFERENCES PlanAcademico (IdPlanAcademico)"));
            assertFalse(rs.getString(1).contains("PlanAcademico_v1"));
        }
    }

    @Test
    void testMigrarDosVecesNoCreaOtroRespaldo() throws Exception {
        Path baseV0 = crearBaseV0(tempDir.resolve("v0/asistente.db"));
        try (Connection conn = abrir(baseV0)) {
            DatabaseMigrator.migrateIfNeeded(conn);
            DatabaseMigrator.migrateIfNeeded(conn);
        }
        try (Connection conn = abrir(baseV0)) {
            DatabaseMigrator.migrateIfNeeded(conn);
        }

        assertEquals(1, respaldosPreMigracion(baseV0).size());
        assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION, versionDe(baseV0));
    }

    @Test
    void testBaseNuevaNoCreaRespaldoPrevio() throws Exception {
        Path baseNueva = crearBaseNueva(tempDir.resolve("nueva/asistente.db"));

        assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION, versionDe(baseNueva));
        assertTrue(respaldosPreMigracion(baseNueva).isEmpty());
    }

    @Test
    void testRechazaUnaBaseDeVersionMasReciente() throws Exception {
        Path baseFutura = crearBaseNueva(tempDir.resolve("futura/asistente.db"));
        cambiarVersion(baseFutura, DatabaseMigrator.LATEST_SCHEMA_VERSION + 1);

        try (Connection conn = abrir(baseFutura)) {
            SQLException error = assertThrows(SQLException.class, () -> DatabaseMigrator.migrateIfNeeded(conn));
            assertTrue(error.getMessage().contains("versión más reciente"));
        }

        DatabaseConnection.setDbFilePath(baseFutura.toString());
        DatabaseConnection.HealthResult resultadoSalud = DatabaseConnection.checkHealth();
        assertEquals(DatabaseConnection.HealthStatus.NEWER_VERSION, resultadoSalud.status());
        assertTrue(resultadoSalud.message().contains("versión más reciente"));
        assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION + 1, versionDe(baseFutura));
        assertTrue(respaldosPreMigracion(baseFutura).isEmpty());
    }

    @Test
    void testIsValidBackupSegunLaVersionDelRespaldo() throws Exception {
        Path respaldoV0 = copiarComoRespaldo(crearBaseV0(tempDir.resolve("v0/asistente.db")), "v0.bak");
        Path respaldoV1 = copiarComoRespaldo(crearBaseV1(tempDir.resolve("v1/asistente.db")), "v1.bak");
        Path respaldoV2 = copiarComoRespaldo(crearBaseV2(tempDir.resolve("v2/asistente.db")), "v2.bak");
        Path respaldoV3 = copiarComoRespaldo(crearBaseV3(tempDir.resolve("v3/asistente.db")), "v3.bak");
        Path respaldoV4 = copiarComoRespaldo(crearBaseNueva(tempDir.resolve("v4/asistente.db")), "v4.bak");
        Path respaldoV5 = copiarComoRespaldo(crearBaseNueva(tempDir.resolve("v5/asistente.db")), "v5.bak");
        Path respaldoFuturo = copiarComoRespaldo(crearBaseNueva(tempDir.resolve("futura/asistente.db")), "futura.bak");
        cambiarVersion(respaldoV4, 4);
        cambiarVersion(respaldoFuturo, DatabaseMigrator.LATEST_SCHEMA_VERSION + 1);

        assertEquals(0, versionDe(respaldoV0));
        assertEquals(1, versionDe(respaldoV1));
        assertEquals(2, versionDe(respaldoV2));
        assertEquals(3, versionDe(respaldoV3));
        assertEquals(4, versionDe(respaldoV4));
        assertEquals(5, versionDe(respaldoV5));
        assertTrue(DatabaseConnection.isValidBackup(respaldoV0));
        assertTrue(DatabaseConnection.isValidBackup(respaldoV1));
        assertTrue(DatabaseConnection.isValidBackup(respaldoV2));
        assertTrue(DatabaseConnection.isValidBackup(respaldoV3));
        assertTrue(DatabaseConnection.isValidBackup(respaldoV4));
        assertTrue(DatabaseConnection.isValidBackup(respaldoV5));
        assertFalse(DatabaseConnection.isValidBackup(respaldoFuturo));
    }

    @Test
    void testIsValidBackupRechazaUnRespaldoSinTablas() throws Exception {
        Path respaldoIncompleto = copiarComoRespaldo(crearBaseNueva(tempDir.resolve("v1/asistente.db")), "v1.bak");
        try (Connection conn = abrir(respaldoIncompleto);
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP TABLE Alertas");
        }

        assertFalse(DatabaseConnection.isValidBackup(respaldoIncompleto));
    }

    @Test
    void testValidaLasColumnasDeTipoAcreditacionPermitida() throws Exception {
        // Respaldo v3 con la tabla, pero sin la columna IdAcreditacion
        Path respaldoV3 = copiarComoRespaldo(crearBaseV3(tempDir.resolve("v3/asistente.db")), "v3.bak");
        reemplazarTablaDeReglasSinColumnas(respaldoV3);
        assertEquals(3, versionDe(respaldoV3));
        assertFalse(DatabaseConnection.isValidBackup(respaldoV3));

        // Base v2 que ya tenía una tabla con ese nombre y otras columnas: no se migra
        Path baseV2 = crearBaseV2(tempDir.resolve("v2/asistente.db"));
        reemplazarTablaDeReglasSinColumnas(baseV2);
        try (Connection conn = abrir(baseV2)) {
            SQLException error = assertThrows(SQLException.class, () -> DatabaseMigrator.migrateIfNeeded(conn));
            assertEquals(DatabaseMigrator.INVALID_ACCREDITATION_TABLE_MESSAGE, error.getMessage());
        }
        assertEquals(2, versionDe(baseV2));
    }

    @Test
    void testMigracionV4CreaUsuarioSinCambiarPlanes() throws Exception {
        Path baseV3 = crearBaseV3(tempDir.resolve("v3/asistente.db"));
        try (Connection conn = abrir(baseV3);
             Statement statement = conn.createStatement()) {
            statement.execute("""
                    INSERT INTO PlanAcademico (NombrePlan, AnioPlan, PeriodoPlan)
                    VALUES ('Plan antes de migrar', 2026, '2026-1')
                    """);
        }
        try (Connection conn = abrir(baseV3)) {
            DatabaseMigrator.migrateIfNeeded(conn);
            assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION, DatabaseMigrator.readSchemaVersion(conn));
            assertTrue(DatabaseMigrator.hasRequiredColumnsForVersion(conn, 4));
        }
        try (Connection conn = abrir(baseV3); Statement statement = conn.createStatement()) {
            try (ResultSet rows = statement.executeQuery("SELECT NombrePlan FROM PlanAcademico")) {
                assertTrue(rows.next());
                assertEquals("Plan antes de migrar", rows.getString(1));
            }
            assertThrows(SQLException.class, () -> statement.execute("""
                    INSERT INTO Usuario (IdUsuario, NombreCompleto, NombreUsuario, PasswordHash,
                                         PasswordSalt, RecoveryCodeHash, RecoveryCodeSalt)
                    VALUES (2, 'Nombre', 'usuario', 'hash', 'salt', 'hash', 'salt')
                    """));
        }
    }

    @Test
    void testBaseV3MigradaTieneElMismoEsquemaQueUnaBaseNueva() throws Exception {
        Path baseV3 = crearBaseV3(tempDir.resolve("v3/asistente.db"));
        try (Connection connection = abrir(baseV3)) {
            DatabaseMigrator.migrateIfNeeded(connection);
        }
        Path baseNueva = crearBaseNueva(tempDir.resolve("nueva/asistente.db"));

        assertEquals(esquemaDe(baseNueva), esquemaDe(baseV3));
        assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION, versionDe(baseV3));
    }

    @Test
    void testRechazaUsuarioSinColumnasEnRespaldoYMigracion() throws Exception {
        Path baseV4 = crearBaseNueva(tempDir.resolve("v4/asistente.db"));
        try (Connection conn = abrir(baseV4);
             Statement statement = conn.createStatement()) {
            statement.execute("DROP TABLE Usuario");
            statement.execute("CREATE TABLE Usuario (IdUsuario INTEGER PRIMARY KEY) STRICT");
        }
        assertFalse(DatabaseConnection.isValidBackup(baseV4));

        cambiarVersion(baseV4, 3);
        try (Connection conn = abrir(baseV4)) {
            assertThrows(SQLException.class, () -> DatabaseMigrator.migrateIfNeeded(conn));
            assertEquals(3, DatabaseMigrator.readSchemaVersion(conn));
        }
    }

    private void reemplazarTablaDeReglasSinColumnas(Path archivoBase) throws SQLException {
        try (Connection conn = abrir(archivoBase);
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP TABLE IF EXISTS TipoAcreditacionPermitida");
            stmt.execute("CREATE TABLE TipoAcreditacionPermitida (IdTipoEvidencia INTEGER, Nombre TEXT)");
        }
    }

    @Test
    void testRechazaBaseFuturaVaciaYSinCategoriaSinSobrescribirVersion() throws Exception {
        Path baseFuturaVacia = tempDir.resolve("futura-vacia/asistente.db");
        Files.createDirectories(baseFuturaVacia.getParent());
        cambiarVersion(baseFuturaVacia, DatabaseMigrator.LATEST_SCHEMA_VERSION + 1);

        DatabaseConnection.setDbFilePath(baseFuturaVacia.toString());
        assertEquals(DatabaseConnection.HealthStatus.NEWER_VERSION, DatabaseConnection.checkHealth().status());
        assertThrows(SQLException.class, DatabaseConnection::getConnection);
        assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION + 1, versionDe(baseFuturaVacia));

        Path baseFuturaSinCategoria = tempDir.resolve("futura-sin-cat/asistente.db");
        Files.createDirectories(baseFuturaSinCategoria.getParent());
        try (Connection conn = abrir(baseFuturaSinCategoria);
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE OtraTabla (Id INTEGER PRIMARY KEY)");
            stmt.execute("PRAGMA user_version = " + (DatabaseMigrator.LATEST_SCHEMA_VERSION + 1));
        }

        DatabaseConnection.setDbFilePath(baseFuturaSinCategoria.toString());
        assertEquals(DatabaseConnection.HealthStatus.NEWER_VERSION, DatabaseConnection.checkHealth().status());
        assertThrows(SQLException.class, DatabaseConnection::getConnection);
        assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION + 1, versionDe(baseFuturaSinCategoria));
    }

    @Test
    void testRechazaVersionNegativaYNoMigraBaseV0Incompleta() throws Exception {
        Path baseNegativa = crearBaseV0(tempDir.resolve("negativa/asistente.db"));
        cambiarVersion(baseNegativa, -1);

        try (Connection conn = abrir(baseNegativa)) {
            assertThrows(SQLException.class, () -> DatabaseMigrator.migrateIfNeeded(conn));
        }
        DatabaseConnection.setDbFilePath(baseNegativa.toString());
        assertEquals(DatabaseConnection.HealthStatus.CORRUPT, DatabaseConnection.checkHealth().status());
        assertEquals(-1, versionDe(baseNegativa));
        assertTrue(respaldosPreMigracion(baseNegativa).isEmpty());

        Path baseIncompleta = crearBaseV0(tempDir.resolve("incompleta/asistente.db"));
        try (Connection conn = abrir(baseIncompleta);
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP TABLE Alertas");
        }

        DatabaseConnection.setDbFilePath(baseIncompleta.toString());
        assertEquals(DatabaseConnection.HealthStatus.CORRUPT, DatabaseConnection.checkHealth().status());
        assertEquals(0, versionDe(baseIncompleta));
        assertTrue(respaldosPreMigracion(baseIncompleta).isEmpty());

        assertThrows(SQLException.class, () -> DatabaseConnection.getConnection().close());
        assertEquals(0, versionDe(baseIncompleta));
        assertTrue(respaldosPreMigracion(baseIncompleta).isEmpty());
    }

    @Test
    void testClearBackupsBorraRespaldosYCopiasPreviasAMigrar() throws Exception {
        Path baseV0 = crearBaseV0(tempDir.resolve("limpieza/asistente.db"));
        DatabaseConnection.setDbFilePath(baseV0.toString());
        assertEquals(DatabaseConnection.HealthStatus.OK, DatabaseConnection.checkHealth().status());
        DatabaseConnection.createBackup();
        Path otroArchivo = Files.writeString(baseV0.getParent().resolve("backups/notas.txt"), "no se borra");
        assertEquals(1, respaldosPreMigracion(baseV0).size());
        assertEquals(1, DatabaseConnection.listBackups().size());

        DatabaseConnection.clearBackups();

        assertTrue(respaldosPreMigracion(baseV0).isEmpty());
        assertTrue(DatabaseConnection.listBackups().isEmpty());
        assertTrue(Files.exists(otroArchivo));
    }

    // db_data.sql ya llena TipoAcreditacionPermitida (v3): se crea solo para cargar los datos y se borra
    private Path crearBaseV0(Path archivoBase) throws IOException, SQLException {
        Files.createDirectories(archivoBase.getParent());
        try (Connection conn = abrir(archivoBase);
             Statement stmt = conn.createStatement()) {
            DatabaseConnection.executeSqlScript(conn, SCHEMA_V0);
            stmt.execute("CREATE TABLE TipoAcreditacionPermitida (IdTipoEvidencia INTEGER, IdAcreditacion INTEGER, "
                    + "PRIMARY KEY (IdTipoEvidencia, IdAcreditacion))");
            DatabaseConnection.executeSqlScript(conn, "/db/db_data.sql");
            stmt.execute("DROP TABLE TipoAcreditacionPermitida");
        }
        return archivoBase;
    }

    // La versión 2 es el esquema actual sin TipoAcreditacionPermitida
    private Path crearBaseV2(Path archivoBase) throws SQLException {
        crearBaseNueva(archivoBase);
        try (Connection conn = abrir(archivoBase);
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP TABLE Usuario");
            stmt.execute("DROP TABLE TipoAcreditacionPermitida");
            stmt.execute("PRAGMA user_version = 2");
        }
        return archivoBase;
    }

    private Path crearBaseV3(Path archivoBase) throws SQLException {
        crearBaseNueva(archivoBase);
        try (Connection conn = abrir(archivoBase);
             Statement statement = conn.createStatement()) {
            statement.execute("DROP TABLE Usuario");
            statement.execute("PRAGMA user_version = 3");
        }
        return archivoBase;
    }

    private List<String> reglasDeAcreditacion(Path archivoBase) throws SQLException {
        List<String> reglas = new ArrayList<>();
        try (Connection conn = abrir(archivoBase);
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT IdTipoEvidencia, IdAcreditacion FROM TipoAcreditacionPermitida "
                     + "ORDER BY IdTipoEvidencia, IdAcreditacion")) {
            while (rs.next()) {
                reglas.add(rs.getInt(1) + "-" + rs.getInt(2));
            }
        }
        return reglas;
    }

    private List<String> acreditacionesDe(Path archivoBase, String claveTipo) throws SQLException {
        List<String> nombres = new ArrayList<>();
        try (Connection conn = abrir(archivoBase);
             PreparedStatement stmt = conn.prepareStatement("SELECT a.NombreAcreditacion "
                     + "FROM TipoAcreditacionPermitida tap "
                     + "JOIN TipoEvidencia t ON t.IdTipoEvidencia = tap.IdTipoEvidencia "
                     + "JOIN Acreditacion a ON a.IdAcreditacion = tap.IdAcreditacion "
                     + "WHERE t.ClaveTipoEvidencia = ? ORDER BY a.IdAcreditacion")) {
            stmt.setString(1, claveTipo);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    nombres.add(rs.getString(1));
                }
            }
        }
        return nombres;
    }

    // La versión 1 solo agregó user_version al esquema v0
    private Path crearBaseV1(Path archivoBase) throws IOException, SQLException {
        crearBaseV0(archivoBase);
        cambiarVersion(archivoBase, 1);
        return archivoBase;
    }

    private Path crearBaseNueva(Path archivoBase) throws SQLException {
        DatabaseConnection.setDbFilePath(archivoBase.toString());
        try (Connection conn = DatabaseConnection.getConnection()) {
            assertTrue(conn.isValid(1));
        }
        DatabaseConnection.setDbFilePath(null);
        return archivoBase;
    }

    private Path copiarComoRespaldo(Path archivoBase, String nombreRespaldo) throws IOException, SQLException {
        Path carpetaRespaldos = Files.createDirectories(tempDir.resolve("respaldos"));
        Path respaldo = carpetaRespaldos.resolve(nombreRespaldo);
        try (Connection conn = abrir(archivoBase);
             PreparedStatement stmt = conn.prepareStatement("VACUUM INTO ?")) {
            stmt.setString(1, respaldo.toString());
            stmt.execute();
        }
        return respaldo;
    }

    private Connection abrir(Path archivoBase) throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + archivoBase);
    }

    private int versionDe(Path archivoBase) throws SQLException {
        try (Connection conn = abrir(archivoBase)) {
            return DatabaseMigrator.readSchemaVersion(conn);
        }
    }

    private void cambiarVersion(Path archivoBase, int version) throws SQLException {
        try (Connection conn = abrir(archivoBase);
             Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA user_version = " + version);
        }
    }

    private List<Path> respaldosPreMigracion(Path archivoBase) throws IOException {
        Path carpetaRespaldos = archivoBase.getParent().resolve("backups");
        List<Path> respaldos = new ArrayList<>();
        if (Files.notExists(carpetaRespaldos)) {
            return respaldos;
        }
        try (var archivos = Files.newDirectoryStream(carpetaRespaldos, "pre-migration-*")) {
            for (Path archivo : archivos) {
                respaldos.add(archivo);
            }
        }
        return respaldos;
    }

    // Una línea por objeto de sqlite_master: tipo, nombre, tabla y SQL sin espacios repetidos
    private List<String> esquemaDe(Path archivoBase) throws SQLException {
        List<String> objetos = new ArrayList<>();
        try (Connection conn = abrir(archivoBase);
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT type, name, tbl_name, sql FROM sqlite_master ORDER BY type, name")) {
            while (rs.next()) {
                objetos.add(rs.getString("type") + " | " + rs.getString("name") + " | "
                        + rs.getString("tbl_name") + " | " + normalizarSql(rs.getString("sql")));
            }
        }
        return objetos;
    }

    private String normalizarSql(String sql) {
        if (sql == null) {
            return "";
        }
        StringBuilder normalizado = new StringBuilder();
        boolean espacioPendiente = false;
        for (char caracter : sql.trim().toCharArray()) {
            if (Character.isWhitespace(caracter)) {
                espacioPendiente = true;
            } else {
                if (espacioPendiente) {
                    normalizado.append(' ');
                    espacioPendiente = false;
                }
                normalizado.append(caracter);
            }
        }
        return normalizado.toString();
    }
}
