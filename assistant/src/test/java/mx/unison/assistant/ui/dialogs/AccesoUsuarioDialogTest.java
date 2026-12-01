package mx.unison.assistant.ui.dialogs;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import java.util.concurrent.FutureTask;
import javax.swing.*;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.service.AppServices;

class AccesoUsuarioDialogTest {
    @TempDir
    Path tempDir;

    private final AppServices services = new AppServices();

    @BeforeEach
    void configureDatabase() {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        DatabaseConnection.setDbFilePath(tempDir.resolve("base_datos.db").toString());
    }

    @AfterEach
    void resetDatabasePath() {
        DatabaseConnection.setDbFilePath(null);
    }

    @Test
    void registrationRequiresConfirmingSavedCodeAndSubsequentLoginChecksPassword() throws Exception {
        onEdt(() -> {
            AccesoUsuarioDialog setup = new AccesoUsuarioDialog(null, services);
            FutureTask<Void> register = interact(setup, () -> {
                assertNotNull(visible(setup.getContentPane(), JLabel.class, "Paso 1 de 2"));
                assertNotNull(visible(setup.getContentPane(), JLabel.class, "Mínimo 8 caracteres, sin espacios"));
                type(setup, "Nombre completo", "Ana Morales");
                type(setup, "Usuario", "ana");
                type(setup, "Contraseña", "con espacio");
                type(setup, "Confirmar contraseña", "con espacio");
                button(setup, "Crear cuenta").doClick();
                var layout = (java.awt.BorderLayout) setup.getContentPane().getLayout();
                var errorMessage = (JTextArea) layout.getLayoutComponent(java.awt.BorderLayout.SOUTH);
                assertEquals("La contraseña debe tener al menos 8 caracteres y no incluir espacios.",
                        errorMessage.getText());
                assertTrue(errorMessage.getLineWrap());
                assertFalse(services.auth.hasUser());

                type(setup, "Contraseña", "secreto1");
                type(setup, "Confirmar contraseña", "distinta");
                button(setup, "Crear cuenta").doClick();
                assertFalse(services.auth.hasUser());

                type(setup, "Contraseña", "secreto1");
                type(setup, "Confirmar contraseña", "secreto1");
                button(setup, "Crear cuenta").doClick();
                assertTrue(services.auth.hasUser());
                confirmCode(setup);
            });
            assertTrue(setup.showSetup());
            register.get();

            AccesoUsuarioDialog login = new AccesoUsuarioDialog(null, services);
            FutureTask<Void> authenticate = interact(login, () -> {
                assertNotNull(visible(login.getContentPane(), JLabel.class, "Usuario: ana"));
                assertNull(visible(login.getContentPane(), JLabel.class, "Usuario"));
                type(login, "Contraseña", "incorrecta");
                button(login, "Entrar").doClick();
                assertTrue(login.isVisible());
                assertEquals(0, ((JPasswordField) field(login, "Contraseña")).getPassword().length);
                type(login, "Contraseña", "secreto1");
                button(login, "Entrar").doClick();
            });
            assertTrue(login.showLogin());
            authenticate.get();
        });
    }

    @Test
    void recoveryReturnsToCodeCardAndClosingAccessDoesNotAuthenticate() throws Exception {
        String recoveryCode = services.auth.register("Ana Morales", "ana", "anterior".toCharArray(),
                "anterior".toCharArray());
        onEdt(() -> {
            AccesoUsuarioDialog recovery = new AccesoUsuarioDialog(null, services);
            FutureTask<Void> recover = interact(recovery, () -> {
                button(recovery, "Usar código de recuperación").doClick();
                type(recovery, "Código de recuperación", recoveryCode);
                type(recovery, "Nueva contraseña", "nueva123");
                type(recovery, "Confirmar contraseña", "nueva123");
                button(recovery, "Restablecer contraseña").doClick();
                confirmCode(recovery);
            });
            assertTrue(recovery.showLogin());
            recover.get();
            assertTrue(services.auth.login("ana", "nueva123".toCharArray()));

            AccesoUsuarioDialog cancel = new AccesoUsuarioDialog(null, services);
            SwingUtilities.invokeLater(cancel::dispose);
            assertFalse(cancel.showLogin());
        });
    }

    @Test
    void factoryResetRequiresConfirmationWordAndClearsUserAndPlans() throws Exception {
        services.auth.register("Ana Morales", "ana", "anterior".toCharArray(), "anterior".toCharArray());
        services.planes.createPlan("Plan 2026-1", 2026, "2026-1");
        assertTrue(services.auth.hasUser());
        assertEquals(1, services.planes.listPlans().size());

        onEdt(() -> {
            RestablecerAppDialog resetDialog = new RestablecerAppDialog(null, services);
            FutureTask<Void> confirmReset = new FutureTask<>(() -> {
                try {
                    JButton resetButton = visible(resetDialog.getContentPane(), JButton.class, "Restablecer");
                    assertNotNull(resetButton);
                    assertFalse(resetButton.isEnabled());

                    JLabel confirmLabel = visible(resetDialog.getContentPane(), JLabel.class,
                            "Escribe BORRAR para confirmar");
                    assertNotNull(confirmLabel);
                    JTextField confirmField = (JTextField) confirmLabel.getLabelFor();
                    confirmField.setText("borrar");
                    assertFalse(resetButton.isEnabled());

                    confirmField.setText("BORRAR");
                    assertTrue(resetButton.isEnabled());
                    resetButton.doClick();
                    return null;
                } finally {
                    if (resetDialog.isVisible()) {
                        resetDialog.dispose();
                    }
                }
            });
            SwingUtilities.invokeLater(confirmReset);
            assertTrue(resetDialog.showDialog());
            confirmReset.get();
        });

        assertFalse(services.auth.hasUser());
        assertTrue(services.planes.listPlans().isEmpty());
        assertFalse(services.catalogo.getCategories().isEmpty());
    }

    private static void confirmCode(AccesoUsuarioDialog dialog) {
        assertNotNull(visible(dialog.getContentPane(), JLabel.class, "Paso 2 de 2 | Solo se muestra una vez"));
        dialog.dispatchEvent(new WindowEvent(dialog, WindowEvent.WINDOW_CLOSING));
        assertTrue(dialog.isVisible());
        assertTrue(button(dialog, "Copiar código").isEnabled());
        assertTrue(button(dialog, "Guardar .txt").isEnabled());
        JButton enter = button(dialog, "Entrar al asistente");
        var buttonBounds = SwingUtilities.convertRectangle(enter.getParent(), enter.getBounds(), dialog.getContentPane());
        assertTrue(dialog.getContentPane().getBounds().contains(buttonBounds), buttonBounds.toString());
        assertTrue(enter.getHeight() >= enter.getPreferredSize().height);
        assertFalse(enter.isEnabled());
        JCheckBox confirmation = visible(dialog.getContentPane(), JCheckBox.class,
                "Ya guardé mi código en un lugar seguro");
        assertNotNull(confirmation);
        confirmation.doClick();
        assertTrue(enter.isEnabled());
        enter.doClick();
    }

    private static void onEdt(CheckedAction action) throws Exception {
        FutureTask<Void> test = new FutureTask<>(() -> {
            FlatLaf.registerCustomDefaultsSource("theme");
            FlatLightLaf.setup();
            action.run();
            return null;
        });
        SwingUtilities.invokeAndWait(test);
        test.get();
    }

    private static FutureTask<Void> interact(AccesoUsuarioDialog dialog, CheckedAction action) {
        FutureTask<Void> interaction = new FutureTask<>(() -> {
            try {
                action.run();
                return null;
            } finally {
                if (dialog.isVisible()) {
                    dialog.dispose();
                }
            }
        });
        SwingUtilities.invokeLater(interaction);
        return interaction;
    }

    private static JButton button(AccesoUsuarioDialog dialog, String text) {
        JButton button = visible(dialog.getContentPane(), JButton.class, text);
        assertNotNull(button, text);
        return button;
    }

    private static JTextField field(AccesoUsuarioDialog dialog, String label) {
        JLabel fieldLabel = visible(dialog.getContentPane(), JLabel.class, label);
        assertNotNull(fieldLabel, label);
        return (JTextField) fieldLabel.getLabelFor();
    }

    private static void type(AccesoUsuarioDialog dialog, String label, String text) {
        field(dialog, label).setText(text);
    }

    private static <T extends Component> T visible(Container root, Class<T> type, String text) {
        for (Component child : root.getComponents()) {
            if (!child.isVisible()) {
                continue;
            }
            if (type.isInstance(child)) {
                String childText = child instanceof AbstractButton button ? button.getText() : ((JLabel) child).getText();
                if (text.equals(childText)) {
                    return type.cast(child);
                }
            }
            if (child instanceof Container container) {
                T match = visible(container, type, text);
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }

    @FunctionalInterface
    private interface CheckedAction {
        void run() throws Exception;
    }
}
