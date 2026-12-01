package mx.unison.assistant.ui.dialogs;

import java.awt.*;
import javax.swing.*;

import mx.unison.assistant.ui.common.DialogBar;
import mx.unison.assistant.ui.common.Ui;

public class PlanDialog extends JDialog {

    PlanFieldsPanel planFields = new PlanFieldsPanel("Plan #1");
    boolean accepted = false;

    public PlanDialog(Window owner) {
        super(owner, "Creación de Plan Académico", ModalityType.APPLICATION_MODAL);

        setLayout(new BorderLayout());
        setSize(420, 260);
        setResizable(false);
        setLocationRelativeTo(owner);

        JPanel form = new JPanel(new BorderLayout());
        form.setBackground(Color.WHITE);
        form.setBorder(BorderFactory.createEmptyBorder(20, 24, 16, 24));
        form.add(planFields, BorderLayout.CENTER);

        add(form, BorderLayout.CENTER);
        add(DialogBar.footer(
            FlowLayout.RIGHT,
            Ui.secondaryButton("Cancelar", () -> dispose()),
            Ui.primaryButton("Aceptar", () -> onAccept())
        ), BorderLayout.SOUTH);
    }

    private void onAccept() {
        if (!planFields.validateInput(this)) {
            return;
        }
        accepted = true;
        dispose();
    }

    public boolean isAccepted() {
        return accepted;
    }

    public String[] getPlan() {
        return new String[] {
            planFields.getPlanName(),
            planFields.getYearText(),
            planFields.getPeriod()
        };
    }
}
