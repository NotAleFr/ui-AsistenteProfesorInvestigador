package mx.unison.assistant.ui.dialogs;

import java.awt.*;
import java.util.List;
import javax.swing.*;

import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.PlanAcademico;
import mx.unison.assistant.ui.common.DialogBar;
import mx.unison.assistant.ui.common.TableCopySupport;
import mx.unison.assistant.ui.common.Ui;

public class MoverRegistrosDialog extends JDialog {

    final JComboBox<PlanAcademico> targetCombo = new JComboBox<>();
    final JLabel warningLabel = new JLabel();
    final List<Evidencia> records;
    final JRadioButton moveOption = new JRadioButton("Mover a otro plan", true);
    final JRadioButton copyOption = new JRadioButton("Copiar a otro plan");
    private final JLabel summaryLabel = new JLabel();
    private final JButton transferButton = Ui.primaryButton("Mover", this::onAccept);
    boolean accepted = false;

    public MoverRegistrosDialog(Window owner, List<PlanAcademico> targetPlans, List<Evidencia> records) {
        super(owner, "Mover o copiar registros", ModalityType.APPLICATION_MODAL);
        this.records = records;
        setLayout(new BorderLayout());
        setResizable(false);

        for (PlanAcademico plan : targetPlans) {
            targetCombo.addItem(plan);
        }
        TableCopySupport.install(targetCombo);
        targetCombo.addActionListener(e -> updateWarning());

        JPanel targetField = Ui.field("Plan destino", targetCombo);
        targetField.setAlignmentX(Component.LEFT_ALIGNMENT);

        warningLabel.setForeground(UIManager.getColor("Status.pending.foreground"));
        warningLabel.putClientProperty("FlatLaf.style", "font: size: 12");
        warningLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(Color.WHITE);
        content.setBorder(BorderFactory.createEmptyBorder(20, 24, 16, 24));
        JPanel operationChoices = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        operationChoices.setOpaque(false);
        operationChoices.setAlignmentX(Component.LEFT_ALIGNMENT);
        ButtonGroup operations = new ButtonGroup();
        operations.add(moveOption);
        operations.add(copyOption);
        operationChoices.add(moveOption);
        operationChoices.add(copyOption);
        moveOption.addActionListener(event -> updateOperation());
        copyOption.addActionListener(event -> updateOperation());

        summaryLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(operationChoices);
        content.add(Box.createVerticalStrut(8));
        content.add(summaryLabel);
        content.add(Box.createVerticalStrut(14));
        content.add(targetField);
        content.add(Box.createVerticalStrut(12));
        content.add(warningLabel);

        add(content, BorderLayout.CENTER);
        add(DialogBar.footer(
            FlowLayout.RIGHT,
            Ui.secondaryButton("Cancelar", () -> dispose()),
            transferButton
        ), BorderLayout.SOUTH);

        updateOperation();
        updateWarning();
        pack();
        setSize(Math.max(getWidth(), 480), getHeight());
        setLocationRelativeTo(owner);
    }

    private void updateOperation() {
        String recordCount = records.size() == 1 ? "1 registro" : records.size() + " registros";
        if (isCopySelected()) {
            transferButton.setText("Copiar");
            String verb = records.size() == 1 ? " quedará" : " quedarán";
            summaryLabel.setText(recordCount + verb + " en Pendiente en el destino, sin adjuntos.");
        } else {
            transferButton.setText("Mover");
            String verb = records.size() == 1 ? "Se moverá " : "Se moverán ";
            summaryLabel.setText(verb + recordCount + " con su seguimiento y sus archivos adjuntos.");
        }
    }

    public boolean isCopySelected() {
        return copyOption.isSelected();
    }

    private void updateWarning() {
        String warning = warningFor(getTargetPlan(), records);
        warningLabel.setText(warning.isEmpty() ? " " : "<html>" + warning + "</html>");
    }

    static String warningFor(PlanAcademico targetPlan, List<Evidencia> records) {
        if (targetPlan == null) {
            return "";
        }
        StringBuilder warning = new StringBuilder();
        if (!targetPlan.isActivo()) {
            warning.append("El plan destino está en ").append(targetPlan.getEstado().getLabel())
                .append(": los registros no aparecerán en Seguimiento hasta que se dé de alta.");
        }
        int differentPeriodCount = 0;
        for (Evidencia record : records) {
            if (!targetPlan.getPeriodoPlan().equals(record.getPeriodo())) {
                differentPeriodCount++;
            }
        }
        if (differentPeriodCount > 0) {
            if (warning.length() > 0) {
                warning.append("<br>");
            }
            warning.append(differentPeriodCount)
                    .append(differentPeriodCount == 1 ? " registro tiene" : " registros tienen")
                    .append(" un periodo distinto al del plan destino (")
                .append(targetPlan.getPeriodoPlan()).append(").");
        }
        return warning.toString();
    }

    private void onAccept() {
        if (getTargetPlan() == null) {
            Ui.info(this, "Aviso", "Elige el plan destino.");
            return;
        }
        accepted = true;
        dispose();
    }

    public boolean isAccepted() {
        return accepted;
    }

    public PlanAcademico getTargetPlan() {
        return (PlanAcademico) targetCombo.getSelectedItem();
    }
}
