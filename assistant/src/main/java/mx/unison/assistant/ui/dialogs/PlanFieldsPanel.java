package mx.unison.assistant.ui.dialogs;

import java.awt.*;
import java.time.Year;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import mx.unison.assistant.model.Periodo;
import mx.unison.assistant.service.PlanService;
import mx.unison.assistant.ui.common.TableCopySupport;
import mx.unison.assistant.ui.common.Ui;

// Campos comunes para crear o duplicar un plan.
class PlanFieldsPanel extends JPanel {

    JTextField nameField = new JTextField();
    JTextField yearField = new JTextField(String.valueOf(Year.now().getValue()));
    JComboBox<String> periodCombo = new JComboBox<>();

    PlanFieldsPanel(String defaultName) {
        super(new BorderLayout(0, 14));
        TableCopySupport.install(periodCombo);
        setOpaque(false);
        nameField.setText(defaultName);

        updatePeriods();
        yearField.addActionListener(e -> updatePeriods());
        yearField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                updatePeriods();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                updatePeriods();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                updatePeriods();
            }
        });

        JPanel secondRow = new JPanel(new GridLayout(1, 2, 12, 0));
        secondRow.setOpaque(false);
        secondRow.add(Ui.field("Año", yearField));
        secondRow.add(Ui.field("Periodo", periodCombo));

        add(Ui.field("Nombre del plan", nameField), BorderLayout.NORTH);
        add(secondRow, BorderLayout.CENTER);
    }

    void setYearAndPeriod(int year, String period) {
        yearField.setText(String.valueOf(year));
        updatePeriodsForYear(year);
        periodCombo.setSelectedItem(period);
    }

    boolean validateInput(Component parent) {
        if (nameField.getText().trim().isEmpty()) {
            Ui.info(parent, "Aviso", "Escribe un nombre para el plan.");
            return false;
        }
        Integer parsedYear = parseValidYear();
        if (parsedYear == null) {
            Ui.info(parent, "Aviso", "El año debe tener 4 dígitos entre " + PlanService.MIN_YEAR + " y "
                + PlanService.MAX_YEAR + ".");
            return false;
        }
        updatePeriodsForYear(parsedYear);
        return true;
    }

    String getPlanName() {
        return nameField.getText().trim();
    }

    String getYearText() {
        return yearField.getText().trim();
    }

    // Requiere un año validado.
    int getYear() {
        return Integer.parseInt(getYearText());
    }

    String getPeriod() {
        return (String) periodCombo.getSelectedItem();
    }

    private void updatePeriods() {
        Integer year = parseValidYear();
        if (year != null) {
            updatePeriodsForYear(year);
        }
    }

    private Integer parseValidYear() {
        String yearText = getYearText();
        if (yearText.length() != 4) {
            return null;
        }
        int year;
        try {
            year = Integer.parseInt(yearText);
        } catch (NumberFormatException e) {
            return null;
        }
        if (year < PlanService.MIN_YEAR || year > PlanService.MAX_YEAR) {
            return null;
        }
        return year;
    }

    private void updatePeriodsForYear(int year) {
        String previousSelection = (String) periodCombo.getSelectedItem();
        boolean preferSecondSemester = previousSelection != null && previousSelection.endsWith("-2");
        periodCombo.removeAllItems();
        for (String period : Periodo.periodsOf(year)) {
            periodCombo.addItem(period);
        }
        if (preferSecondSemester && periodCombo.getItemCount() > 1) {
            periodCombo.setSelectedIndex(1);
        }
    }
}
