package mx.unison.assistant.ui.dialogs;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.io.IOException;
import java.sql.SQLException;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.ui.common.Ui;

public final class RestablecerAppDialog extends JDialog {
    private static final Logger LOGGER = Logger.getLogger(RestablecerAppDialog.class.getName());
    static final String CONFIRMATION_WORD = "BORRAR";

    private final AppServices services;
    private final JTextField confirmationField = new JTextField();
    private final JButton cancelButton = Ui.secondaryButton("Cancelar", this::dispose);
    private final JButton resetButton = Ui.dangerButton("Restablecer", this::resetApplication);
    private final JTextArea errorMessage = new JTextArea(2, 0);
    private boolean resetCompleted;

    public RestablecerAppDialog(Window owner, AppServices services) {
        super(owner, "Restablecer aplicación", ModalityType.APPLICATION_MODAL);
        this.services = services;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(false);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));

        JLabel titleLabel = new JLabel("Restablecer aplicación");
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        titleLabel.putClientProperty("FlatLaf.style", "font: bold, size: 20");
        body.add(titleLabel);
        body.add(Box.createVerticalStrut(10));

        JTextArea warningLabel = new JTextArea(
                "Esto borra tu cuenta, planes, evidencias, adjuntos y respaldos locales. "
                + "Al terminar podrás crear una cuenta nueva.");
        warningLabel.setEditable(false);
        warningLabel.setFocusable(false);
        warningLabel.setOpaque(false);
        warningLabel.setBorder(null);
        warningLabel.setLineWrap(true);
        warningLabel.setWrapStyleWord(true);
        warningLabel.setFont(UIManager.getFont("Label.font"));
        warningLabel.setForeground(UIManager.getColor("Label.foreground"));
        warningLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        warningLabel.setSize(new Dimension(380, Short.MAX_VALUE));
        warningLabel.setMaximumSize(new Dimension(380, warningLabel.getPreferredSize().height));
        body.add(warningLabel);
        body.add(Box.createVerticalStrut(14));

        AccesoUsuarioDialog.addField(body, "Escribe " + CONFIRMATION_WORD + " para confirmar", confirmationField);

        resetButton.setEnabled(false);
        confirmationField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent event) {
                updateResetButtonState();
            }

            @Override
            public void removeUpdate(DocumentEvent event) {
                updateResetButtonState();
            }

            @Override
            public void changedUpdate(DocumentEvent event) {
                updateResetButtonState();
            }
        });

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        actions.setAlignmentX(Component.LEFT_ALIGNMENT);
        actions.add(cancelButton);
        actions.add(resetButton);
        actions.setMaximumSize(new Dimension(Integer.MAX_VALUE, actions.getPreferredSize().height));
        body.add(Box.createVerticalStrut(4));
        body.add(actions);

        errorMessage.setEditable(false);
        errorMessage.setFocusable(false);
        errorMessage.setOpaque(false);
        errorMessage.setLineWrap(true);
        errorMessage.setWrapStyleWord(true);
        errorMessage.setFont(UIManager.getFont("Label.font"));
        errorMessage.setForeground(UIManager.getColor("Status.error.foreground"));

        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setBorder(BorderFactory.createEmptyBorder(20, 20, 20, 20));
        content.add(body, BorderLayout.CENTER);
        content.add(errorMessage, BorderLayout.SOUTH);
        setContentPane(content);

        pack();
        setLocationRelativeTo(owner);
        SwingUtilities.invokeLater(confirmationField::requestFocusInWindow);
    }

    public boolean showDialog() {
        setVisible(true);
        return resetCompleted;
    }

    private void updateResetButtonState() {
        boolean confirmed = CONFIRMATION_WORD.equals(confirmationField.getText().trim());
        resetButton.setEnabled(confirmed);
        if (confirmed) {
            errorMessage.setText("");
        }
    }

    private void resetApplication() {
        if (!CONFIRMATION_WORD.equals(confirmationField.getText().trim())) {
            return;
        }
        try {
            services.ajustes.resetApplication();
            services.alertas.clearReadKeys();
            resetCompleted = true;
            dispose();
        } catch (IllegalStateException failure) {
            errorMessage.setText(failure.getMessage());
        } catch (SQLException | IOException failure) {
            String message = "No se pudo restablecer la aplicación.";
            LOGGER.log(Level.WARNING, message, failure);
            errorMessage.setText(message);
        }
    }
}
