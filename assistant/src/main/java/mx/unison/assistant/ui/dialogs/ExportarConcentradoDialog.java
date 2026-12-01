package mx.unison.assistant.ui.dialogs;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JRootPane;
import javax.swing.KeyStroke;
import javax.swing.UIManager;
import mx.unison.assistant.model.ConcentradoOptions;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.PlanAcademico;
import mx.unison.assistant.ui.common.DialogBar;
import mx.unison.assistant.ui.common.TableCopySupport;
import mx.unison.assistant.ui.common.Ui;

public class ExportarConcentradoDialog extends JDialog {

    public static final String TITLE = "Exportar concentrado";

    final JComboBox<Scope> scopeCombo = new JComboBox<>();
    final Map<String, JCheckBox> statusChecks = new LinkedHashMap<>();
    final JRadioButton pdfButton = new JRadioButton("PDF (.pdf)", true);
    final JRadioButton excelButton = new JRadioButton("Excel (.xlsx)");
    final JCheckBox zipCheck = new JCheckBox(
            "Incluir archivo ZIP con los documentos adjuntos de los estatus elegidos", true);
    final JButton exportButton = Ui.primaryButton(TITLE, this::accept);

    private final List<Evidencia> evidences;
    private ConcentradoOptions options;

    public ExportarConcentradoDialog(Window owner, List<PlanAcademico> activePlans,
            List<Evidencia> evidences, String period, Integer selectedPlanId) {
        super(owner, TITLE, ModalityType.APPLICATION_MODAL);
        this.evidences = List.copyOf(evidences);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setUndecorated(true);
        setResizable(false);
        getRootPane().setWindowDecorationStyle(JRootPane.NONE);
        getRootPane().setBorder(Ui.lineBorder());
        getRootPane().registerKeyboardAction(event -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        populateScopes(activePlans, period, selectedPlanId);
        add(createHeader(), BorderLayout.NORTH);
        add(createContent(), BorderLayout.CENTER);
        add(createFooter(), BorderLayout.SOUTH);

        scopeCombo.addActionListener(event -> updateCounts());
        updateCounts();
        pack();
        setSize(Math.max(560, getWidth()), getHeight());
        setLocationRelativeTo(owner);
    }

    private void populateScopes(List<PlanAcademico> activePlans, String period, Integer selectedPlanId) {
        scopeCombo.addItem(new Scope("Todos los planes activos · Semestre " + period, period, null, null));
        for (PlanAcademico plan : activePlans) {
            if (!plan.isActivo() || plan.isEsPlantilla()) {
                continue;
            }
            String planName = plan.getNombrePlan();
            Scope planScope = new Scope(planName + " (plan completo)", null, plan.getIdPlanAcademico(), planName);
            scopeCombo.addItem(planScope);
            if (planScope.planId().equals(selectedPlanId)) {
                scopeCombo.setSelectedItem(planScope);
            }
        }
        TableCopySupport.install(scopeCombo);
    }

    private JPanel createHeader() {
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(Color.WHITE);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UIManager.getColor("Panel.borderColor")),
                BorderFactory.createEmptyBorder(14, 24, 14, 24)));
        JLabel titleLabel = new JLabel(TITLE);
        titleLabel.putClientProperty("FlatLaf.style", "font: bold, size: 18");
        header.add(titleLabel, BorderLayout.WEST);
        return header;
    }

    private JPanel createContent() {
        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(Color.WHITE);
        content.setBorder(BorderFactory.createEmptyBorder(16, 24, 16, 24));

        scopeCombo.setBackground(UIManager.getColor("TextField.background"));
        JPanel scopeField = Ui.field("Alcance de exportación", scopeCombo);
        scopeField.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(scopeField);
        content.add(Box.createVerticalStrut(14));
        content.add(sectionLabel("Estatus a incluir (cada estatus genera una tabla separada)"));
        content.add(createStatusRow());
        content.add(Box.createVerticalStrut(10));
        content.add(sectionLabel("Formato del documento"));
        content.add(createFormatRow());
        content.add(Box.createVerticalStrut(6));
        zipCheck.setAlignmentX(Component.LEFT_ALIGNMENT);
        zipCheck.setOpaque(false);
        content.add(zipCheck);
        return content;
    }

    private JPanel createFooter() {
        JButton cancelButton = Ui.secondaryButton("Cancelar", this::dispose);
        cancelButton.putClientProperty("FlatLaf.style", "minimumWidth: 104");
        exportButton.putClientProperty("FlatLaf.style", "font: bold; minimumWidth: 176");
        return DialogBar.footer(FlowLayout.RIGHT, cancelButton, exportButton);
    }

    private static JLabel sectionLabel(String text) {
        JLabel label = new JLabel(text);
        label.setForeground(UIManager.getColor("Text.secondaryForeground"));
        return label;
    }

    private JPanel createStatusRow() {
        JPanel row = optionRow();
        for (String status : ConcentradoOptions.STATUS_ORDER) {
            JCheckBox checkbox = new JCheckBox(status, true);
            checkbox.setOpaque(false);
            checkbox.addItemListener(event -> exportButton.setEnabled(!selectedStatuses().isEmpty()));
            statusChecks.put(status, checkbox);
            if (row.getComponentCount() > 0) {
                row.add(Box.createHorizontalStrut(8));
            }
            row.add(checkbox);
        }
        return row;
    }

    private JPanel createFormatRow() {
        ButtonGroup formatGroup = new ButtonGroup();
        formatGroup.add(pdfButton);
        formatGroup.add(excelButton);
        pdfButton.setOpaque(false);
        excelButton.setOpaque(false);
        JPanel row = optionRow();
        row.add(pdfButton);
        row.add(Box.createHorizontalStrut(16));
        row.add(excelButton);
        return row;
    }

    private static JPanel optionRow() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 4));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        return row;
    }

    private void updateCounts() {
        Scope scope = (Scope) scopeCombo.getSelectedItem();
        Map<String, Integer> counts = new HashMap<>();
        for (Evidencia evidence : evidences) {
            if (scope.includes(evidence)) {
                counts.merge(evidence.getNombreEstatus(), 1, Integer::sum);
            }
        }
        for (String status : ConcentradoOptions.STATUS_ORDER) {
            String label = status + " (" + counts.getOrDefault(status, 0) + ")";
            statusChecks.get(status).setText(label);
        }
    }

    private Set<String> selectedStatuses() {
        Set<String> statuses = new LinkedHashSet<>();
        for (Map.Entry<String, JCheckBox> entry : statusChecks.entrySet()) {
            if (entry.getValue().isSelected()) {
                statuses.add(entry.getKey());
            }
        }
        return statuses;
    }

    private void accept() {
        Scope scope = (Scope) scopeCombo.getSelectedItem();
        Set<String> statuses = selectedStatuses();
        if (statuses.isEmpty()) {
            return;
        }
        options = new ConcentradoOptions(scope.period(), scope.planId(), statuses, zipCheck.isSelected());
        dispose();
    }

    public ConcentradoOptions getOptions() {
        return options;
    }

    public boolean isExcelSelected() {
        return excelButton.isSelected();
    }

    public String getSelectedScopeName() {
        Scope scope = (Scope) scopeCombo.getSelectedItem();
        return scope.planId() == null ? scope.period() : scope.planName();
    }

    record Scope(String label, String period, Integer planId, String planName) {
        boolean includes(Evidencia evidence) {
            return planId == null ? period.equals(evidence.getPeriodo()) : planId == evidence.getIdPlanAcademico();
        }

        @Override
        public String toString() {
            return label;
        }
    }
}
