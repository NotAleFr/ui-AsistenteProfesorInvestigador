package mx.unison.assistant.data;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Actualiza el esquema de una base existente a {@link #LATEST_SCHEMA_VERSION} usando
 * {@code PRAGMA user_version}. Antes de migrar guarda una copia {@code pre-migration-v<N>-<fecha>.db}
 * en la carpeta de respaldos.
 */
public final class DatabaseMigrator {

    public static final int LATEST_SCHEMA_VERSION = 5;
    static final String NEWER_VERSION_MESSAGE = "La base de datos pertenece a una versión más reciente del "
            + "asistente. Actualiza el asistente para poder abrirla.";
    static final String INCOMPLETE_DATABASE_MESSAGE = "A la base de datos le faltan tablas. "
            + "Restaura un respaldo si está disponible.";
    static final String INVALID_ACCREDITATION_TABLE_MESSAGE = "La tabla TipoAcreditacionPermitida no tiene "
            + "las columnas esperadas. Restaura un respaldo si está disponible.";
    static final String PRE_MIGRATION_PREFIX = "pre-migration-v";
    private static final String ALLOWED_ACCREDITATION_TABLE = "TipoAcreditacionPermitida";
    private static final List<String> ALLOWED_ACCREDITATION_COLUMNS = List.of("IdTipoEvidencia", "IdAcreditacion");
    private static final DateTimeFormatter BACKUP_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");
    // Tablas de db_schema.sql presentes desde la versión 0
    private static final List<String> BASE_TABLES = List.of(
            "Categoria", "TipoEvidencia", "Opcion", "Estatus", "Acreditacion",
            "PlanAcademico", "Evidencia", "Documento", "Alertas");
    private static final List<String> VERSION_3_TABLES = List.of(
            "Categoria", "TipoEvidencia", "Opcion", "Estatus", "Acreditacion",
            "PlanAcademico", "Evidencia", "Documento", "Alertas", "TipoAcreditacionPermitida");

    // El esquema de la versión 2 debe coincidir con db_schema.sql.
    private static final String CREATE_PLAN_ACADEMICO_V2 = """
            CREATE TABLE PlanAcademico (
                IdPlanAcademico   INTEGER PRIMARY KEY AUTOINCREMENT,
                NombrePlan        TEXT NOT NULL,
                AnioPlan          INTEGER NOT NULL,
                PeriodoPlan       TEXT NOT NULL,
                Estado            TEXT NOT NULL DEFAULT 'BORRADOR' CHECK (Estado IN ('BORRADOR', 'ACTIVO', 'ARCHIVADO')),
                EsPlantilla       INTEGER NOT NULL DEFAULT 0 CHECK (EsPlantilla IN (0, 1)),
                IdPlanOrigen      INTEGER REFERENCES PlanAcademico (IdPlanAcademico) ON DELETE SET NULL,
                FechaCreacion     TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                FechaModificacion TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                CHECK (NOT (EsPlantilla = 1 AND Estado = 'ACTIVO'))
            ) STRICT""";
    private static final List<String> PLAN_ACADEMICO_V2_OBJECTS = List.of(
            "CREATE INDEX idx_planacademico_origen ON PlanAcademico (IdPlanOrigen)",
            """
            CREATE TRIGGER trg_planacademico_fecha_modificacion
            AFTER UPDATE OF NombrePlan, AnioPlan, PeriodoPlan, Estado, EsPlantilla, IdPlanOrigen, FechaCreacion ON PlanAcademico
            FOR EACH ROW
            WHEN NEW.FechaModificacion = OLD.FechaModificacion
            BEGIN
                UPDATE PlanAcademico
                   SET FechaModificacion = CURRENT_TIMESTAMP
                 WHERE IdPlanAcademico = NEW.IdPlanAcademico;
            END""",
            """
            CREATE TRIGGER trg_evidencia_insert_plan_modificacion
            AFTER INSERT ON Evidencia
            FOR EACH ROW
            BEGIN
                UPDATE PlanAcademico
                   SET FechaModificacion = CURRENT_TIMESTAMP
                 WHERE IdPlanAcademico = NEW.IdPlanAcademico;
            END""",
            """
            CREATE TRIGGER trg_evidencia_update_plan_modificacion
            AFTER UPDATE ON Evidencia
            FOR EACH ROW
            BEGIN
                UPDATE PlanAcademico
                   SET FechaModificacion = CURRENT_TIMESTAMP
                 WHERE IdPlanAcademico IN (OLD.IdPlanAcademico, NEW.IdPlanAcademico);
            END""",
            """
            CREATE TRIGGER trg_evidencia_delete_plan_modificacion
            AFTER DELETE ON Evidencia
            FOR EACH ROW
            BEGIN
                UPDATE PlanAcademico
                   SET FechaModificacion = CURRENT_TIMESTAMP
                 WHERE IdPlanAcademico = OLD.IdPlanAcademico;
            END""");

    // El esquema de la versión 3 debe coincidir con db_schema.sql.
    private static final String CREATE_TIPO_ACREDITACION_PERMITIDA = """
            CREATE TABLE TipoAcreditacionPermitida (
                IdTipoEvidencia INTEGER NOT NULL,
                IdAcreditacion  INTEGER NOT NULL,
                PRIMARY KEY (IdTipoEvidencia, IdAcreditacion),
                FOREIGN KEY (IdTipoEvidencia) REFERENCES TipoEvidencia (IdTipoEvidencia) ON DELETE CASCADE,
                FOREIGN KEY (IdAcreditacion)  REFERENCES Acreditacion  (IdAcreditacion)  ON DELETE CASCADE
            ) STRICT""";
    // Reglas oficiales de acreditación (RF-27); debe coincidir con db_data.sql.
    // Usa claves y nombres en lugar de IDs para no depender de la numeración de la base.
    private static final String SEED_ALLOWED_ACCREDITATIONS = """
            INSERT OR IGNORE INTO TipoAcreditacionPermitida (IdTipoEvidencia, IdAcreditacion)
            SELECT t.IdTipoEvidencia, a.IdAcreditacion
              FROM TipoEvidencia t, Acreditacion a
             WHERE a.NombreAcreditacion IN ('Pendiente', 'En revisión', 'Aceptado', 'Publicado')
               AND (t.ClaveTipoEvidencia IN ('I.1.1.6', 'I.1.1.8', 'I.1.1.9', 'I.1.1.10', 'I.1.1.11')
                    OR t.IdCategoria IN (SELECT IdCategoria FROM Categoria WHERE ClaveCategoria = 'I.2'))""";

    private static final String SEED_RESEARCH_PUBLISHED = """
            INSERT OR IGNORE INTO TipoAcreditacionPermitida (IdTipoEvidencia, IdAcreditacion)
            SELECT t.IdTipoEvidencia, a.IdAcreditacion
              FROM TipoEvidencia t, Acreditacion a
             WHERE a.NombreAcreditacion = 'Publicado'
               AND t.IdCategoria IN (SELECT IdCategoria FROM Categoria WHERE ClaveCategoria = 'I.2')""";

    private static final List<String> USER_COLUMNS = List.of(
            "IdUsuario", "NombreCompleto", "NombreUsuario", "PasswordHash", "PasswordSalt",
            "PasswordIterations", "RecoveryCodeHash", "RecoveryCodeSalt", "FechaCreacion");
    private static final List<String> VERSION_4_TABLES = List.of(
            "Categoria", "TipoEvidencia", "Opcion", "Estatus", "Acreditacion",
            "PlanAcademico", "Evidencia", "Documento", "Alertas", "TipoAcreditacionPermitida", "Usuario");
    private static final String CREATE_USUARIO = """
            CREATE TABLE Usuario (
                IdUsuario            INTEGER PRIMARY KEY CHECK (IdUsuario = 1),
                NombreCompleto       TEXT NOT NULL,
                NombreUsuario        TEXT NOT NULL,
                PasswordHash         TEXT NOT NULL,
                PasswordSalt         TEXT NOT NULL,
                PasswordIterations   INTEGER NOT NULL DEFAULT 210000,
                RecoveryCodeHash     TEXT NOT NULL,
                RecoveryCodeSalt     TEXT NOT NULL,
                FechaCreacion        TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
            ) STRICT""";

    private DatabaseMigrator() {
    }

    /**
     * Migra la base abierta en {@code conn} hasta {@link #LATEST_SCHEMA_VERSION}.
     * No hace nada si ya está en la última versión.
     *
     * @param conn conexión en modo auto-commit hacia la base a migrar.
     * @throws SQLException si la base es de una versión más reciente o falla la migración.
     */
    public static void migrateIfNeeded(Connection conn) throws SQLException {
        migrateIfNeeded(conn, true);
    }

    static void migrateBackupCopy(Connection conn) throws SQLException {
        migrateIfNeeded(conn, false);
    }

    private static void migrateIfNeeded(Connection conn, boolean saveOriginal) throws SQLException {
        int currentVersion = readSchemaVersion(conn);
        validateSchemaVersion(currentVersion);
        if (currentVersion == LATEST_SCHEMA_VERSION) {
            return;
        }
        if (!conn.getAutoCommit()) {
            throw new SQLException("La migración necesita una conexión sin transacción abierta.");
        }
        requireTablesForVersion(conn, currentVersion);
        if (saveOriginal) {
            createPreMigrationBackup(conn, currentVersion);
        }
        applyPendingMigrations(conn);
    }

    private static void requireTablesForVersion(Connection conn, int version) throws SQLException {
        if (!DatabaseConnection.hasRequiredTables(conn, requiredTablesForVersion(version))) {
            throw new SQLException(INCOMPLETE_DATABASE_MESSAGE);
        }
    }

    private static void validateSchemaVersion(int version) throws SQLException {
        if (version > LATEST_SCHEMA_VERSION) {
            throw new SQLException(NEWER_VERSION_MESSAGE);
        }
        if (version < 0) {
            throw new SQLException("La versión de esquema de la base de datos no es válida: " + version);
        }
    }

    // SQLite aplica PRAGMA foreign_keys fuera de la transacción. Comprueba las claves antes de confirmar.
    private static void applyPendingMigrations(Connection conn) throws SQLException {
        executeStatement(conn, "PRAGMA foreign_keys = OFF");
        try {
            runMigrationTransaction(conn);
        } finally {
            executeStatement(conn, "PRAGMA foreign_keys = ON");
        }
    }

    private static void runMigrationTransaction(Connection conn) throws SQLException {
        executeStatement(conn, "BEGIN IMMEDIATE");
        boolean committed = false;
        try {
            int lockedVersion = readSchemaVersion(conn);
            validateSchemaVersion(lockedVersion);
            if (lockedVersion < LATEST_SCHEMA_VERSION) {
                requireTablesForVersion(conn, lockedVersion);
                if (lockedVersion < 1) {
                    migrateToVersion1(conn);
                }
                if (lockedVersion < 2) {
                    migrateToVersion2(conn);
                }
                if (lockedVersion < 3) {
                    migrateToVersion3(conn);
                }
                if (lockedVersion < 4) {
                    migrateToVersion4(conn);
                }
                if (lockedVersion < 5) {
                    migrateToVersion5(conn);
                }
                verifyNoBrokenForeignKeys(conn);
            }
            executeStatement(conn, "COMMIT");
            committed = true;
        } catch (SQLException | RuntimeException failure) {
            if (!committed) {
                rollbackQuietly(conn, failure);
            }
            throw failure;
        }
    }

    private static void verifyNoBrokenForeignKeys(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet brokenRows = stmt.executeQuery("PRAGMA foreign_key_check")) {
            if (brokenRows.next()) {
                throw new SQLException("La migración dejaría registros apuntando a datos que ya no existen "
                        + "(tabla " + brokenRows.getString("table") + "). No se hizo ningún cambio.");
            }
        }
    }

    private static void executeStatement(Connection conn, String sql) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute(sql);
        }
    }

    private static void rollbackQuietly(Connection conn, Throwable primaryFailure) {
        try {
            executeStatement(conn, "ROLLBACK");
        } catch (SQLException rollbackFailure) {
            primaryFailure.addSuppressed(rollbackFailure);
        }
    }

    public static int readSchemaVersion(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("PRAGMA user_version")) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    public static boolean isSupportedVersion(int version) {
        return version >= 0 && version <= LATEST_SCHEMA_VERSION;
    }

    /**
     * Tablas que debe tener una base con la versión de esquema indicada.
     *
     * @param version versión soportada ({@link #isSupportedVersion}).
     * @return nombres de las tablas requeridas.
     */
    static List<String> requiredTablesForVersion(int version) {
        if (!isSupportedVersion(version)) {
            throw new IllegalArgumentException("Versión de esquema no soportada: " + version);
        }
        // v0, v1 y v2 comparten las mismas tablas; las versiones siguientes agregan las suyas aquí
        if (version >= 4) {
            return VERSION_4_TABLES;
        }
        if (version >= 3) {
            return VERSION_3_TABLES;
        }
        return BASE_TABLES;
    }

    static boolean hasRequiredColumnsForVersion(Connection conn, int version) throws SQLException {
        if (version >= 3 && !DatabaseConnection.hasRequiredColumns(
                conn, ALLOWED_ACCREDITATION_TABLE, ALLOWED_ACCREDITATION_COLUMNS)) {
            return false;
        }
        return version < 4 || DatabaseConnection.hasRequiredColumns(conn, "Usuario", USER_COLUMNS);
    }

    // v0 -> v1: solo marca la versión; el esquema v0 ya es el de db_schema.sql
    private static void migrateToVersion1(Connection conn) throws SQLException {
        setSchemaVersion(conn, 1);
    }

    // v1 -> v2: reconstruye PlanAcademico para reemplazar Activo por Estado, EsPlantilla,
    // IdPlanOrigen y fechas (ALTER TABLE no agrega un CHECK de tabla ni columnas NOT NULL sin constante).
    private static void migrateToVersion2(Connection conn) throws SQLException {
        // Con legacy_alter_table el RENAME no reescribe la llave foránea de Evidencia,
        // que debe seguir apuntando a PlanAcademico
        executeStatement(conn, "PRAGMA legacy_alter_table = ON");
        try {
            executeStatement(conn, "ALTER TABLE PlanAcademico RENAME TO PlanAcademico_v1");
        } finally {
            executeStatement(conn, "PRAGMA legacy_alter_table = OFF");
        }
        executeStatement(conn, CREATE_PLAN_ACADEMICO_V2);
        executeStatement(conn, "INSERT INTO PlanAcademico (IdPlanAcademico, NombrePlan, AnioPlan, PeriodoPlan, "
                + "Estado, EsPlantilla, IdPlanOrigen, FechaCreacion, FechaModificacion) "
                + "SELECT IdPlanAcademico, NombrePlan, AnioPlan, PeriodoPlan, "
                + "CASE WHEN Activo = 1 THEN 'ACTIVO' ELSE 'BORRADOR' END, 0, NULL, "
                + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP FROM PlanAcademico_v1");
        // Conserva el contador AUTOINCREMENT para no reutilizar IDs de planes borrados
        executeStatement(conn, "DELETE FROM sqlite_sequence WHERE name = 'PlanAcademico'");
        executeStatement(conn, "UPDATE sqlite_sequence SET name = 'PlanAcademico' WHERE name = 'PlanAcademico_v1'");
        executeStatement(conn, "DROP TABLE PlanAcademico_v1");
        for (String statement : PLAN_ACADEMICO_V2_OBJECTS) {
            executeStatement(conn, statement);
        }
        setSchemaVersion(conn, 2);
    }

    // v2 -> v3: agrega TipoAcreditacionPermitida con las reglas oficiales (RF-27).
    // Evidencia no se reconstruye: su IdAcreditacion se conserva y "N/A" se resuelve con esta tabla.
    private static void migrateToVersion3(Connection conn) throws SQLException {
        if (!DatabaseConnection.hasRequiredTables(conn, List.of(ALLOWED_ACCREDITATION_TABLE))) {
            executeStatement(conn, CREATE_TIPO_ACREDITACION_PERMITIDA);
        } else if (!hasRequiredColumnsForVersion(conn, 3)) {
            // Una tabla con otras columnas haría fallar la semilla y las consultas de acreditación
            throw new SQLException(INVALID_ACCREDITATION_TABLE_MESSAGE);
        }
        executeStatement(conn, SEED_ALLOWED_ACCREDITATIONS);
        setSchemaVersion(conn, 3);
    }

    private static void migrateToVersion4(Connection conn) throws SQLException {
        if (!DatabaseConnection.hasRequiredTables(conn, List.of("Usuario"))) {
            executeStatement(conn, CREATE_USUARIO);
        }
        if (!hasRequiredColumnsForVersion(conn, 4)) {
            throw new SQLException("La base de datos no tiene las columnas esperadas para la versión 4.");
        }
        setSchemaVersion(conn, 4);
    }

    private static void migrateToVersion5(Connection conn) throws SQLException {
        executeStatement(conn, SEED_RESEARCH_PUBLISHED);
        setSchemaVersion(conn, 5);
    }

    private static void setSchemaVersion(Connection conn, int version) throws SQLException {
        executeStatement(conn, "PRAGMA user_version = " + version);
    }

    // VACUUM INTO requiere una conexión fuera de una transacción.
    private static void createPreMigrationBackup(Connection conn, int currentVersion) throws SQLException {
        Path backupsDir = DatabaseConnection.backupsDirFor(readDatabaseFile(conn));
        Path tempBackupFile = null;
        Throwable primaryFailure = null;
        try {
            Files.createDirectories(backupsDir);
            tempBackupFile = Files.createTempFile(backupsDir, PRE_MIGRATION_PREFIX, ".tmp");
            try (PreparedStatement stmt = conn.prepareStatement("VACUUM INTO ?")) {
                stmt.setString(1, tempBackupFile.toAbsolutePath().toString());
                stmt.execute();
            }
            Files.move(tempBackupFile, uniqueBackupFile(backupsDir, currentVersion));
        } catch (IOException e) {
            primaryFailure = new SQLException("No se pudo crear el respaldo previo a la migración.", e);
            throw (SQLException) primaryFailure;
        } catch (SQLException | RuntimeException e) {
            primaryFailure = e;
            throw e;
        } finally {
            deleteTempFile(tempBackupFile, primaryFailure);
        }
    }

    private static Path uniqueBackupFile(Path backupsDir, int currentVersion) {
        LocalDateTime timestamp = LocalDateTime.now();
        Path backupFile = preMigrationFile(backupsDir, currentVersion, timestamp);
        while (Files.exists(backupFile)) {
            timestamp = timestamp.plusNanos(1_000_000);
            backupFile = preMigrationFile(backupsDir, currentVersion, timestamp);
        }
        return backupFile;
    }

    private static Path preMigrationFile(Path backupsDir, int currentVersion, LocalDateTime timestamp) {
        return backupsDir.resolve(PRE_MIGRATION_PREFIX + currentVersion + "-"
                + timestamp.format(BACKUP_TIMESTAMP) + ".db");
    }

    private static void deleteTempFile(Path tempBackupFile, Throwable primaryFailure) throws SQLException {
        if (tempBackupFile == null) {
            return;
        }
        try {
            Files.deleteIfExists(tempBackupFile);
        } catch (IOException e) {
            SQLException deleteFailure = new SQLException("No se pudo borrar el archivo temporal del respaldo.", e);
            if (primaryFailure != null) {
                primaryFailure.addSuppressed(deleteFailure);
            } else {
                throw deleteFailure;
            }
        }
    }

    private static Path readDatabaseFile(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("PRAGMA database_list")) {
            while (rs.next()) {
                String fileName = rs.getString("file");
                if ("main".equals(rs.getString("name")) && fileName != null && !fileName.isEmpty()) {
                    return Path.of(fileName);
                }
            }
        }
        throw new SQLException("No se encontró el archivo de la base de datos a migrar.");
    }
}
