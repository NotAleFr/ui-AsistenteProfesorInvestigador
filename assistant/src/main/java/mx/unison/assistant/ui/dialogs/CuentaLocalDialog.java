package mx.unison.assistant.ui.dialogs;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Window;
import java.sql.SQLException;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.*;

import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.ui.common.Ui;

public final class CuentaLocalDialog extends JDialog {
    private static final Logger LOGGER = Logger.getLogger(CuentaLocalDialog.class.getName());

    private final AppServices services;
    private final JTextField fullName = new JTextField();
    private final JPasswordField currentPassword = new JPasswordField();
    private final JPasswordField newPassword = new JPasswordField();
    private final JPasswordField passwordConfirmation = new JPasswordField();
    private final JPasswordField recoveryPassword = new JPasswordField();
    private boolean profileChanged;

    public CuentaLocalDialog(Window owner, AppServices services) throws SQLException {
        super(owner, "Administrar cuenta", ModalityType.APPLICATION_MODAL);
        this.services = services;
        fullName.setText(services.auth.getAcademicName());
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Perfil", profilePanel());
        tabs.addTab("Contraseña", passwordPanel());
        tabs.addTab("Recuperación", recoveryPanel());

        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        content.add(tabs, BorderLayout.CENTER);
        JPanel actions = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 0, 0));
        actions.add(Ui.secondaryButton("Cerrar", this::dispose));
        content.add(actions, BorderLayout.SOUTH);
        setContentPane(content);
        pack();
        setLocationRelativeTo(owner);
    }

    public boolean hasProfileChanged() {
        return profileChanged;
    }

    private JPanel profilePanel() {
        JPanel panel = formPanel();
        AccesoUsuarioDialog.addField(panel, "Nombre completo (para reportes)", fullName);
        panel.add(Ui.primaryButton("Guardar nombre", this::saveProfile));
        return panel;
    }

    private JPanel passwordPanel() {
        JPanel panel = formPanel();
        AccesoUsuarioDialog.addField(panel, "Contraseña actual", currentPassword);
        AccesoUsuarioDialog.addNewPasswordField(panel, "Nueva contraseña", newPassword);
        AccesoUsuarioDialog.addField(panel, "Confirmar contraseña", passwordConfirmation);
        panel.add(Ui.primaryButton("Cambiar contraseña", this::changePassword));
        return panel;
    }

    private JPanel recoveryPanel() {
        JPanel panel = formPanel();
        panel.add(new JLabel("Al generar otro código, el anterior dejará de funcionar."));
        panel.add(Box.createVerticalStrut(10));
        AccesoUsuarioDialog.addField(panel, "Contraseña actual", recoveryPassword);
        panel.add(Ui.primaryButton("Generar nuevo código", this::regenerateCode));
        return panel;
    }

    private static JPanel formPanel() {
        JPanel panel = new JPanel() {
            @Override
            public Dimension getPreferredSize() {
                Dimension preferred = super.getPreferredSize();
                return new Dimension(Math.max(425, preferred.width), preferred.height);
            }
        };
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        return panel;
    }

    private void saveProfile() {
        try {
            services.auth.updateAcademicName(fullName.getText());
            profileChanged = true;
            dispose();
        } catch (SQLException | IllegalArgumentException | IllegalStateException failure) {
            reportFailure(failure, "No se pudo guardar el nombre.");
        }
    }

    private void changePassword() {
        try {
            services.auth.changePassword(currentPassword.getPassword(), newPassword.getPassword(),
                    passwordConfirmation.getPassword());
            Ui.info(this, "Cuenta local", "Contraseña actualizada.");
        } catch (SQLException | IllegalArgumentException | IllegalStateException failure) {
            reportFailure(failure, "No se pudo cambiar la contraseña.");
        } finally {
            AccesoUsuarioDialog.clearFields(currentPassword, newPassword, passwordConfirmation);
        }
    }

    private void regenerateCode() {
        try {
            String code = services.auth.regenerateRecoveryCode(recoveryPassword.getPassword());
            showNewCode(code);
        } catch (SQLException | IllegalArgumentException | IllegalStateException failure) {
            reportFailure(failure, "No se pudo generar el código.");
        } finally {
            AccesoUsuarioDialog.clearFields(recoveryPassword);
        }
    }

    private void showNewCode(String code) {
        JDialog codeDialog = new JDialog(this, "Guarda tu nuevo código de recuperación", ModalityType.APPLICATION_MODAL);
        CodigoRecuperacionPanel codePanel = new CodigoRecuperacionPanel("Listo", codeDialog::dispose);
        codePanel.setCode(code);
        codePanel.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        codeDialog.setContentPane(codePanel);
        codeDialog.setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        codeDialog.getRootPane().setDefaultButton(codePanel.continueButton);
        codeDialog.pack();
        codeDialog.setLocationRelativeTo(this);
        codeDialog.setVisible(true);
        codePanel.setCode("");
    }

    private void reportFailure(Exception failure, String fallback) {
        if (failure instanceof SQLException) {
            LOGGER.log(Level.WARNING, fallback, failure);
            CodigoRecuperacionPanel.showError(this, fallback);
        } else {
            CodigoRecuperacionPanel.showError(this, failure.getMessage());
        }
    }

    @Override
    public void dispose() {
        AccesoUsuarioDialog.clearFields(currentPassword, newPassword, passwordConfirmation, recoveryPassword);
        super.dispose();
    }
}
