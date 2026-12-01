package mx.unison.assistant.ui.dialogs;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GridLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import javax.swing.*;

import mx.unison.assistant.ui.common.Ui;

final class CodigoRecuperacionPanel extends JPanel {
    private final JTextField codeField = new JTextField();
    private final JCheckBox savedCheck = new JCheckBox("Ya guardé mi código en un lugar seguro");
    final JButton continueButton;

    CodigoRecuperacionPanel(String continueText, Runnable onContinue) {
        super(new BorderLayout(0, 12));
        setOpaque(false);
        codeField.setEditable(false);
        codeField.setHorizontalAlignment(JTextField.CENTER);
        codeField.setBackground(UIManager.getColor("Note.background"));
        codeField.putClientProperty("FlatLaf.style", "font: bold, size: 18; margin: 10,8,10,8");
        codeField.getAccessibleContext().setAccessibleName("Código de recuperación");
        add(codeField, BorderLayout.NORTH);

        JPanel fileActions = new JPanel(new GridLayout(1, 2, 10, 0));
        fileActions.setOpaque(false);
        fileActions.add(Ui.secondaryButton("Copiar código", this::copyCode));
        fileActions.add(Ui.secondaryButton("Guardar .txt", this::saveCode));

        continueButton = Ui.primaryButton(continueText, onContinue);
        continueButton.setEnabled(false);
        savedCheck.setOpaque(false);
        savedCheck.addItemListener(event -> continueButton.setEnabled(savedCheck.isSelected()));

        JPanel actions = new JPanel(new GridLayout(0, 1, 0, 8));
        actions.setOpaque(false);
        actions.add(fileActions);
        actions.add(savedCheck);
        actions.add(continueButton);
        add(actions, BorderLayout.CENTER);
    }

    void setCode(String code) {
        codeField.setText(code);
        savedCheck.setSelected(false);
    }

    private void copyCode() {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(codeField.getText()), null);
        } catch (IllegalStateException failure) {
            Ui.info(this, "Código de recuperación", "No se pudo copiar el código. Puedes seleccionarlo o guardarlo.");
        }
    }

    private void saveCode() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Guardar código de recuperación");
        chooser.setSelectedFile(new java.io.File("codigo-recuperacion.txt"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path file = chooser.getSelectedFile().toPath();
        if (!file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".txt")) {
            file = file.resolveSibling(file.getFileName() + ".txt");
        }
        boolean replace = Files.exists(file);
        if (replace && !Ui.confirm(this, "Ya existe un archivo con ese nombre. ¿Deseas reemplazarlo?")) {
            return;
        }
        try {
            if (replace) {
                Files.writeString(file, codeField.getText() + System.lineSeparator(), StandardOpenOption.WRITE,
                        StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
            } else {
                Files.writeString(file, codeField.getText() + System.lineSeparator(), StandardOpenOption.CREATE_NEW);
            }
        } catch (IOException failure) {
            showError(this, "No se pudo guardar el código.");
        }
    }

    static void showError(Component parent, String message) {
        JOptionPane.showMessageDialog(parent, message, "Cuenta local", JOptionPane.ERROR_MESSAGE);
    }
}
