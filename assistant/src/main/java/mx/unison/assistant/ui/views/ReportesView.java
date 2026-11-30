package mx.unison.assistant.ui.views;

import java.awt.*;
import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Year;
import java.util.List;
import java.util.concurrent.ExecutionException;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import java.sql.SQLException;
import java.util.Optional;

<<<<<<< HEAD
import mx.unison.assistant.model.PlanAcademico;
import mx.unison.assistant.service.AppServices;
=======
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.service.ReporteService;
>>>>>>> 60c7f69 (feat(ui): conecta ReportesView a la BD y agrega exportacion a Excel)
import mx.unison.assistant.ui.common.PageHeader;
import mx.unison.assistant.ui.common.Ui;


<<<<<<< HEAD
public class ReportesView extends JPanel {
    final AppServices services;

    //arreglar combo box
    JComboBox<String> yearCombo = new JComboBox<>(SampleData.getYears());
    JLabel reportSubtitle = new JLabel();
    DefaultTableModel previewModel;
    int selectedYear = Integer.parseInt(SampleData.getYears()[0]);
    int idPlanActivo;
    PlanAcademico planAExportar;
    //ERROR HANDLING: si no hay plan a exportar
    boolean estaPlanDisponible;

    public ReportesView(AppServices services) {
=======
    private final AppServices services;

    private final JComboBox<Integer> yearCombo = new JComboBox<>();
    private final JLabel reportSubtitle = new JLabel();
    private final JLabel emptyNoticeLabel = new JLabel();
    private final JButton exportExcelButton;

    private DefaultTableModel previewModel;
    private int selectedYear = Year.now().getValue();
    private List<Evidencia> currentEvidences = List.of();
    private boolean updatingYearCombo;

    public ReportesView(AppServices services) {
        this.services = services;
>>>>>>> 60c7f69 (feat(ui): conecta ReportesView a la BD y agrega exportacion a Excel)
        setLayout(new BorderLayout());
        this.services = services; 
        this.estaPlanDisponible = false;

        try { 
            Optional<PlanAcademico> planAcademicoOpt = this.services.planes.getActivoPlanAcademico();
            if (planAcademicoOpt.isPresent()){
                this.estaPlanDisponible = true;
                this.planAExportar = planAcademicoOpt.get();
                this.idPlanActivo = this.planAExportar.getIdPlanAcademico();
            } else {
                Ui.info(this, "Error", "Hubo un error consiguiendo el Plan Activo, verifica que se ha dado de alta un plan");
                this.estaPlanDisponible = false;
            }
            
        } catch (SQLException sqle) {

        }

        Ui.applyViewStyle(this);

        exportExcelButton = Ui.secondaryButton("Exportar Excel (.xlsx)", () -> onExportExcel());

        PageHeader header = new PageHeader("Reporte de evidencia anual");
        header.addAction(exportExcelButton);
        header.addAction(Ui.primaryButton("Exportar reporte anual", () -> onExport()));
        header.addAction(Ui.secondaryButton("Refrescar Plan", () -> onRefresh())); 

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(header, BorderLayout.NORTH);
        top.add(createYearBar(), BorderLayout.CENTER);

        add(top, BorderLayout.NORTH);
        add(createReportPreview(), BorderLayout.CENTER);

        reload();
    }

    public void reload() {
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
        sheet.add(createDeliveredTable(), BorderLayout.CENTER);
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
        uniLabel.setFocusable(false);
        uniLabel.setLineWrap(true);
        uniLabel.setWrapStyleWord(true);
        uniLabel.setOpaque(false);
        uniLabel.setBorder(null);
        uniLabel.putClientProperty("FlatLaf.style", "font: semibold, size: 14");
        uniLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        reportSubtitle.putClientProperty("FlatLaf.style", "font: semibold, size: 15");
        reportSubtitle.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel metaRow = new JPanel(new GridLayout(2, 2, 16, 6));
        metaRow.setOpaque(false);
        metaRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        metaRow.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 1, 0, UIManager.getColor("Panel.borderColor")),
            BorderFactory.createEmptyBorder(10, 0, 10, 0)
        ));
        metaRow.add(new JLabel("<html><b>Académico:</b> Dra. Mery Helen Pesantes Espinoza</html>"));
        metaRow.add(new JLabel("<html><b>PRODEP Vigente:</b> Sí</html>"));
        metaRow.add(new JLabel("<html><b>Categoría:</b> Profesor-Investigador Titular</html>"));
        metaRow.add(new JLabel("<html><b>Formato:</b> Anexo 5 — Reglamento PEDPD</html>"));

        docHeader.add(uniLabel);
        docHeader.add(Box.createVerticalStrut(16));
        docHeader.add(reportSubtitle);
        docHeader.add(Box.createVerticalStrut(14));
        docHeader.add(metaRow);
        return docHeader;
    }

    private JPanel createDeliveredTable() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setOpaque(false);

        JLabel sectionTitle = new JLabel("Evidencias concluidas (Entregado)");
        sectionTitle.putClientProperty("FlatLaf.style", "font: semibold, size: 14");

        String[] columns = { "Categoría", "Título", "Tipo de actividad", "Criterio", "Periodo", "Puntaje", "Documentos" };
        previewModel = new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };

        JTable table = new JTable(previewModel);
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, Ui.tooltipCellRenderer());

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

        previewModel.setRowCount(0);
        try {
            currentEvidences = services.reportes.getAnnualReport(year);
        } catch (SQLException e) {
            currentEvidences = List.of();
            showError("No se pudieron cargar las evidencias del año " + year + ": " + e.getMessage());
        }

        for (Evidencia evidence : currentEvidences) {
            previewModel.addRow(new Object[] {
                safeText(evidence.getNombreCategoria()),
                safeText(evidence.getTitulo()),
                safeText(evidence.getNombreTipoEvidencia()),
                formatCriterion(evidence.getNombreOpcion()),
                safeText(evidence.getPeriodo()),
                formatScore(evidence.getPuntajeOpcion()),
                ReporteService.formatDocumentsPreview(evidence.getDocumentos())
            });
        }

        boolean hasRows = !currentEvidences.isEmpty();
        emptyNoticeLabel.setText("No hay evidencias en estatus \"Entregado\" para el año " + year + ".");
        emptyNoticeLabel.setVisible(!hasRows);
    }

    public void onExportExcel() {
        if (currentEvidences.isEmpty()) {
            boolean proceed = Ui.confirm(
                this,
                "El año " + selectedYear + " no tiene evidencias en estatus \"Entregado\".\n"
                    + "¿Deseas exportar el archivo Excel vacío de todos modos?"
            );
            if (!proceed) {
                return;
            }
        }

        Path destinationPath = chooseExcelDestination(selectedYear);
        if (destinationPath == null) {
            return;
        }

        if (Files.exists(destinationPath)
                && !Ui.confirm(this, "El archivo ya existe:\n" + destinationPath + "\n\n¿Deseas reemplazarlo?")) {
            return;
        }

        runExcelExportInBackground(selectedYear, destinationPath);
    }

    private Path chooseExcelDestination(int year) {
        JFileChooser fileChooser = new JFileChooser();
        fileChooser.setDialogTitle("Guardar reporte anual en Excel");
        fileChooser.setFileFilter(new FileNameExtensionFilter("Libro de Excel (*.xlsx)", "xlsx"));
        fileChooser.setSelectedFile(new File("reporte_anual_" + year + ".xlsx"));

        int selection = fileChooser.showSaveDialog(this);
        if (selection != JFileChooser.APPROVE_OPTION) {
            return null;
        }
        return ReporteService.normalizeXlsxPath(fileChooser.getSelectedFile().toPath());
    }

    private void runExcelExportInBackground(int year, Path destinationPath) {
        exportExcelButton.setEnabled(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));

        SwingWorker<Path, Void> exportWorker = new SwingWorker<>() {
            @Override
            protected Path doInBackground() throws Exception {
                return services.reportes.exportAnnualReportXlsx(year, destinationPath);
            }

            @Override
            protected void done() {
                exportExcelButton.setEnabled(true);
                setCursor(Cursor.getDefaultCursor());
                try {
                    Path savedPath = get();
                    Ui.info(
                        ReportesView.this,
                        "Reporte exportado",
                        "Se guardó el reporte anual en:\n" + savedPath.toAbsolutePath()
                    );
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    showError("La exportación a Excel fue interrumpida.");
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    showError("No se pudo exportar el archivo Excel: " + cause.getMessage());
                }
            }
        };
        exportWorker.execute();
    }

    public void onExport() {
        Ui.info(this, "Exportar reporte anual", "Se exportará el reporte anual " + selectedYear + " (PDF + ZIP de adjuntos).");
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
