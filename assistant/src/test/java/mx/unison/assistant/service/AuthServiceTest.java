package mx.unison.assistant.service;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Base64;
import java.util.List;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.data.UsuarioDAO;
import mx.unison.assistant.model.Usuario;

class AuthServiceTest {
    private static final String USERNAME = "amorales";
    private static final String PASSWORD = "claveuno";
    private static final String NEW_PASSWORD = "otraClave";

    @TempDir
    Path tempDir;

    private final UsuarioDAO users = new UsuarioDAO();
    private final AuthService auth = new AuthService(users);

    @BeforeEach
    void configureDatabase() {
        DatabaseConnection.setDbFilePath(tempDir.resolve("base_datos.db").toString());
    }

    @AfterEach
    void resetDatabasePath() {
        DatabaseConnection.setDbFilePath(null);
    }

    @Test
    void registersWithSaltedPbkdf2ForBothSecretsAndClearsInput() throws Exception {
        assertFalse(auth.hasUser());
        assertEquals("", auth.getAcademicName());
        char[] password = PASSWORD.toCharArray();
        char[] confirmation = PASSWORD.toCharArray();
        String code = auth.register(" Ana Morales ", USERNAME, password, confirmation);
        assertTrue(code.matches("REC-[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}"));
        assertArrayEquals(new char[password.length], password);
        assertArrayEquals(new char[confirmation.length], confirmation);

        Usuario account = auth.getCurrentUser().orElseThrow();
        assertEquals("Ana Morales", account.nombreCompleto());
        assertEquals(USERNAME, account.nombreUsuario());
        assertNotNull(account.fechaCreacion());

        UsuarioDAO.Credentials credentials = users.findCredentials().orElseThrow();
        assertTrue(credentials.passwordIterations() >= 210_000);
        assertNotEquals(credentials.passwordSalt(), credentials.recoveryCodeSalt());
        int iterations = Math.toIntExact(credentials.passwordIterations());
        assertPbkdf2(PASSWORD, credentials.passwordSalt(), iterations, credentials.passwordHash());
        assertPbkdf2(code, credentials.recoveryCodeSalt(), iterations, credentials.recoveryCodeHash());
        assertThrows(IllegalStateException.class, this::register);
    }

    @Test
    void validatesUsernameAndPasswordAndClearsRejectedInput() throws Exception {
        register();
        assertTrue(auth.login(USERNAME, PASSWORD.toCharArray()));
        assertFalse(auth.login("otro", PASSWORD.toCharArray()));
        assertTrue(auth.login(PASSWORD.toCharArray()));
        assertFalse(auth.login("incorrecta".toCharArray()));
        char[] wrongPassword = "incorrecta".toCharArray();
        assertFalse(auth.login(USERNAME, wrongPassword));
        assertArrayEquals(new char[wrongPassword.length], wrongPassword);
    }

    @Test
    void passwordRulesApplyToRegistrationChangeAndRecovery() throws Exception {
        List<String> invalidPasswords = List.of("", "clavec1", "clave con espacio", "clave\tsegura", "clave\u2003segura");
        String message = "La contraseña debe tener al menos 8 caracteres y no incluir espacios.";
        for (String invalidPassword : invalidPasswords) {
            char[] password = invalidPassword.toCharArray();
            assertEquals(message, assertThrows(IllegalArgumentException.class,
                    () -> auth.register("Ana Morales", USERNAME, password, invalidPassword.toCharArray())).getMessage());
            assertArrayEquals(new char[password.length], password);
        }
        assertFalse(auth.hasUser());
        String recoveryCode = register();
        var originalCredentials = users.findCredentials().orElseThrow();
        for (String invalidPassword : invalidPasswords) {
            assertEquals(message, assertThrows(IllegalArgumentException.class, () -> auth.changePassword(
                    PASSWORD.toCharArray(), invalidPassword.toCharArray(), invalidPassword.toCharArray())).getMessage());
            assertEquals(message, assertThrows(IllegalArgumentException.class, () -> auth.resetPasswordWithCode(
                    USERNAME, recoveryCode, invalidPassword.toCharArray(), invalidPassword.toCharArray())).getMessage());
        }
        assertEquals(originalCredentials, users.findCredentials().orElseThrow());
    }

    @Test
    void invalidRecoveryLeavesCredentialsIntactAndValidRecoveryRotatesCode() throws Exception {
        String originalCode = register();
        UsuarioDAO.Credentials original = users.findCredentials().orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> reset("otro", originalCode));
        assertThrows(IllegalArgumentException.class, () -> reset(USERNAME, "REC-2222-2222-2222"));
        assertEquals(original, users.findCredentials().orElseThrow());

        String rotatedCode = reset(USERNAME, originalCode);
        assertNotEquals(originalCode, rotatedCode);
        assertFalse(auth.login(USERNAME, PASSWORD.toCharArray()));
        assertTrue(auth.login(USERNAME, NEW_PASSWORD.toCharArray()));
        assertThrows(IllegalArgumentException.class, () -> reset(USERNAME, originalCode));
        assertNotEquals(rotatedCode, reset(USERNAME, rotatedCode));
    }

    @Test
    void changesPasswordAndRegeneratesCodeOnlyWithCurrentPassword() throws Exception {
        String originalCode = register();
        assertThrows(IllegalArgumentException.class, () -> auth.changePassword(
                "incorrecta".toCharArray(), NEW_PASSWORD.toCharArray(), NEW_PASSWORD.toCharArray()));
        auth.changePassword(PASSWORD.toCharArray(), NEW_PASSWORD.toCharArray(), NEW_PASSWORD.toCharArray());
        assertFalse(auth.login(USERNAME, PASSWORD.toCharArray()));
        assertTrue(auth.login(USERNAME, NEW_PASSWORD.toCharArray()));
        assertThrows(IllegalArgumentException.class, () -> auth.regenerateRecoveryCode(PASSWORD.toCharArray()));
        String newCode = auth.regenerateRecoveryCode(NEW_PASSWORD.toCharArray());
        assertNotEquals(originalCode, newCode);
        assertThrows(IllegalArgumentException.class, () -> reset(USERNAME, originalCode));
        assertNotEquals(newCode, reset(USERNAME, newCode));
    }

    @Test
    void usesStoredIterationsForRecoveryAfterPasswordChangeAndCodeRegeneration() throws Exception {
        int storedIterations = 210_001;
        String originalCode = "REC-AAAA-BBBB-CCCC";
        String passwordSalt = Base64.getEncoder().encodeToString(new byte[16]);
        String recoverySalt = Base64.getEncoder().encodeToString(new byte[17]);
        users.insert("Ana Morales", USERNAME,
                Base64.getEncoder().encodeToString(pbkdf2(PASSWORD, passwordSalt, storedIterations)),
                passwordSalt, storedIterations,
                Base64.getEncoder().encodeToString(pbkdf2(originalCode, recoverySalt, storedIterations)),
                recoverySalt);

        auth.changePassword(PASSWORD.toCharArray(), NEW_PASSWORD.toCharArray(), NEW_PASSWORD.toCharArray());
        assertTrue(auth.login(USERNAME, NEW_PASSWORD.toCharArray()));
        String regeneratedCode = auth.regenerateRecoveryCode(NEW_PASSWORD.toCharArray());
        assertEquals(storedIterations, users.findCredentials().orElseThrow().passwordIterations());
        assertThrows(IllegalArgumentException.class, () -> reset(USERNAME, originalCode));
        assertNotEquals(regeneratedCode, reset(USERNAME, regeneratedCode));
    }

    @Test
    void resetFullDatabaseClearsPlansAndPreservesWholeAccount() throws Exception {
        register();
        auth.updateAcademicName(" Ana Morales Ruiz ");
        Usuario expectedProfile = auth.getCurrentUser().orElseThrow();
        UsuarioDAO.Credentials expectedCredentials = users.findCredentials().orElseThrow();
        try (Connection connection = DatabaseConnection.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO PlanAcademico (NombrePlan, AnioPlan, PeriodoPlan) VALUES ('Plan', 2026, '2026-1')
                    """);
        }

        DatabaseConnection.resetFullDatabase();

        assertEquals("Ana Morales Ruiz", auth.getAcademicName());
        assertEquals(expectedProfile, auth.getCurrentUser().orElseThrow());
        assertEquals(expectedCredentials, users.findCredentials().orElseThrow());
        assertTrue(new AppServices().planes.listPlans().isEmpty());
    }

    @Test
    void annualPdfAndXlsxUseCurrentProfileAtExportTime() throws Exception {
        AppServices services = new AppServices();
        register();
        auth.updateAcademicName("Dra. Ana Morales Ruiz");

        Path pdf = services.reportes.exportAnnualReport(2026, tempDir.resolve("anual.pdf")).getArchivoPrincipal();
        PdfReader reader = new PdfReader(Files.readAllBytes(pdf));
        try {
            assertTrue(new PdfTextExtractor(reader).getTextFromPage(1).contains("Dra. Ana Morales Ruiz"));
        } finally {
            reader.close();
        }

        auth.updateAcademicName("Dra. Ana Morales");
        Path xlsx = services.reportes.exportAnnualReportXlsx(2026, tempDir.resolve("anual.xlsx"));
        try (InputStream input = Files.newInputStream(xlsx); XSSFWorkbook workbook = new XSSFWorkbook(input)) {
            assertEquals("Dra. Ana Morales", workbook.getSheetAt(0).getRow(4).getCell(1).getStringCellValue());
        }
    }

    private String register() throws Exception {
        return auth.register(" Ana Morales ", USERNAME, PASSWORD.toCharArray(), PASSWORD.toCharArray());
    }

    private String reset(String username, String code) throws Exception {
        return auth.resetPasswordWithCode(username, code, NEW_PASSWORD.toCharArray(), NEW_PASSWORD.toCharArray());
    }

    private static void assertPbkdf2(String secret, String encodedSalt, int iterations, String expectedHash)
            throws Exception {
        assertArrayEquals(Base64.getDecoder().decode(expectedHash), pbkdf2(secret, encodedSalt, iterations));
    }

    private static byte[] pbkdf2(String secret, String encodedSalt, int iterations) throws Exception {
        byte[] salt = Base64.getDecoder().decode(encodedSalt);
        assertTrue(salt.length >= 16);
        PBEKeySpec spec = new PBEKeySpec(secret.toCharArray(), salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }
}
