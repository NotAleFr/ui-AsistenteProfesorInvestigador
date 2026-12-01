package mx.unison.assistant.ui.dialogs;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Window;
import java.sql.SQLException;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.*;

import mx.unison.assistant.model.Usuario;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.ui.common.Ui;

public final class AccesoUsuarioDialog extends JDialog {
    private static final Logger LOGGER = Logger.getLogger(AccesoUsuarioDialog.class.getName());
    private static final String SETUP = "setup";
    private static final String LOGIN = "login";
    private static final String RECOVERY = "recovery";
    private static final String SAVE_CODE = "saveCode";

    private final AppServices services;
    private final CardLayout cardLayout = new CardLayout();
    private final JPanel cards = new JPanel(cardLayout) {
        @Override
        public Dimension getPreferredSize() {
            for (Component card : getComponents()) {
                if (card.isVisible()) {
                    return new Dimension(410, card.getPreferredSize().height);
                }
            }
            return super.getPreferredSize();
        }
    };
    private final JTextField fullName = new JTextField();
    private final JTextField setupUsername = new JTextField();
    private final JPasswordField setupPassword = new JPasswordField();
    private final JPasswordField setupConfirmation = new JPasswordField();
    private final JLabel loginUsernameLabel = new JLabel();
    private final JPasswordField loginPassword = new JPasswordField();
    private final JTextField recoveryUsername = new JTextField();
    private final JTextField recoveryCode = new JTextField();
    private final JPasswordField newPassword = new JPasswordField();
    private final JPasswordField newConfirmation = new JPasswordField();
    private final JButton createButton = Ui.primaryButton("Crear cuenta", this::register);
    private final JButton loginButton = Ui.primaryButton("Entrar", this::login);
    private final JButton resetButton = Ui.primaryButton("Restablecer contraseña", this::resetPassword);
    private final CodigoRecuperacionPanel saveCode = new CodigoRecuperacionPanel("Entrar al asistente", this::finish);
    private final JTextArea errorMessage = new JTextArea(2, 0);
    private boolean authenticated;

    public AccesoUsuarioDialog(Window owner, AppServices services) {
        super(owner, "Acceso al asistente", ModalityType.APPLICATION_MODAL);
        this.services = services;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(false);

        cards.add(setupCard(), SETUP);
        cards.add(loginCard(), LOGIN);
        cards.add(recoveryCard(), RECOVERY);
        JPanel codeCard = card("Paso 2 de 2 | Solo se muestra una vez", "Guarda tu código de recuperación",
                "Si olvidas tu contraseña, necesitarás este código para restablecerla localmente.");
        saveCode.setAlignmentX(Component.LEFT_ALIGNMENT);
        codeCard.add(saveCode);
        cards.add(codeCard, SAVE_CODE);

        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setBorder(BorderFactory.createEmptyBorder(20, 20, 20, 20));
        content.add(cards, BorderLayout.CENTER);
        errorMessage.setEditable(false);
        errorMessage.setFocusable(false);
        errorMessage.setOpaque(false);
        errorMessage.setLineWrap(true);
        errorMessage.setWrapStyleWord(true);
        errorMessage.setFont(UIManager.getFont("Label.font"));
        errorMessage.setForeground(UIManager.getColor("Status.error.foreground"));
        content.add(errorMessage, BorderLayout.SOUTH);
        setContentPane(content);
        pack();
        setLocationRelativeTo(owner);
    }

    public boolean showSetup() {
        selectCard(SETUP, createButton, fullName);
        setVisible(true);
        return authenticated;
    }

    public boolean showLogin() throws SQLException {
        try {
            String username = services.auth.getCurrentUser().map(Usuario::nombreUsuario).orElse("");
            loginUsernameLabel.setText("Usuario: " + username);
            recoveryUsername.setText(username);
        } catch (SQLException | RuntimeException failure) {
            dispose();
            throw failure;
        }
        selectCard(LOGIN, loginButton, loginPassword);
        setVisible(true);
        return authenticated;
    }

    private JPanel setupCard() {
        JPanel panel = card("Paso 1 de 2", "Crear cuenta local", null);
        addField(panel, "Nombre completo", fullName);
        addField(panel, "Usuario", setupUsername);
        addNewPasswordField(panel, "Contraseña", setupPassword);
        addField(panel, "Confirmar contraseña", setupConfirmation);
        addAction(panel, createButton);
        return panel;
    }

    private JPanel loginCard() {
        JPanel panel = card(null, "Iniciar sesión", null);
        panel.add(loginUsernameLabel);
        panel.add(Box.createVerticalStrut(10));
        addField(panel, "Contraseña", loginPassword);
        addAction(panel, loginButton);
        panel.add(Box.createVerticalStrut(7));
        panel.add(Ui.linkButton("Usar código de recuperación", this::showRecovery));
        return panel;
    }

    private JPanel recoveryCard() {
        JPanel panel = card(null, "Restablecer contraseña", null);
        addField(panel, "Usuario", recoveryUsername);
        addField(panel, "Código de recuperación", recoveryCode);
        addNewPasswordField(panel, "Nueva contraseña", newPassword);
        addField(panel, "Confirmar contraseña", newConfirmation);
        addAction(panel, resetButton);
        panel.add(Box.createVerticalStrut(7));
        panel.add(Ui.linkButton("Volver a iniciar sesión", () -> {
            recoveryCode.setText("");
            clearFields(newPassword, newConfirmation);
            selectCard(LOGIN, loginButton, loginPassword);
        }));
        panel.add(Box.createVerticalStrut(4));
        JButton lostCodeButton = Ui.linkButton("Perdí mi código de recuperación", this::openFactoryReset);
        lostCodeButton.setForeground(UIManager.getColor("Status.error.foreground"));
        panel.add(lostCodeButton);
        return panel;
    }

    private void openFactoryReset() {
        RestablecerAppDialog resetDialog = new RestablecerAppDialog(this, services);
        if (resetDialog.showDialog()) {
            fullName.setText("");
            setupUsername.setText("");
            loginUsernameLabel.setText("");
            recoveryUsername.setText("");
            recoveryCode.setText("");
            clearFields(setupPassword, setupConfirmation, loginPassword, newPassword, newConfirmation);
            selectCard(SETUP, createButton, fullName);
        }
    }

    private void showRecovery() {
        clearFields(loginPassword);
        selectCard(RECOVERY, resetButton, recoveryCode);
    }

    private void register() {
        try {
            showCode(services.auth.register(fullName.getText(), setupUsername.getText(),
                    setupPassword.getPassword(), setupConfirmation.getPassword()));
        } catch (SQLException | IllegalArgumentException | IllegalStateException failure) {
            reportFailure(failure);
        } finally {
            clearFields(setupPassword, setupConfirmation);
        }
    }

    private void login() {
        try {
            if (services.auth.login(loginPassword.getPassword())) {
                finish();
            } else {
                errorMessage.setText("La contraseña es incorrecta.");
            }
        } catch (SQLException failure) {
            reportFailure(failure);
        } finally {
            clearFields(loginPassword);
        }
    }

    private void resetPassword() {
        try {
            showCode(services.auth.resetPasswordWithCode(recoveryUsername.getText(), recoveryCode.getText(),
                    newPassword.getPassword(), newConfirmation.getPassword()));
            recoveryCode.setText("");
        } catch (SQLException | IllegalArgumentException | IllegalStateException failure) {
            reportFailure(failure);
        } finally {
            clearFields(newPassword, newConfirmation);
        }
    }

    private void showCode(String code) {
        saveCode.setCode(code);
        selectCard(SAVE_CODE, saveCode.continueButton, saveCode);
    }

    private void finish() {
        authenticated = true;
        dispose();
    }

    @Override
    public void dispose() {
        saveCode.setCode("");
        recoveryCode.setText("");
        clearFields(setupPassword, setupConfirmation, loginPassword, newPassword, newConfirmation);
        super.dispose();
    }

    private void selectCard(String card, JButton defaultButton, Component focusedComponent) {
        errorMessage.setText("");
        cardLayout.show(cards, card);
        setDefaultCloseOperation(SAVE_CODE.equals(card) ? DO_NOTHING_ON_CLOSE : DISPOSE_ON_CLOSE);
        getRootPane().setDefaultButton(defaultButton);
        pack();
        setLocationRelativeTo(getOwner());
        SwingUtilities.invokeLater(focusedComponent::requestFocusInWindow);
    }

    private void reportFailure(Exception failure) {
        if (failure instanceof SQLException) {
            String message = "No se pudo acceder a la cuenta local.";
            LOGGER.log(Level.WARNING, message, failure);
            errorMessage.setText(message);
        } else {
            errorMessage.setText(failure.getMessage());
        }
    }

    private static JPanel card(String caption, String title, String description) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        if (caption != null) {
            JLabel captionLabel = new JLabel(caption);
            captionLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
            panel.add(captionLabel);
            panel.add(Box.createVerticalStrut(8));
        }
        JLabel titleLabel = new JLabel(title);
        titleLabel.putClientProperty("FlatLaf.style", "font: bold, size: 20");
        panel.add(titleLabel);
        panel.add(Box.createVerticalStrut(14));
        if (description != null) {
            panel.add(new JLabel("<html><body style=\"width: 390px\">" + description + "</body></html>"));
            panel.add(Box.createVerticalStrut(12));
        }
        return panel;
    }

    static void addNewPasswordField(JPanel panel, String label, JPasswordField field) {
        addField(panel, label, field, "Mínimo 8 caracteres, sin espacios");
    }

    static void addField(JPanel panel, String label, JTextField field) {
        addField(panel, label, field, null);
    }

    private static void addField(JPanel panel, String label, JTextField field, String hint) {
        JLabel fieldLabel = new JLabel(label);
        fieldLabel.setLabelFor(field);
        fieldLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        field.setAlignmentX(Component.LEFT_ALIGNMENT);
        field.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        field.setPreferredSize(new Dimension(field.getPreferredSize().width, 36));
        panel.add(fieldLabel);
        panel.add(Box.createVerticalStrut(3));
        panel.add(field);
        if (hint != null) {
            JLabel hintLabel = new JLabel(hint);
            hintLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
            hintLabel.putClientProperty("FlatLaf.style", "font: size: 12");
            panel.add(Box.createVerticalStrut(3));
            panel.add(hintLabel);
        }
        panel.add(Box.createVerticalStrut(10));
    }

    private static void addAction(JPanel panel, JButton button) {
        button.setAlignmentX(Component.LEFT_ALIGNMENT);
        button.setMaximumSize(new Dimension(Integer.MAX_VALUE, button.getPreferredSize().height));
        panel.add(button);
    }

    static void clearFields(JPasswordField... fields) {
        for (JPasswordField field : fields) {
            field.setText("");
        }
    }
}
