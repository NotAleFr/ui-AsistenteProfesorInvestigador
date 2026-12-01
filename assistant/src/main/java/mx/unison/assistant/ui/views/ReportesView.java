package mx.unison.assistant.ui.views;

import java.awt.*;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Year;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;

import mx.unison.assistant.model.ConcentradoOptions;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.service.ReporteService;
import mx.unison.assistant.ui.common.ConcentradoExport;
import mx.unison.assistant.ui.common.PageHeader;
import mx.unison.assistant.ui.common.TableCopySupport;
import mx.unison.assistant.ui.common.Ui;

public class ReportesView extends JPanel {

    private final AppServices services;

    private final JComboBox<Integer> yearCombo = new JComboBox<>();
    private final JTextField reportSubtitle = new JTextField();
    private final JTextPane academicDetails = new JTextPane();
    private final JLabel emptyNoticeLabel = new JLabel();
    private final Map<String, JCheckBox> statusChecks = new LinkedHashMap<>();
    private final JButton exportExcelButton;
    private final JButton exportAnnualButton;

    private DefaultTableModel previewModel;
    private int selectedYear = Year.now().getValue();
    private List<Evidencia> annualEvidences = List.of();
    private boolean exportRunning;
    private boolean updatingYearCombo;
    // true si falló la consulta del año: la tabla vacía no significa que el año no tenga evidencias
    private boolean yearLoadFailed;

    public ReportesView(AppServices services) {
        this.services = services;
        setLayout(new BorderLayout());
        Ui.applyViewStyle(this);

        exportExcelButton = Ui.secondaryButton("Exportar Excel (.xlsx)", () -> onExportExcel());
        exportAnnualButton = Ui.primaryButton("Exportar reporte en PDF", () -> onExport());

        PageHeader header = new PageHeader("Reporte de evidencia anual");
        header.addAction(exportExcelButton);
        header.addAction(exportAnnualButton);

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(header, BorderLayout.NORTH);
        top.add(createYearBar(), BorderLayout.CENTER);

        add(top, BorderLayout.NORTH);
        add(createReportPreview(), BorderLayout.CENTER);

        reload();
    }

    public void reload() {
        refreshAcademicName();
        List<Integer> availableYears = fetchAvailableYears();
        int targetYear = availableYears.contains(selectedYear) ? selectedYear : availableYears.get(0);

        updatingYearCombo = true;
        try {
            yearCombo.removeAllItems();
            for (Integer year : availableYears) {
                yearCombo.addItem(year);
            }
            yearCombo.setSelectedItem(targetYear);
        } finally {
            updatingYearCombo = false;
        }

        loadYear(targetYear);
    }

    private void refreshAcademicName() {
        try {
            String academicName = services.auth.getAcademicName()
                    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            academicDetails.setText("<html><b>Académico:</b> " + academicName + "</html>");
        } catch (SQLException failure) {
            showError("No se pudo cargar el nombre de la cuenta local.");
        }
    }

    private List<Integer> fetchAvailableYears() {
        try {
            List<Integer> years = services.reportes.listAvailableYears();
            if (!years.isEmpty()) {
                return years;
            }
        } catch (SQLException e) {
            showError("No se pudieron cargar los años disponibles: " + e.getMessage());
        }
        return List.of(Year.now().getValue());
    }

    private JPanel createYearBar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        bar.setOpaque(false);
        bar.setBorder(BorderFactory.createEmptyBorder(0, 0, 14, 0));

        JLabel yearLabel = new JLabel("Año del reporte:");
        yearLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));

        TableCopySupport.install(yearCombo);
        yearCombo.setPreferredSize(new Dimension(100, 32));
        yearCombo.addActionListener(e -> {
            if (updatingYearCombo) {
                return;
            }
            Integer chosenYear = (Integer) yearCombo.getSelectedItem();
            if (chosenYear != null) {
                loadYear(chosenYear);
            }
        });

        bar.add(yearLabel);
        bar.add(yearCombo);
        JLabel statusLabel = new JLabel("Estatus");
        statusLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
        bar.add(statusLabel);
        for (String status : ConcentradoOptions.STATUS_ORDER) {
            JCheckBox checkBox = new JCheckBox(status, true);
            checkBox.setOpaque(false);
            checkBox.addItemListener(event -> updatePreview());
            statusChecks.put(status, checkBox);
            bar.add(checkBox);
        }
        return bar;
    }

    private JScrollPane createReportPreview() {
        JPanel backdrop = new JPanel(new BorderLayout());
        backdrop.setBackground(UIManager.getColor("Alertas.background"));
        backdrop.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(UIManager.getColor("Panel.borderColor")),
            BorderFactory.createEmptyBorder(18, 18, 18, 18)
        ));

        JPanel sheet = new JPanel(new BorderLayout(0, 20));
        sheet.setBackground(Color.WHITE);
        sheet.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(UIManager.getColor("Panel.borderColor")),
            BorderFactory.createEmptyBorder(28, 32, 28, 32)
        ));

        sheet.add(createDocumentHeader(), BorderLayout.NORTH);
        sheet.add(createEvidenceTable(), BorderLayout.CENTER);
        backdrop.add(sheet, BorderLayout.CENTER);

        JScrollPane scroll = new JScrollPane(backdrop);
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    private JPanel createDocumentHeader() {
        JPanel docHeader = new JPanel();
        docHeader.setLayout(new BoxLayout(docHeader, BoxLayout.Y_AXIS));
        docHeader.setOpaque(false);

        JTextArea uniLabel = new JTextArea(
            "UNIVERSIDAD DE SONORA\n"
            + "FACULTAD INTERDISCIPLINARIA DE INGENIERÍA · DEPARTAMENTO DE INGENIERÍA INDUSTRIAL\n"
            + "CAMPUS HERMOSILLO"
        );
        uniLabel.setEditable(false);
        TableCopySupport.makeCopyable(uniLabel);
        uniLabel.setLineWrap(true);
        uniLabel.setWrapStyleWord(true);
        uniLabel.setOpaque(false);
        uniLabel.setBorder(null);
        uniLabel.putClientProperty("FlatLaf.style", "font: semibold, size: 14");
        uniLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        reportSubtitle.setEditable(false);
        reportSubtitle.setOpaque(false);
        reportSubtitle.setBorder(null);
        TableCopySupport.makeCopyable(reportSubtitle);
        reportSubtitle.putClientProperty("FlatLaf.style", "font: semibold, size: 15");
        reportSubtitle.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel metaRow = new JPanel(new BorderLayout());
        metaRow.setOpaque(false);
        metaRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        metaRow.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 1, 0, UIManager.getColor("Panel.borderColor")),
            BorderFactory.createEmptyBorder(10, 0, 10, 0)
        ));
        academicDetails.setContentType("text/html");
        academicDetails.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        academicDetails.setFont(UIManager.getFont("Label.font"));
        academicDetails.setEditable(false);
        academicDetails.setOpaque(false);
        academicDetails.setBorder(null);
        TableCopySupport.makeCopyable(academicDetails);
        metaRow.add(academicDetails, BorderLayout.CENTER);

        docHeader.add(uniLabel);
        docHeader.add(Box.createVerticalStrut(16));
        docHeader.add(reportSubtitle);
        docHeader.add(Box.createVerticalStrut(14));
        docHeader.add(metaRow);
        return docHeader;
    }

    private JPanel createEvidenceTable() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setOpaque(false);

        JLabel sectionTitle = new JLabel("Evidencias");
        sectionTitle.putClientProperty("FlatLaf.style", "font: semibold, size: 14");

        String[] columns = {
            "Estatus", "Categoría", "Título", "Tipo de actividad", "Criterio", "Periodo", "Acreditación", "Puntaje", "Documentos"
        };
        previewModel = new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };

        JTable table = new JTable(previewModel);
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, Ui.tooltipCellRenderer());
        TableCopySupport.install(table);

        JPanel tableBox = new JPanel(new BorderLayout());
        tableBox.setBackground(Color.WHITE);
        tableBox.setBorder(Ui.lineBorder());
        tableBox.add(table.getTableHeader(), BorderLayout.NORTH);
        tableBox.add(table, BorderLayout.CENTER);

        emptyNoticeLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
        emptyNoticeLabel.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
        emptyNoticeLabel.setVisible(false);

        panel.add(sectionTitle, BorderLayout.NORTH);
        panel.add(tableBox, BorderLayout.CENTER);
        panel.add(emptyNoticeLabel, BorderLayout.SOUTH);
        return panel;
    }

    public void loadYear(int year) {
        this.selectedYear = year;
        reportSubtitle.setText("Informe anual de las actividades académicas para el año escolar " + year);
        reportSubtitle.setCaretPosition(0);

        yearLoadFailed = false;
        try {
            annualEvidences = services.reportes.getAnnualReport(year, statusChecks.keySet());
        } catch (SQLException e) {
            annualEvidences = List.of();
            yearLoadFailed = true;
            showError("No se pudieron cargar las evidencias del año " + year + ": " + e.getMessage());
        }

        updatePreview();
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

    private void updatePreview() {
        Set<String> statuses = selectedStatuses();
        previewModel.setRowCount(0);
        for (Evidencia evidence : annualEvidences) {
            if (!statuses.contains(evidence.getNombreEstatus())) {
                continue;
            }
            previewModel.addRow(new Object[] {
                evidence.getNombreEstatus(),
                safeText(evidence.getNombreCategoria()),
                safeText(evidence.getTitulo()),
                safeText(evidence.getNombreTipoEvidencia()),
                formatCriterion(evidence.getNombreOpcion()),
                safeText(evidence.getPeriodo()),
                services.reportes.accreditationLabel(evidence),
                evidence.getIdOpcion() > 0 ? formatScore(evidence.getPuntajeOpcion()) : "—",
                ReporteService.formatDocumentsPreview(evidence.getDocumentos())
            });
        }

        if (yearLoadFailed) {
            emptyNoticeLabel.setText("No se pudieron cargar las evidencias del año " + selectedYear + ".");
        } else if (statuses.isEmpty()) {
            emptyNoticeLabel.setText("Selecciona al menos un estatus.");
        } else {
            emptyNoticeLabel.setText("No hay evidencias con los estatus seleccionados en " + selectedYear + ".");
        }
        emptyNoticeLabel.setVisible(previewModel.getRowCount() == 0);
        updateExportButtons();
    }

    public void onExportExcel() {
        exportAnnual(true);
    }

    public void onExport() {
        exportAnnual(false);
    }

    private void exportAnnual(boolean excel) {
        Set<String> statuses = selectedStatuses();
        if (yearLoadFailed || statuses.isEmpty() || exportRunning) {
            return;
        }
        int year = selectedYear;
        if (previewModel.getRowCount() == 0 && !Ui.confirm(this,
                "No hay evidencias con los estatus seleccionados en " + year + ".\n"
                + "¿Deseas exportar el reporte vacío?")) {
            return;
        }

        String format = excel ? "Excel" : "PDF";
        String extension = excel ? ".xlsx" : ".pdf";
        Path destination = ConcentradoExport.askDestination(services, this,
                "Guardar reporte anual (" + format + " + ZIP de adjuntos)", "reporte_anual_" + year + extension,
                excel, true);
        if (destination == null) {
            return;
        }

        setExportRunning(true);
        ConcentradoExport.runInBackground(this, "el reporte anual " + year,
                () -> excel ? services.reportes.exportAnnualReportXlsx(year, statuses, destination)
                            : services.reportes.exportAnnualReport(year, statuses, destination),
                () -> setExportRunning(false));
    }

    private void setExportRunning(boolean running) {
        exportRunning = running;
        setCursor(running ? Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR) : Cursor.getDefaultCursor());
        updateExportButtons();
    }

    private void updateExportButtons() {
        boolean canExport = !exportRunning && !yearLoadFailed && !selectedStatuses().isEmpty();
        exportExcelButton.setEnabled(canExport);
        exportAnnualButton.setEnabled(canExport);
    }

    private void showError(String message) {
        JOptionPane.showMessageDialog(this, message, "Error", JOptionPane.ERROR_MESSAGE);
    }

    private static String safeText(String text) {
        return text != null ? text : "";
    }

    private static String formatCriterion(String optionName) {
        if (optionName == null || optionName.isBlank()) {
            return "Sin criterio";
        }
        return optionName;
    }

    private static String formatScore(double score) {
        if (score == Math.rint(score)) {
            return String.valueOf((long) score);
        }
        return BigDecimal.valueOf(score).stripTrailingZeros().toPlainString();
    }
}
