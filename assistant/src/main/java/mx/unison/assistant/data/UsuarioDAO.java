package mx.unison.assistant.data;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Optional;

import mx.unison.assistant.model.Usuario;

public final class UsuarioDAO {
    public record Credentials(String nombreUsuario, String fechaCreacion, String passwordHash,
            String passwordSalt, long passwordIterations, String recoveryCodeHash, String recoveryCodeSalt) {
        public static final int MIN_ITERATIONS = 210_000;
        public static final int MAX_ITERATIONS = 2_000_000;
        public static final int SALT_BYTES = 16;
        public static final int HASH_BYTES = 32;
    }

    public Optional<Usuario> find() throws SQLException {
        try (Connection connection = DatabaseConnection.getConnection()) {
            return find(connection);
        }
    }

    static Optional<Usuario> find(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                     "SELECT NombreCompleto, NombreUsuario, FechaCreacion FROM Usuario WHERE IdUsuario = 1");
             ResultSet rows = statement.executeQuery()) {
            if (!rows.next()) {
                return Optional.empty();
            }
            return Optional.of(new Usuario(rows.getString("NombreCompleto"), rows.getString("NombreUsuario"),
                    LocalDateTime.parse(rows.getString("FechaCreacion").replace(' ', 'T'))));
        }
    }

    public Optional<Credentials> findCredentials() throws SQLException {
        try (Connection connection = DatabaseConnection.getConnection()) {
            return findCredentials(connection);
        }
    }

    static Optional<Credentials> findCredentials(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT NombreUsuario, FechaCreacion, PasswordHash, PasswordSalt, PasswordIterations,
                       RecoveryCodeHash, RecoveryCodeSalt
                  FROM Usuario WHERE IdUsuario = 1
                """);
             ResultSet rows = statement.executeQuery()) {
            if (!rows.next()) {
                return Optional.empty();
            }
            return Optional.of(new Credentials(rows.getString("NombreUsuario"), rows.getString("FechaCreacion"),
                    rows.getString("PasswordHash"), rows.getString("PasswordSalt"),
                    rows.getLong("PasswordIterations"), rows.getString("RecoveryCodeHash"),
                    rows.getString("RecoveryCodeSalt")));
        }
    }

    public void insert(String nombreCompleto, String nombreUsuario, String passwordHash, String passwordSalt,
            int passwordIterations, String recoveryCodeHash, String recoveryCodeSalt) throws SQLException {
        update("""
                INSERT INTO Usuario (IdUsuario, NombreCompleto, NombreUsuario, PasswordHash, PasswordSalt,
                                     PasswordIterations, RecoveryCodeHash, RecoveryCodeSalt)
                VALUES (1, ?, ?, ?, ?, ?, ?, ?)
                """, nombreCompleto, nombreUsuario, passwordHash, passwordSalt, passwordIterations,
                recoveryCodeHash, recoveryCodeSalt);
    }

    public void updatePassword(String passwordHash, String passwordSalt) throws SQLException {
        update("UPDATE Usuario SET PasswordHash = ?, PasswordSalt = ? WHERE IdUsuario = 1", passwordHash, passwordSalt);
    }

    public void updateRecoveryCode(String recoveryHash, String recoverySalt) throws SQLException {
        update("UPDATE Usuario SET RecoveryCodeHash = ?, RecoveryCodeSalt = ? WHERE IdUsuario = 1",
                recoveryHash, recoverySalt);
    }

    public void updatePasswordAndRecoveryCode(String passwordHash, String passwordSalt, int iterations,
            String recoveryHash, String recoverySalt) throws SQLException {
        update("""
                UPDATE Usuario SET PasswordHash = ?, PasswordSalt = ?, PasswordIterations = ?,
                       RecoveryCodeHash = ?, RecoveryCodeSalt = ?
                 WHERE IdUsuario = 1
                """, passwordHash, passwordSalt, iterations, recoveryHash, recoverySalt);
    }

    public void updateProfile(String nombreCompleto) throws SQLException {
        update("UPDATE Usuario SET NombreCompleto = ? WHERE IdUsuario = 1", nombreCompleto);
    }

    private void update(String sql, Object... parameters) throws SQLException {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < parameters.length; index++) {
                statement.setObject(index + 1, parameters[index]);
            }
            if (statement.executeUpdate() != 1) {
                throw new SQLException("No se pudo guardar la cuenta local.");
            }
        }
    }
}
