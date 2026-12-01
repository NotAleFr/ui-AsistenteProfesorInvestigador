package mx.unison.assistant.data;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

/**
 * Administra la conexión JDBC local hacia la base de datos SQLite3 (IS-1.1, IS-1.2).
 * Inicializa automáticamente el esquema ({@code db_schema.sql}) y los catálogos normativos
 * del Reglamento PEDPD ({@code db_data.sql}) si la base de datos aún no existe o está vacía.
 */
public class DatabaseConnection {

    private static final int BUSY_TIMEOUT_MS = 5000;
    private static final int MAX_BACKUPS = 3;
    private static final DateTimeFormatter BACKUP_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");
    // mvn exec:java pone esta propiedad (ver pom.xml) para que la BD nueva traiga db_demo.sql
    public static final String DEMO_PROPERTY = "asistente.demo";
    private static String dbFilePath;
    private static Path initializedPath;

    private DatabaseConnection() {
    }

    /**
     * Permite configurar una ruta personalizada para el archivo SQLite (útil en pruebas unitarias).
     *
     * @param path ruta del archivo {@code .db}.
     */
    public static synchronized void setDbFilePath(String path) {
        dbFilePath = path;
        resetInitialization();
    }

    public static synchronized void resetInitialization() {
        initializedPath = null;
    }

    /**
     * Obtiene la ruta actual del archivo SQLite.
     *
     * @return ruta del archivo de base de datos.
     */
    public static synchronized String getDbFilePath() {
        return dbFilePath == null ? AppPaths.getDatabasePath().toString() : dbFilePath;
    }

    /**
     * Abre una nueva conexión JDBC hacia SQLite3 con llaves foráneas habilitadas.
     * Si es la primera ejecución, ejecuta los scripts de esquema y datos iniciales.
     *
     * @return conexión activa lista para ejecutar consultas.
     * @throws SQLException si ocurre un error al conectar o inicializar la base de datos.
     */
    public static synchronized Connection getConnection() throws SQLException {
        Path path = Path.of(getDbFilePath());
        Path parent = path.getParent();
        if (parent != null) {
            try {
                Files.createDirectories(parent);
            } catch (IOException e) {
                throw new SQLException("No se pudo crear la carpeta de la base de datos.", e);
            }
        }
        if (!path.equals(initializedPath)) {
            initializeDatabaseIfNeeded(path);
            initializedPath = path;
        }
        return openConnection(path);
    }

    private static Connection openConnection(Path path) throws SQLException {
        SQLiteConfig config = new SQLiteConfig();
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        config.setBusyTimeout(BUSY_TIMEOUT_MS);
        config.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
        config.enforceForeignKeys(true);
        // BEGIN IMMEDIATE reserva la escritura antes de leer dentro de la transacción.
        config.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
        return DriverManager.getConnection("jdbc:sqlite:" + path, config.toProperties());
    }

    /**
     * Si la base no tiene tablas, ejecuta {@code db/db_schema.sql} y {@code db/db_data.sql}.
     * Si ya tiene, la migra a la última versión del esquema. Al final comprueba que quedó en esa versión.
     */
    private static void initializeDatabaseIfNeeded(Path path) throws SQLException {
        try (Connection conn = openConnection(path)) {
            int schemaVersion = DatabaseMigrator.readSchemaVersion(conn);
            if (schemaVersion > DatabaseMigrator.LATEST_SCHEMA_VERSION) {
                throw new SQLException(DatabaseMigrator.NEWER_VERSION_MESSAGE);
            }
            if (schemaVersion < 0) {
                throw new SQLException("La versión de esquema de la base de datos no es válida: " + schemaVersion);
            }

            if (!hasAnyUserTable(conn)) {
                // En una transacción: si algo falla, no queda una BD a medias que ya no se vuelva a crear
                conn.setAutoCommit(false);
                try {
                    executeSqlScript(conn, "/db/db_schema.sql");
                    executeSqlScript(conn, "/db/db_data.sql");
                    if ("true".equals(System.getProperty(DEMO_PROPERTY))) {
                        executeSqlScript(conn, "/db/db_demo.sql");
                    }
                    conn.commit();
                } catch (SQLException e) {
                    conn.rollback();
                    throw e;
                }
            } else {
                DatabaseMigrator.migrateIfNeeded(conn);
            }
            int finalVersion = DatabaseMigrator.readSchemaVersion(conn);
            if (finalVersion != DatabaseMigrator.LATEST_SCHEMA_VERSION) {
                throw new SQLException("La base de datos quedó en la versión de esquema " + finalVersion
                        + " y se esperaba la " + DatabaseMigrator.LATEST_SCHEMA_VERSION + ".");
            }
        }
    }

    public enum HealthStatus {
        OK("La base de datos está en buen estado."),
        LOCKED("La base de datos está ocupada. Cierra otras instancias del asistente y vuelve a intentar."),
        PERMISSION_DENIED("No se pudo abrir la base de datos. Comprueba que la carpeta de datos sea accesible "
                + "y que tengas permisos de lectura y escritura."),
        DISK_FULL("No hay espacio suficiente en el disco. Libera espacio y vuelve a intentar."),
        CORRUPT("La base de datos está dañada. Restaura un respaldo si está disponible."),
        NEWER_VERSION(DatabaseMigrator.NEWER_VERSION_MESSAGE),
        OTHER("No se pudo comprobar la base de datos. Revisa que la carpeta de datos esté disponible "
                + "y vuelve a intentar.");

        private final String message;

        HealthStatus(String message) {
            this.message = message;
        }
    }

    public record HealthResult(HealthStatus status, String message, Throwable cause) {
    }

    public static HealthResult checkHealth() {
        // Un archivo de 0 bytes se abriría como base nueva y vacía; si hay respaldos, se ofrece recuperarlos
        if (isEmptyDatabaseFile() && hasValidBackup()) {
            return new HealthResult(HealthStatus.CORRUPT, HealthStatus.CORRUPT.message, null);
        }
        // Si ya existe un archivo no vacío, se valida antes de inicializar para que una tabla faltante sea CORRUPT.
        // Si es una BD SQLite válida pero sin ninguna tabla (p. ej. fallo en primer arranque), se trata como vacía.
        Path dbFile = Path.of(getDbFilePath());
        if (isNonEmptyDatabaseFile(dbFile)) {
            try (Connection conn = openConnection(dbFile)) {
                if (!passesQuickCheck(conn)) {
                    return new HealthResult(HealthStatus.CORRUPT, HealthStatus.CORRUPT.message, null);
                }
                int schemaVersion = DatabaseMigrator.readSchemaVersion(conn);
                if (schemaVersion > DatabaseMigrator.LATEST_SCHEMA_VERSION) {
                    return new HealthResult(HealthStatus.NEWER_VERSION, HealthStatus.NEWER_VERSION.message, null);
                }
                if (schemaVersion < 0) {
                    return new HealthResult(HealthStatus.CORRUPT, HealthStatus.CORRUPT.message, null);
                }
                if (hasAnyUserTable(conn)) {
                    // Comprueba el esquema antes de respaldar y migrar.
                    if (!hasRequiredTables(conn, DatabaseMigrator.requiredTablesForVersion(schemaVersion))) {
                        return new HealthResult(HealthStatus.CORRUPT, HealthStatus.CORRUPT.message, null);
                    }
                    // Valida el esquema actual después de migrar.
                    DatabaseMigrator.migrateIfNeeded(conn);
                    HealthStatus status = passesIntegrityChecks(conn) ? HealthStatus.OK : HealthStatus.CORRUPT;
                    return new HealthResult(status, status.message, null);
                }
                if (hasValidBackup()) {
                    return new HealthResult(HealthStatus.CORRUPT, HealthStatus.CORRUPT.message, null);
                }
            } catch (SQLException | RuntimeException e) {
                HealthStatus status = classifyHealthFailure(e);
                return new HealthResult(status, status.message, e);
            }
        }
        try (Connection conn = getConnection()) {
            HealthStatus status = passesIntegrityChecks(conn) ? HealthStatus.OK : HealthStatus.CORRUPT;
            return new HealthResult(status, status.message, null);
        } catch (SQLException | RuntimeException e) {
            HealthStatus status = classifyHealthFailure(e);
            return new HealthResult(status, status.message, e);
        }
    }

    private static boolean isNonEmptyDatabaseFile(Path dbFile) {
        try {
            return Files.isRegularFile(dbFile) && Files.size(dbFile) > 0;
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private static HealthStatus classifyHealthFailure(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLiteException sqliteException) {
                int primaryCode = sqliteException.getResultCode().code & 0xff;
                return switch (SQLiteErrorCode.getErrorCode(primaryCode)) {
                    case SQLITE_BUSY, SQLITE_LOCKED -> HealthStatus.LOCKED;
                    case SQLITE_PERM, SQLITE_READONLY, SQLITE_CANTOPEN -> HealthStatus.PERMISSION_DENIED;
                    case SQLITE_FULL -> HealthStatus.DISK_FULL;
                    case SQLITE_CORRUPT, SQLITE_NOTADB -> HealthStatus.CORRUPT;
                    default -> HealthStatus.OTHER;
                };
            }
            if (cause instanceof AccessDeniedException || cause instanceof FileAlreadyExistsException
                    || cause instanceof NotDirectoryException || cause instanceof SecurityException) {
                return HealthStatus.PERMISSION_DENIED;
            }
        }
        return HealthStatus.OTHER;
    }

    private static boolean isEmptyDatabaseFile() {
        Path dbFile = Path.of(getDbFilePath());
        try {
            return Files.isRegularFile(dbFile) && Files.size(dbFile) == 0;
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private static boolean hasValidBackup() {
        try {
            for (Path backupFile : listBackups()) {
                if (isValidBackup(backupFile)) {
                    return true;
                }
            }
        } catch (IOException | SecurityException e) {
            return false;
        }
        return false;
    }

    // quick_check, todas las tablas de la última versión y ninguna llave foránea rota
    private static boolean passesIntegrityChecks(Connection conn) throws SQLException {
        return passesIntegrityChecks(conn, DatabaseMigrator.LATEST_SCHEMA_VERSION);
    }

    static boolean passesIntegrityChecks(Connection conn, int schemaVersion) throws SQLException {
        return passesQuickCheck(conn)
                && hasRequiredTables(conn, DatabaseMigrator.requiredTablesForVersion(schemaVersion))
                && DatabaseMigrator.hasRequiredColumnsForVersion(conn, schemaVersion)
                && hasNoBrokenForeignKeys(conn);
    }

    private static boolean passesQuickCheck(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("PRAGMA quick_check")) {
            return rs.next() && "ok".equals(rs.getString(1)) && !rs.next();
        }
    }

    private static boolean hasAnyUserTable(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT 1 FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' LIMIT 1")) {
            return rs.next();
        }
    }

    static boolean hasRequiredTables(Connection conn, List<String> requiredTables) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name = ?")) {
            for (String table : requiredTables) {
                stmt.setString(1, table);
                try (ResultSet rs = stmt.executeQuery()) {
                    if (!rs.next()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    // Equivale a PRAGMA table_info, pero acepta el nombre de la tabla como parámetro
    static boolean hasRequiredColumns(Connection conn, String table, List<String> requiredColumns) throws SQLException {
        List<String> existingColumns = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement("SELECT name FROM pragma_table_info(?)")) {
            stmt.setString(1, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    existingColumns.add(rs.getString("name"));
                }
            }
        }
        return existingColumns.containsAll(requiredColumns);
    }

    private static boolean hasNoBrokenForeignKeys(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet brokenRows = stmt.executeQuery("PRAGMA foreign_key_check")) {
            return !brokenRows.next();
        }
    }

    public static synchronized Path createBackup() throws IOException, SQLException {
        Path backupsDir = getBackupsDir();
        Files.createDirectories(backupsDir);
        Path tempBackupFile = Files.createTempFile(backupsDir, "base_datos-", ".tmp");
        try {
            // VACUUM INTO escribe una copia consistente incluso con WAL activo
            try (Connection conn = getConnection();
                 PreparedStatement stmt = conn.prepareStatement("VACUUM INTO ?")) {
                stmt.setString(1, tempBackupFile.toAbsolutePath().toString());
                stmt.execute();
            }

            LocalDateTime timestamp = LocalDateTime.now();
            Path backupFile = backupsDir.resolve("base_datos-" + timestamp.format(BACKUP_TIMESTAMP) + ".bak");
            while (Files.exists(backupFile)) {
                timestamp = timestamp.plusNanos(1_000_000);
                backupFile = backupsDir.resolve("base_datos-" + timestamp.format(BACKUP_TIMESTAMP) + ".bak");
            }
            Files.move(tempBackupFile, backupFile);

            pruneOldBackups(backupFile);
            return backupFile;
        } finally {
            Files.deleteIfExists(tempBackupFile);
        }
    }

    private static void pruneOldBackups(Path newestBackup) throws IOException {
        List<Path> backups = listBackups();
        int keptCount = 0;
        for (Path existingBackup : backups) {
            if (existingBackup.equals(newestBackup) || keptCount < MAX_BACKUPS) {
                keptCount++;
            } else {
                Files.deleteIfExists(existingBackup);
            }
        }
    }

    public static synchronized List<Path> listBackups() throws IOException {
        List<Path> backups = listFiles(getBackupsDir(), "*.bak");
        backups.sort(Comparator.comparing((Path file) -> file.getFileName().toString()).reversed());
        return backups;
    }

    private static List<Path> listFiles(Path directory, String globPattern) throws IOException {
        List<Path> files = new ArrayList<>();
        if (Files.notExists(directory)) {
            return files;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, globPattern)) {
            for (Path candidate : stream) {
                if (Files.isRegularFile(candidate)) {
                    files.add(candidate);
                }
            }
        }
        return files;
    }

    public static synchronized boolean restoreLatestBackup() throws IOException {
        Path dbFile = Path.of(getDbFilePath()).toAbsolutePath();
        for (Path backupFile : listBackups()) {
            if (!isValidBackup(backupFile)) {
                continue;
            }
            Path parentDir = dbFile.getParent();
            Files.createDirectories(parentDir);
            Path tempRestoreFile = Files.createTempFile(parentDir, "restauracion-", ".tmp");
            try {
                Files.copy(backupFile, tempRestoreFile, StandardCopyOption.REPLACE_EXISTING);
                // Mueve la BD dañada y sus archivos -wal/-shm aparte antes de copiar el respaldo
                quarantineCorruptFiles(dbFile);
                Files.move(tempRestoreFile, dbFile, StandardCopyOption.REPLACE_EXISTING);
                initializedPath = null;
                return true;
            } finally {
                Files.deleteIfExists(tempRestoreFile);
            }
        }
        return false;
    }

    private static void quarantineCorruptFiles(Path dbFile) throws IOException {
        String timestamp = LocalDateTime.now().format(BACKUP_TIMESTAMP);
        String originalFileName = dbFile.getFileName().toString();
        int dotIndex = originalFileName.lastIndexOf('.');
        String baseName = dotIndex > 0 ? originalFileName.substring(0, dotIndex) : originalFileName;
        String extension = dotIndex > 0 ? originalFileName.substring(dotIndex) : "";
        String corruptFileName = baseName + "-corrupt-" + timestamp + extension;
        moveIfExists(dbFile.resolveSibling(originalFileName + "-wal"),
                dbFile.resolveSibling(corruptFileName + "-wal"));
        moveIfExists(dbFile.resolveSibling(originalFileName + "-shm"),
                dbFile.resolveSibling(corruptFileName + "-shm"));
        moveIfExists(dbFile, dbFile.resolveSibling(corruptFileName));
    }

    private static void moveIfExists(Path source, Path target) throws IOException {
        if (Files.exists(source)) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // El respaldo puede ser de una versión anterior; se valida con las tablas de su propia versión
    static boolean isValidBackup(Path backup) {
        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        config.setBusyTimeout(BUSY_TIMEOUT_MS);
        try {
            if (Files.size(backup) == 0) {
                return false;
            }
            try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + backup, config.toProperties())) {
                int backupVersion = DatabaseMigrator.readSchemaVersion(conn);
                if (!DatabaseMigrator.isSupportedVersion(backupVersion)) {
                    return false;
                }
                return passesIntegrityChecks(conn, backupVersion);
            }
        } catch (IOException | SQLException e) {
            return false;
        }
    }

    // Tras restablecer el sistema (RF-23) borra los respaldos .bak y las copias previas a migrar,
    // para no recuperar registros cuyos adjuntos ya no existen
    public static synchronized void clearBackups() throws IOException {
        List<Path> filesToDelete = new ArrayList<>(listBackups());
        filesToDelete.addAll(listFiles(getBackupsDir(), DatabaseMigrator.PRE_MIGRATION_PREFIX + "*.db"));
        IOException firstFailure = null;
        for (Path backupFile : filesToDelete) {
            try {
                Files.deleteIfExists(backupFile);
            } catch (IOException e) {
                if (firstFailure == null) {
                    firstFailure = e;
                } else {
                    firstFailure.addSuppressed(e);
                }
            }
        }
        if (firstFailure != null) {
            throw firstFailure;
        }
    }

    private static Path getBackupsDir() {
        return backupsDirFor(Path.of(getDbFilePath()));
    }

    static Path backupsDirFor(Path dbFile) {
        Path parent = dbFile.getParent();
        return parent == null ? Path.of("backups") : parent.resolve("backups");
    }

    /**
     * Restaura el catálogo PEDPD oficial ({@code Estatus}, {@code Acreditacion}, {@code Categoria},
     * {@code TipoEvidencia}, {@code Opcion} y {@code TipoAcreditacionPermitida}) con UPSERT (RF-22).
     * Las evidencias no se tocan. Los rubros personalizados que alguna evidencia usa se conservan
     * (si ocupan una clave oficial se les agrega " (personalizado)"); los demás se eliminan.
     *
     * @return rubros personalizados conservados por estar en uso; vacía si no quedó ninguno.
     * @throws SQLException si falla la restauración; en ese caso la BD queda como estaba.
     */
    public static synchronized List<String> restoreDefaultCatalog() throws SQLException {
        DefaultCatalogRestorer restorer = DefaultCatalogRestorer.loadOfficialCatalog();
        List<String> preservedCustomItems = new ArrayList<>();
        try (Connection conn = getConnection()) {
            runWithoutForeignKeys(conn, () -> preservedCustomItems.addAll(restorer.restoreInto(conn)));
        }
        return preservedCustomItems;
    }

    /**
     * Elimina los datos y restaura el catálogo, conservando la cuenta local.
     *
     * @throws SQLException si falla la limpieza; en ese caso la BD queda como estaba.
     */
    public static synchronized void resetFullDatabase() throws SQLException {
        resetDatabase(false);
    }

    /**
     * Elimina la cuenta local y todos los datos, y restaura el catálogo oficial.
     *
     * @throws SQLException si falla la limpieza; en ese caso la BD queda como estaba.
     */
    public static synchronized void resetFactoryDatabase() throws SQLException {
        resetDatabase(true);
    }

    private static void resetDatabase(boolean includeUser) throws SQLException {
        try (Connection conn = getConnection()) {
            runWithoutForeignKeys(conn, () -> {
                if (includeUser) {
                    deleteAllRows(conn, "Usuario");
                }
                deleteAllRows(conn, "Alertas", "Documento", "Evidencia", "PlanAcademico",
                        "TipoAcreditacionPermitida", "Opcion", "TipoEvidencia", "Categoria", "Estatus", "Acreditacion");
                executeSqlScript(conn, "/db/db_data.sql");
            });
        }
    }

    /** Pasos de SQL que se ejecutan dentro de {@link #runWithoutForeignKeys}. */
    private interface SqlSteps {
        void run() throws SQLException;
    }

    /**
     * Ejecuta los pasos en una transacción con las llaves foráneas apagadas, revisa que
     * no quede ninguna llave rota y solo entonces confirma. Si algo falla, deshace todo.
     * (SQLite ignora {@code PRAGMA foreign_keys} dentro de una transacción, por eso se apaga antes.)
     */
    private static void runWithoutForeignKeys(Connection conn, SqlSteps steps) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA foreign_keys = OFF;");
        }
        conn.setAutoCommit(false);
        try {
            steps.run();
            try (Statement stmt = conn.createStatement();
                 ResultSet broken = stmt.executeQuery("PRAGMA foreign_key_check;")) {
                if (broken.next()) {
                    throw new SQLException("La operación dejaría registros apuntando a datos que ya no existen "
                            + "(tabla " + broken.getString("table") + "). No se hizo ningún cambio.");
                }
            }
            conn.commit();
        } catch (SQLException | RuntimeException e) {
            // También RuntimeException: si no se deshace aquí, setAutoCommit(true) confirmaría el borrado
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(true);
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("PRAGMA foreign_keys = ON;");
            }
        }
    }

    private static void deleteAllRows(Connection conn, String... tables) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            for (String table : tables) {
                stmt.execute("DELETE FROM " + table + ";");
            }
        }
    }

    /**
     * Lee y ejecuta un archivo {@code .sql} ubicado en el classpath (por ejemplo {@code /db/db_schema.sql}).
     * Soporta bloques {@code BEGIN ... END;} de triggers sin partirlos prematuramente por punto y coma.
     */
    static void executeSqlScript(Connection conn, String resourcePath) throws SQLException {
        InputStream in = DatabaseConnection.class.getResourceAsStream(resourcePath);
        if (in == null) {
            throw new SQLException("No se encontró el script SQL en recursos: " + resourcePath);
        }

        String rawSql;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            rawSql = reader.lines()
                    .filter(line -> !line.trim().startsWith("--"))
                    .collect(Collectors.joining("\n"));
        } catch (IOException | UncheckedIOException e) {
            throw new SQLException("Error leyendo script SQL: " + resourcePath, e);
        }

        try (Statement stmt = conn.createStatement()) {
            StringBuilder currentStatement = new StringBuilder();
            boolean insideTrigger = false;

            for (String line : rawSql.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String upper = trimmed.toUpperCase();
                if (upper.startsWith("CREATE TRIGGER")) {
                    insideTrigger = true;
                }

                currentStatement.append(line).append("\n");

                if (insideTrigger) {
                    if (upper.equals("END;")) {
                        stmt.execute(currentStatement.toString().trim());
                        currentStatement.setLength(0);
                        insideTrigger = false;
                    }
                } else if (trimmed.endsWith(";")) {
                    String sql = currentStatement.toString().trim();
                    if (!sql.equalsIgnoreCase("BEGIN TRANSACTION;") && !sql.equalsIgnoreCase("COMMIT;")) {
                        stmt.execute(sql);
                    }
                    currentStatement.setLength(0);
                }
            }
        }
    }
}
