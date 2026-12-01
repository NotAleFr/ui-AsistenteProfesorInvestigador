package mx.unison.assistant.service;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import mx.unison.assistant.data.AlertaDAO;
import mx.unison.assistant.data.DatabaseBackup;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.data.DatabaseMigrator;
import mx.unison.assistant.data.DocumentoDAO;
import mx.unison.assistant.data.EvidenciaDAO;
import mx.unison.assistant.data.PlanAcademicoDAO;
import mx.unison.assistant.data.UsuarioDAO;
import mx.unison.assistant.model.AlertaItem;
import mx.unison.assistant.model.ArchivosConcentrado;

class BackupServiceTest {
    private static final String ATTACHMENT = "archivos_adjuntos/otros/acta.pdf";
    private static final String DELIVERED_EVIDENCE = "Actividad entregada";
    private static final String ATTACHMENT_CONTENT = "Contenido del adjunto";
    private static final String PASSWORD = "claveDePrueba";
    private static final String ZIP_LIMIT_MESSAGE = "El respaldo excede el límite de tamaño o de archivos.";

    @TempDir
    Path tempDir;
    private Path database;
    private Path attachments;
    private Path attachment;
    private DocumentoService documents;
    private final UsuarioDAO users = new UsuarioDAO();
    private AlertaService alerts;
    private AuthService auth;
    private BackupService backups;
    private ReporteService reports;

    @BeforeEach
    void setUp() throws Exception {
        database = tempDir.resolve("datos/base_datos.db");
        attachments = database.resolveSibling("archivos_adjuntos");
        attachment = database.getParent().resolve(ATTACHMENT);
        DatabaseConnection.setDbFilePath(database.toString());
        documents = new DocumentoService(new DocumentoDAO(), attachments.toString());
        EvidenciaDAO evidenceDAO = new EvidenciaDAO();
        alerts = new AlertaService(evidenceDAO, new AlertaDAO());
        auth = new AuthService(users);
        backups = new BackupService(documents, alerts, users);
        reports = new ReporteService(evidenceDAO, new PlanAcademicoDAO(), documents, auth);
        seedData();
    }

    @AfterEach
    void tearDown() {
        DatabaseConnection.setDbFilePath(null);
    }

    @Test
    void restoresAccountDataAttachmentsAndUnreadAlertsAndExportsAnnualReport() throws Exception {
        auth.register("Ana Morales", "ana", PASSWORD.toCharArray(), PASSWORD.toCharArray());
        Path backup = tempDir.resolve("respaldo.zip");
        backups.exportPackage(backup);
        try (ZipFile zip = new ZipFile(backup.toFile())) {
            assertNotNull(zip.getEntry(ATTACHMENT));
            Properties manifest = new Properties();
            try (var manifestInput = zip.getInputStream(zip.getEntry("manifest.properties"))) {
                manifest.load(manifestInput);
            }
            assertEquals(Integer.toString(DatabaseMigrator.LATEST_SCHEMA_VERSION), manifest.getProperty("schemaVersion"));
            assertEquals("1", manifest.getProperty("fileCount"));
            assertNotNull(Instant.parse(manifest.getProperty("exportedAt")));
        }

        AlertaItem alert = alerts.getAlertItems("2026-1").getFirst();
        alerts.markAlertAsRead(alert.clave());
        assertFalse(alerts.refreshAlertItems("2026-1").contains(alert));
        new AjustesService(documents).deleteAll();
        assertFalse(Files.exists(attachment));
        assertTrue(reports.getAnnualReport(2026).isEmpty());

        assertFalse(backups.importPackage(backup).userChanged());

        assertTrue(auth.login("ana", PASSWORD.toCharArray()));
        assertEquals(DELIVERED_EVIDENCE, reports.getAnnualReport(2026).getFirst().getTitulo());
        assertEquals(ATTACHMENT_CONTENT, Files.readString(attachment));
        assertTrue(alerts.refreshAlertItems("2026-1").contains(alert));
        ArchivosConcentrado export = reports.exportAnnualReport(2026, tempDir.resolve("anual.pdf"));
        assertTrue(Files.size(export.getArchivoPrincipal()) > 0);
        try (ZipFile exportedAttachments = new ZipFile(export.getArchivoZip().toFile())) {
            assertEquals(1, exportedAttachments.size());
            try (var input = exportedAttachments.getInputStream(exportedAttachments.entries().nextElement())) {
                assertEquals(ATTACHMENT_CONTENT, new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
        }
    }

    @Test
    void reportsCredentialChangesAndRestoresPreviousLogin() throws Exception {
        auth.register("Ana Morales", "ana", PASSWORD.toCharArray(), PASSWORD.toCharArray());
        Path backup = tempDir.resolve("respaldo.zip");
        backups.exportPackage(backup);
        String differentPassword = "otraClave";
        auth.changePassword(PASSWORD.toCharArray(), differentPassword.toCharArray(), differentPassword.toCharArray());

        assertTrue(backups.importPackage(backup).userChanged());
        assertFalse(auth.login("ana", differentPassword.toCharArray()));
        assertTrue(auth.login("ana", PASSWORD.toCharArray()));
    }

    @Test
    void migratesVersionThreeCopyBeforeInstallingIt() throws Exception {
        Path snapshot = snapshot();
        execute(snapshot, "DROP TABLE Usuario");
        execute(snapshot, "PRAGMA user_version = 3");
        Path backup = writePackage(snapshot, 3, ATTACHMENT);
        auth.register("Ana Morales", "ana", PASSWORD.toCharArray(), PASSWORD.toCharArray());

        assertTrue(backups.importPackage(backup).userChanged());

        try (Connection connection = DatabaseConnection.getConnection()) {
            assertEquals(DatabaseMigrator.LATEST_SCHEMA_VERSION, DatabaseMigrator.readSchemaVersion(connection));
        }
        assertFalse(auth.hasUser());
        assertLocalDataIntact();
    }

    @ParameterizedTest
    @ValueSource(strings = {"archivos_adjuntos/../fuera.pdf", "/absoluta.pdf", "C:/absoluta.pdf"})
    void rejectsUnsafeZipEntriesAndKeepsLocalData(String entryName) throws Exception {
        assertThrows(IOException.class, () -> backups.importPackage(writePackage(snapshot(), DatabaseMigrator.LATEST_SCHEMA_VERSION, entryName)));
        assertLocalDataIntact();
        assertFalse(Files.exists(database.resolveSibling("fuera.pdf")));
    }

    @Test
    void rejectsDuplicateZipPathsIgnoringCase() throws Exception {
        Path zipFile = tempDir.resolve("duplicado.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(zipFile))) {
            zip.putNextEntry(new ZipEntry(ATTACHMENT));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("archivos_adjuntos/otros/ACTA.pdf"));
            zip.closeEntry();
        }

        IOException failure = assertThrows(IOException.class, () -> backups.importPackage(zipFile));
        assertEquals("El respaldo contiene rutas duplicadas.", failure.getMessage());
        assertLocalDataIntact();
    }

    @Test
    void rejectsZipWithTooManyEntries() throws Exception {
        Path zipFile = tempDir.resolve("demasiadas-entradas.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(zipFile))) {
            for (int index = 0; index < 50_001; index++) {
                zip.putNextEntry(new ZipEntry("archivos_adjuntos/carpeta-" + index + "/"));
                zip.closeEntry();
            }
        }

        IOException failure = assertThrows(IOException.class, () -> backups.importPackage(zipFile));
        assertEquals(ZIP_LIMIT_MESSAGE, failure.getMessage());
        assertLocalDataIntact();
    }

    @Test
    void rejectsOversizedManifestAfterDecompression() throws Exception {
        Path zipFile = tempDir.resolve("manifiesto-grande.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(zipFile))) {
            zip.putNextEntry(new ZipEntry("manifest.properties"));
            zip.write(new byte[64 * 1024 + 1]);
            zip.closeEntry();
        }

        IOException failure = assertThrows(IOException.class, () -> backups.importPackage(zipFile));
        assertEquals(ZIP_LIMIT_MESSAGE, failure.getMessage());
        assertLocalDataIntact();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PasswordHash = '%'", "PasswordSalt = 'AA=='", "RecoveryCodeHash = 'AA=='",
            "RecoveryCodeSalt = '%'", "PasswordIterations = 209999", "PasswordIterations = 2000001",
            "PasswordIterations = 4295177296", "FechaCreacion = 'fecha inválida'",
            "NombreCompleto = '   '", "NombreUsuario = ''"})
    void rejectsInvalidUserAndKeepsLocalData(String change) throws Exception {
        auth.register("Ana Morales", "ana", PASSWORD.toCharArray(), PASSWORD.toCharArray());
        var localUser = auth.getCurrentUser();
        var localCredentials = users.findCredentials();
        Path snapshot = snapshot();
        execute(snapshot, "UPDATE Usuario SET " + change + " WHERE IdUsuario = 1");
        Path backup = writePackage(snapshot, DatabaseMigrator.LATEST_SCHEMA_VERSION, ATTACHMENT);

        IOException failure = assertThrows(IOException.class, () -> backups.importPackage(backup));
        assertTrue(failure.getMessage().contains("cuenta del respaldo"));
        assertEquals(localUser, auth.getCurrentUser());
        assertEquals(localCredentials, users.findCredentials());
        assertLocalDataIntact();
    }

    @Test
    void rejectsUserTableWithNonmatchingDefinition() throws Exception {
        Path snapshot = snapshot();
        execute(snapshot, "ALTER TABLE Usuario ADD COLUMN CampoExtra TEXT");
        Path backup = writePackage(snapshot, DatabaseMigrator.LATEST_SCHEMA_VERSION, ATTACHMENT);

        IOException failure = assertThrows(IOException.class, () -> backups.importPackage(backup));
        assertTrue(failure.getMessage().contains("definición de la tabla Usuario"));
        assertLocalDataIntact();
    }

    @Test
    void replacesPreviousDatabaseBackupsWithImportedData() throws Exception {
        Path packageFile = tempDir.resolve("respaldo.zip");
        backups.exportPackage(packageFile);
        execute(database, "UPDATE Evidencia SET Titulo = 'Nombre local' WHERE IdEvidencia = 1");
        Path previousBackup = DatabaseConnection.createBackup();
        Path olderBackup = Files.copy(previousBackup, previousBackup.resolveSibling("anterior.bak"));

        backups.importPackage(packageFile);

        List<Path> currentBackups = DatabaseConnection.listBackups();
        assertEquals(1, currentBackups.size());
        assertFalse(currentBackups.contains(previousBackup));
        assertFalse(Files.exists(olderBackup));
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + currentBackups.getFirst());
             Statement statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT Titulo FROM Evidencia WHERE IdEvidencia = 1")) {
            assertTrue(rows.next());
            assertEquals(DELIVERED_EVIDENCE, rows.getString(1));
        }
        assertLocalDataIntact();
    }

    @ParameterizedTest
    @ValueSource(strings = {"archivos_adjuntos/../fuera.pdf", "../fuera.pdf", "/absoluta.pdf", "C:\\absoluta.pdf"})
    void rejectsUnsafeDocumentRowsAndKeepsLocalData(String storedPath) throws Exception {
        Path snapshot = snapshot();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + snapshot);
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO Documento (RutaAlmacenamiento, NombreOriginal, TamanoBytes, SHA256, IdEvidencia) "
                     + "VALUES (?, 'ruido.pdf', 1, ?, 1)")) {
            statement.setString(1, storedPath);
            statement.setString(2, "0".repeat(64));
            statement.executeUpdate();
        }
        assertThrows(IOException.class, () -> backups.importPackage(writePackage(snapshot, DatabaseMigrator.LATEST_SCHEMA_VERSION, ATTACHMENT)));
        assertLocalDataIntact();
    }

    @Test
    void rejectsFutureSchemaAndKeepsLocalData() throws Exception {
        Path snapshot = snapshot();
        int futureVersion = DatabaseMigrator.LATEST_SCHEMA_VERSION + 1;
        execute(snapshot, "PRAGMA user_version = " + futureVersion);

        IOException failure = assertThrows(IOException.class,
                () -> backups.importPackage(writePackage(snapshot, futureVersion, ATTACHMENT)));
        assertTrue(failure.getMessage().contains("versión más reciente"));
        assertLocalDataIntact();
    }

    @Test
    void rejectsCorruptDatabaseEvenWhenItsChecksumMatchesAndKeepsLocalData() throws Exception {
        Path corruptDatabase = Files.writeString(tempDir.resolve("corrupta.db"), "Este archivo no es una base de datos.");
        Path backup = writePackage(corruptDatabase, DatabaseMigrator.LATEST_SCHEMA_VERSION, ATTACHMENT);

        assertThrows(SQLException.class, () -> backups.importPackage(backup));
        assertLocalDataIntact();
    }

    @Test
    void rejectsMissingRequiredColumnsAndKeepsLocalData() throws Exception {
        Path snapshot = snapshot();
        execute(snapshot, "ALTER TABLE Documento DROP COLUMN FechaSubida");

        assertThrows(IOException.class, () -> backups.importPackage(writePackage(snapshot, DatabaseMigrator.LATEST_SCHEMA_VERSION, ATTACHMENT)));
        assertLocalDataIntact();
    }

    @Test
    void rejectsUnrecognizedTriggersAndKeepsLocalData() throws Exception {
        Path snapshot = snapshot();
        execute(snapshot, """
                CREATE TRIGGER trigger_de_prueba AFTER INSERT ON Alertas BEGIN
                    SELECT 1;
                END
                """);

        assertThrows(IOException.class, () -> backups.importPackage(writePackage(snapshot, DatabaseMigrator.LATEST_SCHEMA_VERSION, ATTACHMENT)));
        assertLocalDataIntact();
    }

    @Test
    void restoresOriginalDatabaseAndAttachmentsIfRefreshFailsAfterInstallation() throws Exception {
        Path backup = tempDir.resolve("respaldo.zip");
        backups.exportPackage(backup);
        execute(database, "UPDATE Evidencia SET Titulo = 'Nombre local' WHERE IdEvidencia = 1");
        Files.writeString(attachment, "Adjunto local");
        byte[] before = Files.readAllBytes(database);
        AlertaService failingAlerts = new AlertaService(new EvidenciaDAO(), new AlertaDAO()) {
            @Override
            public List<String> checkAlerts() throws SQLException {
                super.checkAlerts();
                throw new SQLException("Error de prueba al recalcular alertas.");
            }
        };

        assertThrows(SQLException.class, () -> new BackupService(documents, failingAlerts, users).importPackage(backup));

        assertArrayEquals(before, Files.readAllBytes(database));
        assertEquals("Nombre local", reports.getAnnualReport(2026).getFirst().getTitulo());
        assertEquals("Adjunto local", Files.readString(attachment));
    }

    @Test
    void refusesToExportToDirectoryAttachmentsOrDatabase() {
        assertThrows(IOException.class, () -> backups.exportPackage(tempDir));
        assertThrows(IOException.class, () -> backups.exportPackage(attachments.resolve("respaldo.zip")));
        assertThrows(IOException.class, () -> backups.exportPackage(database));
    }

    private void assertLocalDataIntact() throws Exception {
        assertEquals(DELIVERED_EVIDENCE, reports.getAnnualReport(2026).getFirst().getTitulo());
        assertEquals(ATTACHMENT_CONTENT, Files.readString(attachment));
    }

    private void seedData() throws Exception {
        Files.createDirectories(attachment.getParent());
        Files.writeString(attachment, ATTACHMENT_CONTENT);
        try (Connection connection = DatabaseConnection.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO PlanAcademico (IdPlanAcademico, NombrePlan, AnioPlan, PeriodoPlan, Estado)
                    VALUES (1, 'Plan de prueba', 2026, '2026-1', 'ACTIVO')
                    """);
            statement.execute("""
                    INSERT INTO Evidencia (IdEvidencia, Titulo, Anio, Periodo, IdTipoEvidencia, IdEstatus, IdPlanAcademico)
                    VALUES (1, '%s', 2026, '2026-1', 1,
                            (SELECT IdEstatus FROM Estatus WHERE NombreEstatus = 'Entregado'), 1),
                           (2, 'Actividad pendiente', 2026, '2026-1', 1, 1, 1)
                    """.formatted(DELIVERED_EVIDENCE));
            statement.execute("""
                    INSERT INTO Documento (RutaAlmacenamiento, NombreOriginal, TamanoBytes, SHA256, IdEvidencia)
                    VALUES ('%s', 'acta.pdf', %d, '%s', 1)
                    """.formatted(ATTACHMENT, Files.size(attachment), sha256(attachment)));
        }
    }

    private Path snapshot() throws SQLException {
        Path snapshot = tempDir.resolve("copia.db");
        DatabaseBackup.snapshot(snapshot);
        return snapshot;
    }

    private Path writePackage(Path snapshot, int version, String attachmentName) throws Exception {
        Path zipFile = tempDir.resolve("prueba.zip");
        Properties manifest = new Properties();
        manifest.setProperty("schemaVersion", Integer.toString(version));
        manifest.setProperty("dbSha256", sha256(snapshot));
        manifest.setProperty("exportedAt", Instant.now().toString());
        manifest.setProperty("fileCount", "1");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(zipFile))) {
            zip.putNextEntry(new ZipEntry("base_datos.db"));
            Files.copy(snapshot, zip);
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("manifest.properties"));
            manifest.store(zip, null);
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(attachmentName));
            Files.copy(attachment, zip);
            zip.closeEntry();
        }
        return zipFile;
    }

    private static void execute(Path file, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static String sha256(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }
}
