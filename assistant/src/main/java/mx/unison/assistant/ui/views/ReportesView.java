package mx.unison.assistant.ui.views;

import java.awt.*;
import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Year;
import java.util.List;
import java.util.concurrent.ExecutionException;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;

import mx.unison.assistant.model.ArchivosReporteAnual;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.service.ReporteService;
import mx.unison.assistant.ui.common.PageHeader;
import mx.unison.assistant.ui.common.Ui;

public class ReportesView extends JPanel {

    private final AppServices services;

    private final JComboBox<Integer> yearCombo = new JComboBox<>();
    private final JLabel reportSubtitle = new JLabel();
    private final JLabel emptyNoticeLabel = new JLabel();
    private final JButton exportExcelButton;
    private final JButton exportAnnualButton;

    private DefaultTableModel previewModel;
    private int selectedYear = Year.now().getValue();
    private List<Evidencia> currentEvidences = List.of();
    private boolean updatingYearCombo;
    // true si falló la consulta del año: la tabla vacía no significa que el año no tenga evidencias
    private boolean yearLoadFailed;

    public ReportesView(AppServices services) {
        this.services = services;
        setLayout(new BorderLayout());
        Ui.applyViewStyle(this);

        exportExcelButton = Ui.secondaryButton("Exportar Excel (.xlsx)", () -> onExportExcel());
        exportAnnualButton = Ui.primaryButton("Exportar reporte anual", () -> onExport());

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
        metaRow.add(new JLabel("<html><b>Formato:</b> Anexo 5 — Reglamento PEDPD</html>"));
        metaRow.add(new JLabel("<html><b>Categoría:</b> Profesor-Investigador Titular</html>"));
        // Celda vacía: la segunda fila solo lleva Categoría
        metaRow.add(new JLabel());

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
        yearLoadFailed = false;
        try {
            currentEvidences = services.reportes.getAnnualReport(year);
        } catch (SQLException e) {
            currentEvidences = List.of();
            yearLoadFailed = true;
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
        if (yearLoadFailed) {
            emptyNoticeLabel.setText("No se pudieron cargar las evidencias del año " + year + ".");
        } else {
            emptyNoticeLabel.setText("No hay evidencias en estatus \"Entregado\" para el año " + year + ".");
        }
        emptyNoticeLabel.setVisible(!hasRows);
    }

    public void onExportExcel() {
        if (yearLoadFailed) {
            showYearNotLoadedError();
            return;
        }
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
        setExportRunning(true);

        SwingWorker<Path, Void> exportWorker = new SwingWorker<>() {
            @Override
            protected Path doInBackground() throws Exception {
                return services.reportes.exportAnnualReportXlsx(year, destinationPath);
            }

            @Override
            protected void done() {
                setExportRunning(false);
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

    // Concentrado anual (RF-18): un PDF con las evidencias entregadas y un ZIP con sus adjuntos
    public void onExport() {
        if (yearLoadFailed) {
            showYearNotLoadedError();
            return;
        }
        int year = selectedYear;
        if (currentEvidences.isEmpty()) {
            boolean proceed = Ui.confirm(
                this,
                "El concentrado anual de " + year + " está vacío: no hay evidencias en estatus \"Entregado\".\n"
                    + "¿Deseas exportarlo de todos modos?"
            );
            if (!proceed) {
                return;
            }
        }

        Path pdfPath = choosePdfDestination(year);
        if (pdfPath == null) {
            return;
        }
        Path zipPath = ReporteService.zipPathFor(pdfPath);
        if (!Ui.confirm(this, describeAnnualDestinations(pdfPath, zipPath))) {
            return;
        }

        runAnnualExportInBackground(year, pdfPath);
    }

    private Path choosePdfDestination(int year) {
        JFileChooser fileChooser = new JFileChooser();
        fileChooser.setDialogTitle("Guardar reporte anual (PDF + ZIP de adjuntos)");
        fileChooser.setFileFilter(new FileNameExtensionFilter("Documento PDF (*.pdf)", "pdf"));
        fileChooser.setSelectedFile(new File("reporte_anual_" + year + ".pdf"));

        int selection = fileChooser.showSaveDialog(this);
        if (selection != JFileChooser.APPROVE_OPTION) {
            return null;
        }
        return ReporteService.normalizePdfPath(fileChooser.getSelectedFile().toPath());
    }

    private static String describeAnnualDestinations(Path pdfPath, Path zipPath) {
        return "Se guardarán dos archivos:\n"
            + describeDestination(pdfPath) + "\n"
            + describeDestination(zipPath) + "\n\n"
            + "¿Deseas continuar?";
    }

    private static String describeDestination(Path path) {
        // Un enlace roto también cuenta como archivo existente: se reemplazaría
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return "• " + path.toAbsolutePath() + " (ya existe, se reemplazará)";
        }
        return "• " + path.toAbsolutePath();
    }

    private void runAnnualExportInBackground(int year, Path pdfPath) {
        setExportRunning(true);

        SwingWorker<ArchivosReporteAnual, Void> exportWorker = new SwingWorker<>() {
            @Override
            protected ArchivosReporteAnual doInBackground() throws Exception {
                return services.reportes.exportAnnualReport(year, pdfPath);
            }

            @Override
            protected void done() {
                setExportRunning(false);
                try {
                    ArchivosReporteAnual savedFiles = get();
                    Ui.info(
                        ReportesView.this,
                        "Reporte exportado",
                        "Se guardó el reporte anual " + year + " en:\n"
                            + savedFiles.getArchivoPdf() + "\n"
                            + savedFiles.getArchivoZip()
                    );
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    showError("La exportación del reporte anual fue interrumpida. Intenta de nuevo.");
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    showError("No se pudo exportar el reporte anual:\n" + cause.getMessage()
                        + "\n\nRevisa el problema e intenta de nuevo.");
                }
            }
        };
        exportWorker.execute();
    }

    // Mientras corre una exportación no se puede iniciar otra
    private void setExportRunning(boolean running) {
        exportExcelButton.setEnabled(!running);
        exportAnnualButton.setEnabled(!running);
        if (running) {
            setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        } else {
            setCursor(Cursor.getDefaultCursor());
        }
    }

    private void showYearNotLoadedError() {
        showError("No se pudieron cargar las evidencias del año " + selectedYear
            + ", así que no se puede exportar. Vuelve a elegir el año e intenta de nuevo.");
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
