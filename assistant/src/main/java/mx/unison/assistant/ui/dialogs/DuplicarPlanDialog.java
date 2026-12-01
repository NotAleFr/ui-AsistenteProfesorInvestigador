package mx.unison.assistant.ui.dialogs;

import java.awt.*;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.*;

import mx.unison.assistant.model.PlanAcademico;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.service.PlanService.DuplicateMode;
import mx.unison.assistant.ui.common.DialogBar;
import mx.unison.assistant.ui.common.TableCopySupport;
import mx.unison.assistant.ui.common.Ui;

/**
 * Modal "Duplicar o versionar plan" (RF-24, RF-25). Con un plan regular ofrece nueva versión, copia
 * independiente o plantilla; con plantillas permite elegir una y crear un plan a partir de ella.
 * Solo recoge los datos: la vista llama al servicio.
 */
public class DuplicarPlanDialog extends JDialog {

    private static final String VERSION_SUFFIX_START = " (v";

    final AppServices services;
    final PlanFieldsPanel planFields = new PlanFieldsPanel("");
    final Map<DuplicateMode, JRadioButton> modeRadios = new LinkedHashMap<>();
    private String lastSuggestedName;
    final Map<DuplicateMode, JPanel> modeCards = new LinkedHashMap<>();
    final JLabel copyNoticeLabel = new JLabel();
    JComboBox<PlanAcademico> templateCombo;
    PlanAcademico sourcePlan;
    boolean accepted = false;

    // Duplicar o versionar un plan regular
    public static DuplicarPlanDialog forPlan(Window owner, AppServices services, PlanAcademico sourcePlan) {
        DuplicarPlanDialog dialog = new DuplicarPlanDialog(owner, services, "Duplicar o versionar plan");
        dialog.sourcePlan = sourcePlan;
        dialog.buildPlanContent();
        return dialog;
    }

    // Crear un plan regular desde una de las plantillas
    public static DuplicarPlanDialog forTemplates(Window owner, AppServices services,
                                                  List<PlanAcademico> templates, PlanAcademico selectedTemplate) {
        DuplicarPlanDialog dialog = new DuplicarPlanDialog(owner, services, "Crear plan desde plantilla");
        dialog.buildTemplateContent(templates, selectedTemplate);
        return dialog;
    }

    private DuplicarPlanDialog(Window owner, AppServices services, String title) {
        super(owner, title, ModalityType.APPLICATION_MODAL);
        this.services = services;
        setLayout(new BorderLayout());
        setResizable(false);

        JLabel titleLabel = new JLabel(title);
        titleLabel.putClientProperty("FlatLaf.style", "font: bold, size: 16");
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(Color.WHITE);
        header.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, UIManager.getColor("Panel.borderColor")),
            BorderFactory.createEmptyBorder(18, 24, 14, 24)
        ));
        header.add(titleLabel, BorderLayout.WEST);
        add(header, BorderLayout.NORTH);

        add(DialogBar.footer(
            FlowLayout.RIGHT,
            Ui.secondaryButton("Cancelar", () -> dispose()),
            Ui.primaryButton("Continuar", () -> onAccept())
        ), BorderLayout.SOUTH);

        copyNoticeLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
        copyNoticeLabel.putClientProperty("FlatLaf.style", "font: size: 12");
    }

    private void buildPlanContent() {
        JPanel content = createContentPanel();

        JLabel sourceLabel = new JLabel("Plan de origen: " + sourcePlan.getNombrePlan());
        sourceLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
        sourceLabel.putClientProperty("FlatLaf.style", "font: semibold, size: 12");
        sourceLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(sourceLabel);
        content.add(Box.createVerticalStrut(10));

        String sourceName = sourcePlan.getNombrePlan();
        ButtonGroup group = new ButtonGroup();
        addModeCard(content, group, DuplicateMode.NEW_VERSION,
            "Crear nueva versión (" + suggestedVersionName(sourceName) + ")",
            "Nace en Borrador y puede darse de alta conservando la versión original.");
        addModeCard(content, group, DuplicateMode.INDEPENDENT_COPY,
            "Copiar como plan independiente",
            "Crea un plan independiente con su propio nombre y periodo, sin vínculo con " + sourceName + ".");
        addModeCard(content, group, DuplicateMode.TEMPLATE,
            "Guardar como plantilla reutilizable",
            "Guarda una copia base para generar planes de futuros semestres.");

        content.add(Box.createVerticalStrut(6));
        planFields.setAlignmentX(Component.LEFT_ALIGNMENT);
        planFields.setYearAndPeriod(sourcePlan.getAnioPlan(), sourcePlan.getPeriodoPlan());
        content.add(planFields);
        content.add(Box.createVerticalStrut(12));
        content.add(copyNoticeLabel);

        modeRadios.get(DuplicateMode.NEW_VERSION).setSelected(true);
        onModeChanged();
        updateCopyNotice();
        finishLayout(content);
    }

    private void buildTemplateContent(List<PlanAcademico> templates, PlanAcademico selectedTemplate) {
        JPanel content = createContentPanel();

        templateCombo = new JComboBox<>();
        for (PlanAcademico template : templates) {
            templateCombo.addItem(template);
        }
        if (selectedTemplate != null) {
            templateCombo.setSelectedItem(selectedTemplate);
        }
        TableCopySupport.install(templateCombo);
        templateCombo.addActionListener(e -> onTemplateChanged());
        JPanel templateField = Ui.field("Plantilla", templateCombo);
        templateField.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(templateField);
        content.add(Box.createVerticalStrut(14));

        planFields.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(planFields);
        content.add(Box.createVerticalStrut(12));
        content.add(copyNoticeLabel);

        onTemplateChanged();
        finishLayout(content);
    }

    private JPanel createContentPanel() {
        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(Color.WHITE);
        content.setBorder(BorderFactory.createEmptyBorder(16, 24, 16, 24));
        copyNoticeLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        return content;
    }

    private void finishLayout(JPanel content) {
        add(content, BorderLayout.CENTER);
        pack();
        setSize(Math.max(getWidth(), 500), getHeight());
        setLocationRelativeTo(getOwner());
    }

    // Toda la tarjeta activa su opción.
    private void addModeCard(JPanel parent, ButtonGroup group, DuplicateMode mode, String title, String description) {
        JRadioButton radio = new JRadioButton(title);
        radio.setOpaque(false);
        radio.putClientProperty("FlatLaf.style", "font: semibold");
        radio.addActionListener(e -> onModeChanged());
        group.add(radio);
        modeRadios.put(mode, radio);

        JLabel descriptionLabel = new JLabel("<html>" + description + "</html>");
        descriptionLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
        descriptionLabel.putClientProperty("FlatLaf.style", "font: size: 12");
        descriptionLabel.setBorder(BorderFactory.createEmptyBorder(0, 26, 0, 0));

        JPanel card = new JPanel(new BorderLayout(0, 2));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(radio, BorderLayout.NORTH);
        card.add(descriptionLabel, BorderLayout.CENTER);
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, card.getPreferredSize().height + 20));
        card.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                radio.setSelected(true);
                onModeChanged();
            }
        });
        modeCards.put(mode, card);

        parent.add(card);
        parent.add(Box.createVerticalStrut(10));
    }

    private void onModeChanged() {
        DuplicateMode mode = getSelectedMode();
        for (Map.Entry<DuplicateMode, JPanel> entry : modeCards.entrySet()) {
            boolean selected = entry.getKey() == mode;
            JPanel card = entry.getValue();
            Color borderColor = selected ? UIManager.getColor("Component.accentColor")
                : UIManager.getColor("Panel.borderColor");
            if (borderColor == null) {
                borderColor = Color.LIGHT_GRAY;
            }
            card.setBackground(selected ? UIManager.getColor("Panel.subtleBackground") : Color.WHITE);
            card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(borderColor),
                BorderFactory.createEmptyBorder(8, 10, 8, 10)
            ));
        }
        applySuggestedName(suggestedName(mode));
    }

    // Conserva el nombre si el usuario cambió la sugerencia anterior.
    private void applySuggestedName(String suggestion) {
        String currentName = planFields.nameField.getText().trim();
        if (currentName.isEmpty() || currentName.equals(lastSuggestedName)) {
            planFields.nameField.setText(suggestion);
        }
        lastSuggestedName = suggestion;
    }

    private void onTemplateChanged() {
        sourcePlan = (PlanAcademico) templateCombo.getSelectedItem();
        if (sourcePlan != null) {
            planFields.setYearAndPeriod(sourcePlan.getAnioPlan(), sourcePlan.getPeriodoPlan());
            applySuggestedName("Plan " + sourcePlan.getPeriodoPlan());
        }
        updateCopyNotice();
    }

    private void updateCopyNotice() {
        if (sourcePlan == null) {
            copyNoticeLabel.setText(" ");
            return;
        }
        try {
            int recordCount = services.planes.countRecords(sourcePlan.getIdPlanAcademico());
            copyNoticeLabel.setText(copyNoticeText(recordCount));
        } catch (SQLException e) {
            e.printStackTrace();
            copyNoticeLabel.setText("Los registros se copiarán con estatus Pendiente y sin archivos adjuntos.");
        }
    }

    static String copyNoticeText(int recordCount) {
        if (recordCount == 1) {
            return "Se copiará 1 registro con estatus Pendiente y sin archivos adjuntos.";
        }
        return "Se copiarán " + recordCount + " registros con estatus Pendiente y sin archivos adjuntos.";
    }

    private String suggestedName(DuplicateMode mode) {
        String sourceName = sourcePlan.getNombrePlan();
        if (mode == DuplicateMode.NEW_VERSION) {
            return suggestedVersionName(sourceName);
        }
        if (mode == DuplicateMode.TEMPLATE) {
            return "Plantilla " + baseName(sourceName);
        }
        return baseName(sourceName) + " (copia)";
    }

    // "Plan 2026-2" -> "Plan 2026-2 (v2)"; "Plan 2026-2 (v2)" -> "Plan 2026-2 (v3)"
    static String suggestedVersionName(String sourceName) {
        int versionNumber = versionSuffixNumber(sourceName);
        int nextVersion = versionNumber < 1 ? 2 : versionNumber + 1;
        return baseName(sourceName) + VERSION_SUFFIX_START + nextVersion + ")";
    }

    // Número del sufijo " (vN)"; -1 si el nombre no lo tiene
    private static int versionSuffixNumber(String name) {
        int suffixStart = name.lastIndexOf(VERSION_SUFFIX_START);
        if (suffixStart < 0 || !name.endsWith(")")) {
            return -1;
        }
        String digits = name.substring(suffixStart + VERSION_SUFFIX_START.length(), name.length() - 1);
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // Nombre sin el sufijo " (vN)"
    private static String baseName(String name) {
        if (versionSuffixNumber(name) < 0) {
            return name;
        }
        return name.substring(0, name.lastIndexOf(VERSION_SUFFIX_START));
    }

    private void onAccept() {
        if (sourcePlan == null) {
            Ui.info(this, "Aviso", "Elige una plantilla.");
            return;
        }
        if (!planFields.validateInput(this)) {
            return;
        }
        accepted = true;
        dispose();
    }

    public boolean isAccepted() {
        return accepted;
    }

    // null cuando el diálogo crea un plan desde plantilla
    public DuplicateMode getSelectedMode() {
        for (Map.Entry<DuplicateMode, JRadioButton> entry : modeRadios.entrySet()) {
            if (entry.getValue().isSelected()) {
                return entry.getKey();
            }
        }
        return null;
    }

    public PlanAcademico getSourcePlan() {
        return sourcePlan;
    }

    public String getTargetName() {
        return planFields.getPlanName();
    }

    public int getTargetYear() {
        return planFields.getYear();
    }

    public String getTargetPeriod() {
        return planFields.getPeriod();
    }
}
