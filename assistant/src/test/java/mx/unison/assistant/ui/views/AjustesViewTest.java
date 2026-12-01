package mx.unison.assistant.ui.views;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.*;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.ui.dialogs.CuentaLocalDialog;

class AjustesViewTest {
    @TempDir
    Path tempDir;

    private final AppServices services = new AppServices();

    @BeforeEach
    void createAccount() throws Exception {
        DatabaseConnection.setDbFilePath(tempDir.resolve("base_datos.db").toString());
        services.auth.register("Ana Morales", "ana", "secreto1".toCharArray(), "secreto1".toCharArray());
    }

    @AfterEach
    void resetDatabasePath() {
        DatabaseConnection.setDbFilePath(null);
    }

    @Test
    void showsAccountAndBackupActionsInOrderWithDangerStyles() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            prepareTheme();
            AjustesView view = new AjustesView(services);
            List<JButton> buttons = components(view, JButton.class);
            assertEquals(List.of("Administrar cuenta", "Administrar catálogo", "Exportar respaldo (.zip)",
                    "Importar respaldo (.zip)", "Restaurar catálogo", "Restablecer todo"),
                    buttons.stream().map(JButton::getText).toList());
            assertEquals("dangerOutline", buttons.get(3).getClientProperty("FlatLaf.styleClass"));
            assertEquals("danger", buttons.get(5).getClientProperty("FlatLaf.styleClass"));
            assertTrue(hasLabel(view, "Cuenta local (Ana Morales)"));
            assertTrue(hasLabel(view, "Acciones que modifican tus datos"));
            assertTrue(components(view, JTextArea.class).stream()
                    .anyMatch(description -> description.getText().contains("Conserva tu cuenta local.")));
        });
    }

    @Test
    void accountEditUpdatesSettingsTitleAndNotifiesTheMainWindow() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        FutureTask<Void> test = new FutureTask<>(() -> {
            prepareTheme();
            AjustesView view = new AjustesView(services);
            AtomicInteger refreshCount = new AtomicInteger();
            view.setOnDataChanged(refreshCount::incrementAndGet);
            FutureTask<Void> edit = new FutureTask<>(() -> {
                for (Window window : Window.getWindows()) {
                    if (window instanceof CuentaLocalDialog account && account.isVisible()) {
                        try {
                            JTextField nameField = components(account, JTextField.class).getFirst();
                            nameField.setText("Ana Morales Ruiz");
                            for (JButton button : components(account, JButton.class)) {
                                if ("Guardar nombre".equals(button.getText())) {
                                    button.doClick();
                                    return null;
                                }
                            }
                        } finally {
                            account.dispose();
                        }
                    }
                }
                fail("No se abrió el diálogo de cuenta.");
                return null;
            });
            SwingUtilities.invokeLater(edit);
            components(view, JButton.class).getFirst().doClick();
            edit.get();
            assertEquals(1, refreshCount.get());
            assertTrue(hasLabel(view, "Cuenta local (Ana Morales Ruiz)"));
            return null;
        });
        SwingUtilities.invokeAndWait(test);
        test.get();
    }

    private static boolean hasLabel(AjustesView view, String text) {
        return components(view, JLabel.class).stream().anyMatch(label -> text.equals(label.getText()));
    }

    private static void prepareTheme() {
        FlatLaf.registerCustomDefaultsSource("theme");
        FlatLightLaf.setup();
    }

    private static <T extends Component> List<T> components(Container root, Class<T> type) {
        List<T> matches = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                matches.add(type.cast(child));
            }
            if (child instanceof Container container) {
                matches.addAll(components(container, type));
            }
        }
        return matches;
    }
}
