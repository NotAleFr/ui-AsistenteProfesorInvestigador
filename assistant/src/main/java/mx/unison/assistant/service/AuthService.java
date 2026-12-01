package mx.unison.assistant.service;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.data.UsuarioDAO;
import mx.unison.assistant.data.UsuarioDAO.Credentials;
import mx.unison.assistant.model.Usuario;

public final class AuthService {
    private static final int MIN_ITERATIONS = Credentials.MIN_ITERATIONS;
    private static final int CURRENT_ITERATIONS = 210_000;
    private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UsuarioDAO usuarioDAO;

    public AuthService(UsuarioDAO usuarioDAO) {
        this.usuarioDAO = usuarioDAO;
    }

    public boolean hasUser() throws SQLException {
        return getCurrentUser().isPresent();
    }

    public Optional<Usuario> getCurrentUser() throws SQLException {
        return usuarioDAO.find();
    }

    public String register(String nombreCompleto, String nombreUsuario, char[] password, char[] confirmPassword)
            throws SQLException {
        try {
            String academicName = requireText(nombreCompleto, "Escribe tu nombre completo.");
            String username = requireText(nombreUsuario, "Escribe un nombre de usuario.");
            validateNewPassword(password, confirmPassword);
            synchronized (DatabaseConnection.class) {
                if (hasUser()) {
                    throw new IllegalStateException("Ya existe una cuenta local.");
                }
                SecretHash passwordHash = hash(password, CURRENT_ITERATIONS);
                String recoveryCode = generateRecoveryCode();
                SecretHash recoveryHash = hashRecoveryCode(recoveryCode, CURRENT_ITERATIONS);
                usuarioDAO.insert(academicName, username, passwordHash.hash(), passwordHash.salt(),
                        CURRENT_ITERATIONS, recoveryHash.hash(), recoveryHash.salt());
                return recoveryCode;
            }
        } finally {
            clear(password, confirmPassword);
        }
    }

    public boolean login(char[] password) throws SQLException {
        return login(null, password, false);
    }

    public boolean login(String nombreUsuario, char[] password) throws SQLException {
        return login(nombreUsuario, password, true);
    }

    private boolean login(String nombreUsuario, char[] password, boolean verifyUsername) throws SQLException {
        try {
            synchronized (DatabaseConnection.class) {
                Optional<Credentials> account = usuarioDAO.findCredentials();
                if (account.isEmpty()) {
                    return false;
                }
                Credentials credentials = account.get();
                boolean validPassword = matchesPassword(password, credentials);
                return validPassword && (!verifyUsername || credentials.nombreUsuario().equals(normalize(nombreUsuario)));
            }
        } finally {
            clear(password);
        }
    }

    public String resetPasswordWithCode(String nombreUsuario, String recoveryCode,
            char[] newPassword, char[] confirmPassword) throws SQLException {
        char[] code = normalize(recoveryCode).toUpperCase(Locale.ROOT).toCharArray();
        try {
            validateNewPassword(newPassword, confirmPassword);
            synchronized (DatabaseConnection.class) {
                Credentials credentials = requireCredentials();
                boolean validCode = matches(code, credentials.recoveryCodeHash(), credentials.recoveryCodeSalt(),
                        credentials.passwordIterations());
                if (!validCode || !credentials.nombreUsuario().equals(normalize(nombreUsuario))) {
                    throw new IllegalArgumentException("El usuario o el código de recuperación es incorrecto.");
                }
                SecretHash passwordHash = hash(newPassword, CURRENT_ITERATIONS);
                String newCode = generateRecoveryCode();
                SecretHash recoveryHash = hashRecoveryCode(newCode, CURRENT_ITERATIONS);
                usuarioDAO.updatePasswordAndRecoveryCode(passwordHash.hash(), passwordHash.salt(),
                        CURRENT_ITERATIONS, recoveryHash.hash(), recoveryHash.salt());
                return newCode;
            }
        } finally {
            clear(code, newPassword, confirmPassword);
        }
    }

    public void changePassword(char[] currentPassword, char[] newPassword, char[] confirmPassword)
            throws SQLException {
        try {
            validateNewPassword(newPassword, confirmPassword);
            synchronized (DatabaseConnection.class) {
                int storedIterations = verifyCurrentPassword(currentPassword);
                // La contraseña y el código de recuperación comparten el número de iteraciones.
                SecretHash passwordHash = hash(newPassword, storedIterations);
                usuarioDAO.updatePassword(passwordHash.hash(), passwordHash.salt());
            }
        } finally {
            clear(currentPassword, newPassword, confirmPassword);
        }
    }

    public String regenerateRecoveryCode(char[] currentPassword) throws SQLException {
        try {
            synchronized (DatabaseConnection.class) {
                int storedIterations = verifyCurrentPassword(currentPassword);
                String code = generateRecoveryCode();
                SecretHash recoveryHash = hashRecoveryCode(code, storedIterations);
                usuarioDAO.updateRecoveryCode(recoveryHash.hash(), recoveryHash.salt());
                return code;
            }
        } finally {
            clear(currentPassword);
        }
    }

    public String getAcademicName() throws SQLException {
        return getCurrentUser().map(Usuario::nombreCompleto).orElse("");
    }

    public void updateAcademicName(String nombreCompleto) throws SQLException {
        synchronized (DatabaseConnection.class) {
            usuarioDAO.updateProfile(requireText(nombreCompleto, "Escribe tu nombre completo."));
        }
    }

    private Credentials requireCredentials() throws SQLException {
        return usuarioDAO.findCredentials().orElseThrow(
                () -> new IllegalStateException("No hay una cuenta local registrada."));
    }

    private int verifyCurrentPassword(char[] password) throws SQLException {
        Credentials credentials = requireCredentials();
        if (!matchesPassword(password, credentials)) {
            throw new IllegalArgumentException("La contraseña actual es incorrecta.");
        }
        return (int) credentials.passwordIterations();
    }

    private static boolean matchesPassword(char[] password, Credentials credentials) {
        return matches(password, credentials.passwordHash(), credentials.passwordSalt(),
                credentials.passwordIterations());
    }

    private static boolean matches(char[] secret, String storedHash, String storedSalt, long iterations) {
        if (secret == null || iterations < MIN_ITERATIONS || iterations > Credentials.MAX_ITERATIONS) {
            return false;
        }
        byte[] expectedHash = null;
        byte[] calculatedHash = null;
        try {
            expectedHash = Base64.getDecoder().decode(storedHash);
            byte[] salt = Base64.getDecoder().decode(storedSalt);
            if (salt.length < Credentials.SALT_BYTES || expectedHash.length != Credentials.HASH_BYTES) {
                return false;
            }
            calculatedHash = deriveKey(secret, salt, (int) iterations);
            return MessageDigest.isEqual(expectedHash, calculatedHash);
        } catch (IllegalArgumentException invalidEncoding) {
            return false;
        } finally {
            if (expectedHash != null) {
                Arrays.fill(expectedHash, (byte) 0);
            }
            if (calculatedHash != null) {
                Arrays.fill(calculatedHash, (byte) 0);
            }
        }
    }

    private static SecretHash hash(char[] secret, int iterations) {
        byte[] salt = new byte[Credentials.SALT_BYTES];
        RANDOM.nextBytes(salt);
        byte[] derivedKey = deriveKey(secret, salt, iterations);
        try {
            return new SecretHash(Base64.getEncoder().encodeToString(derivedKey),
                    Base64.getEncoder().encodeToString(salt));
        } finally {
            Arrays.fill(derivedKey, (byte) 0);
        }
    }

    private static SecretHash hashRecoveryCode(String recoveryCode, int iterations) {
        char[] code = recoveryCode.toCharArray();
        try {
            return hash(code, iterations);
        } finally {
            clear(code);
        }
    }

    private static byte[] deriveKey(char[] secret, byte[] salt, int iterations) {
        PBEKeySpec keySpec = new PBEKeySpec(secret, salt, iterations, Credentials.HASH_BYTES * Byte.SIZE);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(keySpec).getEncoded();
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("No se pudieron proteger las credenciales.", failure);
        } finally {
            keySpec.clearPassword();
        }
    }

    private static String generateRecoveryCode() {
        StringBuilder code = new StringBuilder("REC");
        for (int group = 0; group < 3; group++) {
            code.append('-');
            for (int index = 0; index < 4; index++) {
                code.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
            }
        }
        return code.toString();
    }

    private static void validateNewPassword(char[] password, char[] confirmation) {
        if (password == null || Character.codePointCount(password, 0, password.length) < 8
                || containsWhitespace(password)) {
            throw new IllegalArgumentException("La contraseña debe tener al menos 8 caracteres y no incluir espacios.");
        }
        if (!Arrays.equals(password, confirmation)) {
            throw new IllegalArgumentException("Las contraseñas no coinciden.");
        }
    }

    private static boolean containsWhitespace(char[] password) {
        for (char character : password) {
            if (Character.isWhitespace(character)) {
                return true;
            }
        }
        return false;
    }

    private static String requireText(String text, String errorMessage) {
        String normalizedText = normalize(text);
        if (normalizedText.isEmpty()) {
            throw new IllegalArgumentException(errorMessage);
        }
        return normalizedText;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.strip();
    }

    private static void clear(char[]... secrets) {
        for (char[] secret : secrets) {
            if (secret != null) {
                Arrays.fill(secret, '\0');
            }
        }
    }

    private record SecretHash(String hash, String salt) {}
}
