package mx.unison.assistant.data;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.sqlite.SQLiteConfig;

import mx.unison.assistant.data.UsuarioDAO.Credentials;
import mx.unison.assistant.model.Usuario;

public final class DatabaseBackup {
    private static final Map<String, List<String>> BASE_COLUMNS = Map.of(
            "Categoria", List.of("IdCategoria", "ClaveCategoria", "NombreCategoria", "DefinicionCategoria"),
            "TipoEvidencia", List.of("IdTipoEvidencia", "ClaveTipoEvidencia", "NombreTipoEvidencia",
                    "DefinicionTipoEvidencia", "ContenidoAcreditacion", "PuntajeMaximo", "IdCategoria"),
            "Opcion", List.of("IdOpcion", "NombreOpcion", "PuntajeOpcion", "OrdenOpcion", "IdTipoEvidencia"),
            "Estatus", List.of("IdEstatus", "NombreEstatus"),
            "Acreditacion", List.of("IdAcreditacion", "NombreAcreditacion"),
            "PlanAcademico", List.of("IdPlanAcademico", "NombrePlan", "AnioPlan", "PeriodoPlan"),
            "Evidencia", List.of("IdEvidencia", "Titulo", "Descripcion", "Anio", "Periodo", "FechaInicio",
                    "FechaFinalizacion", "FechaModificacion", "IdTipoEvidencia", "IdOpcion", "IdEstatus",
                    "IdAcreditacion", "IdPlanAcademico"),
            "Documento", List.of("IdDocumento", "RutaAlmacenamiento", "NombreOriginal", "TamanoBytes",
                    "SHA256", "FechaSubida", "IdEvidencia"),
            "Alertas", List.of("IdAlerta", "ContenidoAlerta", "FechaHoraCreacion"));
    private static final List<String> PLAN_COLUMNS_V2 = List.of(
            "Estado", "EsPlantilla", "IdPlanOrigen", "FechaCreacion", "FechaModificacion");

    private DatabaseBackup() {}

    public static int snapshot(Path snapshotFile) throws SQLException {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement("VACUUM INTO ?")) {
            statement.setString(1, snapshotFile.toString());
            statement.execute();
        }
        try (Connection snapshot = open(snapshotFile, true)) {
            return DatabaseMigrator.readSchemaVersion(snapshot);
        }
    }

    public static Optional<Credentials> validateAndMigrate(
            Path snapshotFile, int manifestVersion, DocumentPathValidator validator) throws IOException, SQLException {
        try (Connection snapshot = open(snapshotFile, true)) {
            int schemaVersion = DatabaseMigrator.readSchemaVersion(snapshot);
            if (schemaVersion > DatabaseMigrator.LATEST_SCHEMA_VERSION) {
                throw new IOException("El respaldo se creó con una versión más reciente del asistente.");
            }
            if (!DatabaseMigrator.isSupportedVersion(schemaVersion)) {
                throw new IOException("La versión de la base de datos del respaldo no es compatible.");
            }
            if (schemaVersion != manifestVersion) {
                throw new IOException("La versión de la base de datos no coincide con el manifiesto.");
            }
            validateDatabase(snapshot, schemaVersion, validator);
            if (schemaVersion == DatabaseMigrator.LATEST_SCHEMA_VERSION) {
                return validateCurrentSchema(snapshot);
            }
        }
        try (Connection snapshot = open(snapshotFile, false)) {
            DatabaseMigrator.migrateBackupCopy(snapshot);
            validateDatabase(snapshot, DatabaseMigrator.LATEST_SCHEMA_VERSION, validator);
            return validateCurrentSchema(snapshot);
        }
    }

    private static void validateDatabase(Connection snapshot, int version, DocumentPathValidator validator)
            throws IOException, SQLException {
        if (!DatabaseConnection.passesIntegrityChecks(snapshot, version) || !hasRequiredColumns(snapshot, version)) {
            throw new IOException("La base de datos del respaldo está dañada o incompleta.");
        }
        try (Statement statement = snapshot.createStatement();
             ResultSet documents = statement.executeQuery("SELECT RutaAlmacenamiento FROM Documento")) {
            while (documents.next()) {
                validator.validate(documents.getString(1));
            }
        }
    }

    private static Optional<Credentials> validateCurrentSchema(Connection snapshot) throws IOException, SQLException {
        try (Connection reference = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            DatabaseConnection.executeSqlScript(reference, "/db/db_schema.sql");
            if (!readUserTableDefinition(reference).equals(readUserTableDefinition(snapshot))) {
                throw new IOException("La definición de la tabla Usuario del respaldo no coincide con el esquema.");
            }
            if (!readTriggers(reference).equals(readTriggers(snapshot))) {
                throw new IOException("Los disparadores de la base de datos del respaldo no coinciden con el esquema.");
            }
        }
        return validateUser(snapshot);
    }

    private static String readUserTableDefinition(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT sql FROM sqlite_schema WHERE type = 'table' AND name = 'Usuario'")) {
            return rows.next() ? normalizeDefinition(rows.getString(1)) : "";
        }
    }

    private static Optional<Credentials> validateUser(Connection snapshot) throws IOException, SQLException {
        try {
            Optional<Usuario> incomingUser = UsuarioDAO.find(snapshot);
            if (incomingUser.isEmpty()) {
                return Optional.empty();
            }
            Usuario user = incomingUser.get();
            if (user.nombreCompleto().isBlank() || user.nombreUsuario().isBlank()) {
                throw new IOException("La cuenta del respaldo debe tener nombre completo y nombre de usuario.");
            }
        } catch (DateTimeParseException invalidDate) {
            throw new IOException("La fecha de creación de la cuenta del respaldo no es válida.", invalidDate);
        }

        String invalidCredentialsMessage = "Las credenciales de la cuenta del respaldo no son válidas.";
        try {
            Optional<Credentials> account = UsuarioDAO.findCredentials(snapshot);
            Credentials credentials = account.orElseThrow();
            if (credentials.passwordIterations() < Credentials.MIN_ITERATIONS
                    || credentials.passwordIterations() > Credentials.MAX_ITERATIONS
                    || !hasValidHashAndSalt(credentials.passwordHash(), credentials.passwordSalt())
                    || !hasValidHashAndSalt(credentials.recoveryCodeHash(), credentials.recoveryCodeSalt())) {
                throw new IOException(invalidCredentialsMessage);
            }
            return account;
        } catch (IllegalArgumentException invalidCredentials) {
            throw new IOException(invalidCredentialsMessage, invalidCredentials);
        }
    }

    private static boolean hasValidHashAndSalt(String hash, String salt) {
        Base64.Decoder decoder = Base64.getDecoder();
        return decoder.decode(hash).length == Credentials.HASH_BYTES
                && decoder.decode(salt).length >= Credentials.SALT_BYTES;
    }

    private static String normalizeDefinition(String sql) {
        return sql.strip().replaceAll("\\s+", " ");
    }

    private static Map<String, String> readTriggers(Connection connection) throws SQLException {
        Map<String, String> triggers = new HashMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT name, sql FROM sqlite_schema WHERE type = 'trigger'")) {
            while (rows.next()) {
                triggers.put(rows.getString(1), normalizeDefinition(rows.getString(2)));
            }
        }
        return triggers;
    }

    private static boolean hasRequiredColumns(Connection connection, int version) throws SQLException {
        for (Map.Entry<String, List<String>> table : BASE_COLUMNS.entrySet()) {
            if (!DatabaseConnection.hasRequiredColumns(connection, table.getKey(), table.getValue())) {
                return false;
            }
        }
        return DatabaseConnection.hasRequiredColumns(connection, "PlanAcademico",
                version < 2 ? List.of("Activo") : PLAN_COLUMNS_V2);
    }

    private static Connection open(Path file, boolean readOnly) throws SQLException {
        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(readOnly);
        config.enforceForeignKeys(true);
        if (!readOnly) {
            config.setJournalMode(SQLiteConfig.JournalMode.DELETE);
        }
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file, config.toProperties());
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA trusted_schema = OFF");
            return connection;
        } catch (SQLException failure) {
            try {
                connection.close();
            } catch (SQLException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    @FunctionalInterface
    public interface DocumentPathValidator {
        void validate(String storedPath) throws IOException;
    }
}
