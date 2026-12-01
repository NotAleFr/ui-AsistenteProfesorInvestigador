package mx.unison.assistant.ui.views;

import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;

import mx.unison.assistant.service.AppServices;

import mx.unison.assistant.ui.common.PageHeader;
import mx.unison.assistant.ui.common.TableCopySupport;
import mx.unison.assistant.ui.common.Ui;
import mx.unison.assistant.ui.dialogs.AccesoUsuarioDialog;
import mx.unison.assistant.ui.dialogs.CatalogoDialog;
import mx.unison.assistant.ui.dialogs.CuentaLocalDialog;

public class AjustesView extends JPanel {
    private static final Logger LOGGER = Logger.getLogger(AjustesView.class.getName());
    private static final String ACCOUNT_TITLE = "Cuenta local";
    private final JLabel accountTitle = new JLabel(ACCOUNT_TITLE);
    static final String PARTIAL_RESET_MESSAGE = "Se borraron los planes y evidencias de la base de datos, pero "
        + "no se pudieron eliminar algunos respaldos o archivos adjuntos (pueden estar abiertos en otro programa "
        + "o sin permisos de escritura). Ciérralos y vuelve a restablecer para terminar de borrarlos.";

    final AppServices services;

    Runnable onDataChanged;

    public AjustesView(AppServices services) {
        this.services = services;
        setLayout(new BorderLayout());
        Ui.applyViewStyle(this);

        add(new PageHeader("Ajustes"), BorderLayout.NORTH);
        add(createOptionsPanel(), BorderLayout.CENTER);
        refreshAccountTitle();
    }

    public void setOnDataChanged(Runnable onDataChanged) {
        this.onDataChanged = onDataChanged;
    }

    private JPanel createOptionsPanel() {
        JPanel list = new JPanel();
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        list.setOpaque(false);

        list.add(createOptionRow(accountTitle,
            "Edita el nombre para reportes, cambia tu contraseña o genera otro código de recuperación.",
            Ui.secondaryButton("Administrar cuenta", this::onManageAccount)));
        list.add(createOptionRow(new JLabel("Mantenimiento del catálogo PEDPD"),
            "Agrega, modifica o elimina categorías, tipos de actividad, opciones de puntaje y acreditaciones permitidas.",
            Ui.secondaryButton("Administrar catálogo", this::onManageCatalog)));
        list.add(createOptionRow(new JLabel("Exportar respaldo completo"),
            "Guarda un paquete con tus planes, evidencias y archivos adjuntos para llevarlo a otro equipo.",
            Ui.secondaryButton("Exportar respaldo (.zip)", this::onExportBackup)));

        JLabel dataActions = new JLabel("Acciones que modifican tus datos");
        dataActions.setForeground(UIManager.getColor("Status.error.foreground"));
        dataActions.setBorder(BorderFactory.createEmptyBorder(18, 0, 8, 0));
        dataActions.setAlignmentX(Component.LEFT_ALIGNMENT);
        list.add(dataActions);
        list.add(createOptionRow(new JLabel("Importar respaldo"),
            "Sustituye los planes, evidencias y adjuntos actuales por los de un paquete .zip previo.",
            Ui.dangerOutlineButton("Importar respaldo (.zip)", this::onImportBackup)));
        list.add(createOptionRow(new JLabel("Restaurar catálogo por defecto"),
            "Restablece los rubros oficiales del Reglamento PEDPD y conserva tus planes, evidencias y rubros propios en uso.",
            Ui.secondaryButton("Restaurar catálogo", this::onRestoreCatalog)));
        list.add(createOptionRow(new JLabel("Restablecer y eliminar toda la información"),
            "Elimina tus planes, evidencias y adjuntos de forma permanente. Conserva tu cuenta local.",
            Ui.dangerButton("Restablecer todo", this::onDeleteAll)));

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        wrapper.add(list, BorderLayout.NORTH);
        return wrapper;
    }

    private JPanel createOptionRow(JLabel title, String descText, JButton actionButton) {
        JPanel row = new JPanel(new BorderLayout(24, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, UIManager.getColor("Panel.borderColor")),
            BorderFactory.createEmptyBorder(12, 0, 12, 0)
        ));

        JPanel textPanel = new JPanel(new BorderLayout(0, 6));
        textPanel.setOpaque(false);

        title.putClientProperty("html.disable", true);
        title.putClientProperty("FlatLaf.style", "font: semibold, size: 15");

        JTextArea description = new JTextArea(descText);
        description.setEditable(false);
        TableCopySupport.makeCopyable(description);
        description.setLineWrap(true);
        description.setWrapStyleWord(true);
        description.setOpaque(false);
        description.setForeground(UIManager.getColor("Text.secondaryForeground"));
        description.setBorder(null);
        description.setSize(new Dimension(520, Short.MAX_VALUE));

        textPanel.add(title, BorderLayout.NORTH);
        textPanel.add(description, BorderLayout.CENTER);

        JPanel buttonWrapper = new JPanel(new GridBagLayout());
        buttonWrapper.setOpaque(false);
        actionButton.setPreferredSize(new Dimension(200, actionButton.getPreferredSize().height));
        buttonWrapper.add(actionButton);

        row.add(textPanel, BorderLayout.CENTER);
        row.add(buttonWrapper, BorderLayout.EAST);
        return row;
    }

    private void refreshAccountTitle() {
        try {
            accountTitle.setText(services.auth.getCurrentUser()
                .map(user -> ACCOUNT_TITLE + " (" + user.nombreCompleto() + ")")
                .orElse(ACCOUNT_TITLE));
        } catch (SQLException failure) {
            LOGGER.log(Level.WARNING, "No se pudo cargar el nombre de la cuenta local.", failure);
            accountTitle.setText(ACCOUNT_TITLE);
        }
    }

    private void onManageAccount() {
        try {
            CuentaLocalDialog dialog = new CuentaLocalDialog(SwingUtilities.getWindowAncestor(this), services);
            dialog.setVisible(true);
            if (dialog.hasProfileChanged()) {
                notifyDataChanged();
            }
        } catch (SQLException failure) {
            showFailure("No se pudo abrir la cuenta local.", failure);
        }
    }

    private void onExportBackup() {
        JFileChooser chooser = backupChooser("Exportar respaldo");
        chooser.setSelectedFile(new File("respaldo-asistente.zip"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path selectedFile = chooser.getSelectedFile().toPath();
        Path destination = selectedFile.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")
            ? selectedFile : selectedFile.resolveSibling(selectedFile.getFileName() + ".zip");
        if (Files.exists(destination) && !Ui.confirm(this, "Ya existe un archivo con ese nombre. ¿Deseas reemplazarlo?")) {
            return;
        }
        runBackupTask("Exportando respaldo…", "No se pudo exportar el respaldo.", () -> {
            services.respaldos.exportPackage(destination);
            return destination;
        }, file -> Ui.info(this, "Ajustes", "Respaldo guardado en " + file + "."));
    }

    private void onImportBackup() {
        JFileChooser chooser = backupChooser("Importar respaldo");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION
                || !Ui.confirm(this, "Se sustituirán tu cuenta, planes, evidencias y adjuntos actuales por los del "
                    + "respaldo. ¿Deseas continuar?")) {
            return;
        }
        Path source = chooser.getSelectedFile().toPath();
        runBackupTask("Importando respaldo…", "No se pudo importar el respaldo.",
            () -> services.respaldos.importPackage(source), result -> finishImport(result.userChanged()));
    }

    private void finishImport(boolean userChanged) {
        Window owner = SwingUtilities.getWindowAncestor(this);
        if (userChanged) {
            try {
                boolean hasUser = services.auth.hasUser();
                AccesoUsuarioDialog access = new AccesoUsuarioDialog(owner, services);
                if (!(hasUser ? access.showLogin() : access.showSetup())) {
                    owner.dispose();
                    return;
                }
            } catch (SQLException | RuntimeException failure) {
                showFailure("No se pudo abrir la cuenta del respaldo.", failure);
                owner.dispose();
                return;
            }
        }
        notifyDataChanged();
        Ui.info(this, "Ajustes", "Respaldo importado correctamente.");
    }

    private static JFileChooser backupChooser(String title) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(title);
        chooser.setAcceptAllFileFilterUsed(false);
        chooser.setFileFilter(new FileNameExtensionFilter("Respaldo ZIP (*.zip)", "zip"));
        return chooser;
    }

    private <T> void runBackupTask(String progressText, String failureText, Callable<T> task, Consumer<T> onSuccess) {
        JDialog progress = new JDialog(SwingUtilities.getWindowAncestor(this), "Respaldo",
            Dialog.ModalityType.APPLICATION_MODAL);
        progress.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        JPanel panel = new JPanel(new BorderLayout(0, 12));
        panel.setBorder(BorderFactory.createEmptyBorder(18, 22, 18, 22));
        panel.add(new JLabel(progressText), BorderLayout.NORTH);
        JProgressBar indicator = new JProgressBar();
        indicator.setIndeterminate(true);
        panel.add(indicator, BorderLayout.CENTER);
        progress.setContentPane(panel);
        progress.pack();
        progress.setLocationRelativeTo(this);

        SwingWorker<T, Void> worker = new SwingWorker<>() {
            @Override
            protected T doInBackground() throws Exception {
                return task.call();
            }

            @Override
            protected void done() {
                progress.dispose();
                try {
                    onSuccess.accept(get());
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    showFailure(failureText, failure);
                } catch (ExecutionException failure) {
                    showFailure(failureText, failure.getCause());
                }
            }
        };
        worker.execute();
        progress.setVisible(true);
    }

    private void showFailure(String message, Throwable failure) {
        LOGGER.log(Level.WARNING, message, failure);
        String detail = failure.getMessage();
        boolean showDetail = (failure instanceof IOException || failure instanceof IllegalArgumentException)
                && detail != null && !detail.isBlank();
        JOptionPane.showMessageDialog(this, showDetail ? detail : message, "Ajustes", JOptionPane.ERROR_MESSAGE);
    }

    private void notifyDataChanged() {
        refreshAccountTitle();
        if (onDataChanged != null) {
            onDataChanged.run();
        }
    }

    public void onManageCatalog() {
        CatalogoDialog dialog = new CatalogoDialog(SwingUtilities.getWindowAncestor(this), services);
        dialog.setVisible(true);
        if (dialog.hasSavedChanges()) {
            notifyDataChanged();
        }
    }

    public void onRestoreCatalog() {
        if (Ui.confirm(this, "¿Deseas restaurar el catálogo PEDPD a sus valores por defecto?")) {
            try {
                List<String> preservedCustomItems = services.ajustes.restoreCatalog();
                Ui.info(this, "Ajustes", restoreResultMessage(preservedCustomItems));
                notifyDataChanged();
            } catch (SQLException e) {
                e.printStackTrace();
                JOptionPane.showMessageDialog(
                    this,
                    "No se pudo restaurar el catálogo.",
                    "Error",
                    JOptionPane.ERROR_MESSAGE
                );
            }
        }
    }

    // Avisa qué rubros personalizados se conservaron porque hay evidencias que los usan (RF-22)
    static String restoreResultMessage(List<String> preservedCustomItems) {
        if (preservedCustomItems.isEmpty()) {
            return "Catálogo restaurado correctamente.";
        }
        StringBuilder message = new StringBuilder("Catálogo restaurado. Se conservaron estos rubros personalizados "
            + "porque hay evidencias que los usan:\n");
        for (String item : preservedCustomItems) {
            message.append("\n• ").append(item);
        }
        return message.toString();
    }

    public void onDeleteAll() {
        // Doble confirmación como pide RF-23
        if (!Ui.confirm(this, "¿Deseas restablecer y eliminar toda la información del sistema?")) {
            return;
        }
        if (Ui.confirm(this, "Esta acción borrará todos los planes, evidencias y archivos adjuntos de forma permanente. Tu cuenta local se conservará.\n¿Deseas continuar?")) {
            try {
                services.ajustes.deleteAll();
                services.alertas.clearReadKeys();
                Ui.info(this, "Ajustes", "Sistema restablecido a estado de fábrica.");
                notifyDataChanged();
            } catch (IllegalStateException e) {
                // Hay adjuntos abiertos: no se borró nada
                e.printStackTrace();
                JOptionPane.showMessageDialog(this, e.getMessage(), "Aviso", JOptionPane.WARNING_MESSAGE);
            } catch (SQLException e) {
                e.printStackTrace();
                JOptionPane.showMessageDialog(
                    this,
                    "No se pudo restablecer la información del sistema.",
                    "Error",
                    JOptionPane.ERROR_MESSAGE
                );
            } catch (IOException e) {
                // La base ya quedó limpia aunque falten archivos por borrar.
                e.printStackTrace();
                services.alertas.clearReadKeys();
                notifyDataChanged();
                JOptionPane.showMessageDialog(
                    this,
                    PARTIAL_RESET_MESSAGE,
                    "Error",
                    JOptionPane.ERROR_MESSAGE
                );
            }
        }
    }
}
