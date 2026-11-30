package mx.unison.assistant.service;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Year;
import java.util.List;
import mx.unison.assistant.data.AlertaDAO;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.data.DocumentoDAO;
import mx.unison.assistant.data.EvidenciaDAO;
import mx.unison.assistant.data.PlanAcademicoDAO;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.PlanAcademico;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReporteServiceTest {

    private static final int TIPO_DISENO_PLANES = 1;
    private static final int OPCION_COORDINADOR = 1;
    private static final int ESTATUS_PENDIENTE = 1;
    private static final int ESTATUS_EN_PROCESO = 2;
    private static final int ESTATUS_ENTREGADO = 3;
    private static final int ACREDITACION_ACEPTADO = 3;

    @TempDir
    Path tempDir;

    private PlanService planService;
    private EvidenciaService evidenciaService;
    private ReporteService reporteService;
    private int planSequence;

    @BeforeEach
    void setUp() {
        DatabaseConnection.setDbFilePath(tempDir.resolve("test_reportes.db").toString());

        DocumentoService documentoService = new DocumentoService(
                new DocumentoDAO(), tempDir.resolve("archivos_adjuntos").toString());
        EvidenciaDAO evidenciaDAO = new EvidenciaDAO();
        AlertaService alertaService = new AlertaService(evidenciaDAO, new AlertaDAO());
        planService = new PlanService(new PlanAcademicoDAO(), evidenciaDAO, documentoService, alertaService);
        evidenciaService = new EvidenciaService(evidenciaDAO, documentoService, alertaService);
        reporteService = new ReporteService(evidenciaDAO);
    }

    @AfterEach
    void tearDown() {
        DatabaseConnection.setDbFilePath(null);
    }

    @Test
    void annualReportIncludesOnlyDeliveredEvidencesFromActivePlansForSelectedYear() throws Exception {
        PlanAcademico activePlan2026 = createPlan(2026, "2026-1", true);
        PlanAcademico draftPlan2026 = createPlan(2026, "2026-2", false);
        PlanAcademico activePlan2025 = createPlan(2025, "2025-2", true);

        createEvidence(activePlan2026, "Diseño curricular", "2026-1", ESTATUS_ENTREGADO, List.of());
        createEvidence(activePlan2026, "Actividad en proceso", "2026-1", ESTATUS_EN_PROCESO, List.of());
        createEvidence(activePlan2026, "Actividad pendiente", "2026-1", ESTATUS_PENDIENTE, List.of());
        createEvidence(draftPlan2026, "Entregado en borrador", "2026-2", ESTATUS_ENTREGADO, List.of());
        createEvidence(activePlan2025, "Entregado otro año", "2025-2", ESTATUS_ENTREGADO, List.of());

        List<Evidencia> report2026 = reporteService.getAnnualReport(2026);
        assertEquals(1, report2026.size());
        assertEquals("Diseño curricular", report2026.get(0).getTitulo());
    }

    @Test
    void exportAnnualReportXlsxWritesHeaderRowsScoresFormulaAndDocuments() throws Exception {
        PlanAcademico activePlan = createPlan(2026, "2026-1", true);
        File pdfAttachment = createSampleFile("constancia_evaluación.pdf");
        File jpgAttachment = createSampleFile("evidencia_ñ.jpg");

        createEvidence(
                activePlan,
                "Evaluación académica año 2026",
                "2026-1",
                ESTATUS_ENTREGADO,
                List.of(pdfAttachment, jpgAttachment)
        );
        createEvidence(
                activePlan,
                "Revisión de plan de estudios",
                "2026-2",
                ESTATUS_ENTREGADO,
                List.of()
        );

        Path outputWithoutExtension = tempDir.resolve("exports").resolve("reporte_anual_2026");
        Path savedFile = reporteService.exportAnnualReportXlsx(2026, outputWithoutExtension);

        assertTrue(savedFile.toString().endsWith(".xlsx"));
        assertTrue(Files.isRegularFile(savedFile));

        try (InputStream inputStream = Files.newInputStream(savedFile);
             XSSFWorkbook workbook = new XSSFWorkbook(inputStream)) {
            assertEquals(1, workbook.getNumberOfSheets());
            Sheet sheet = workbook.getSheetAt(0);
            assertEquals("Reporte Anual 2026", sheet.getSheetName());
            assertEquals("UNIVERSIDAD DE SONORA", sheet.getRow(0).getCell(0).getStringCellValue());
            assertTrue(sheet.getRow(2).getCell(0).getStringCellValue().contains("2026"));

            Row headerRow = sheet.getRow(7);
            assertEquals("Categoría", headerRow.getCell(0).getStringCellValue());
            assertEquals("Título", headerRow.getCell(1).getStringCellValue());
            assertEquals("Criterio", headerRow.getCell(3).getStringCellValue());
            assertEquals("Puntaje", headerRow.getCell(5).getStringCellValue());
            assertEquals("Documentos", headerRow.getCell(6).getStringCellValue());

            Row firstRow = sheet.getRow(8);
            assertEquals("Evaluación académica año 2026", firstRow.getCell(1).getStringCellValue());
            assertEquals("2026-1", firstRow.getCell(4).getStringCellValue());
            assertEquals(CellType.NUMERIC, firstRow.getCell(5).getCellType());
            assertTrue(firstRow.getCell(5).getNumericCellValue() > 0);
            String docsCell = firstRow.getCell(6).getStringCellValue();
            assertTrue(docsCell.contains("2 archivos"));
            assertTrue(docsCell.contains("constancia_evaluación.pdf"));
            assertTrue(docsCell.contains("evidencia_ñ.jpg"));

            Row secondRow = sheet.getRow(9);
            assertEquals("Revisión de plan de estudios", secondRow.getCell(1).getStringCellValue());
            assertEquals("Sin archivos", secondRow.getCell(6).getStringCellValue());

            Row totalRow = sheet.getRow(10);
            assertEquals("Puntaje de referencia", totalRow.getCell(0).getStringCellValue());
            Cell formulaCell = totalRow.getCell(5);
            assertEquals(CellType.FORMULA, formulaCell.getCellType());
            assertEquals("SUM(F9:F10)", formulaCell.getCellFormula());
        }
    }

    @Test
    void exportAnnualReportXlsxWithNoDeliveredEvidencesWritesEmptyNotice() throws Exception {
        Path outputFile = tempDir.resolve("reporte_vacio.xlsx");
        Path savedFile = reporteService.exportAnnualReportXlsx(2024, outputFile);

        assertTrue(Files.isRegularFile(savedFile));
        try (InputStream inputStream = Files.newInputStream(savedFile);
             XSSFWorkbook workbook = new XSSFWorkbook(inputStream)) {
            Sheet sheet = workbook.getSheetAt(0);
            assertEquals("Reporte Anual 2024", sheet.getSheetName());
            String notice = sheet.getRow(8).getCell(0).getStringCellValue();
            assertTrue(notice.contains("No hay evidencias"));
            assertNull(sheet.getRow(9));
        }
    }

    @Test
    void exportPeriodSummaryXlsxFiltersBySelectedPeriod() throws Exception {
        PlanAcademico activePlan = createPlan(2026, "2026-1", true);
        createEvidence(activePlan, "Actividad semestre 1", "2026-1", ESTATUS_ENTREGADO, List.of());
        createEvidence(activePlan, "Actividad semestre 2", "2026-2", ESTATUS_ENTREGADO, List.of());

        Path outputFile = tempDir.resolve("concentrado_2026-1.xlsx");
        reporteService.exportPeriodSummaryXlsx("2026-1", outputFile);

        try (InputStream inputStream = Files.newInputStream(outputFile);
             XSSFWorkbook workbook = new XSSFWorkbook(inputStream)) {
            Sheet sheet = workbook.getSheetAt(0);
            assertEquals("Concentrado 2026-1", sheet.getSheetName());
            assertEquals("Actividad semestre 1", sheet.getRow(8).getCell(1).getStringCellValue());
            assertEquals("Puntaje de referencia", sheet.getRow(9).getCell(0).getStringCellValue());
        }
    }

    @Test
    void listAvailableYearsIncludesActivePlanYearsAndCurrentYearSortedDescending() throws Exception {
        PlanAcademico plan2024 = createPlan(2024, "2024-1", true);
        createEvidence(plan2024, "Registro antiguo", "2024-1", ESTATUS_PENDIENTE, List.of());

        List<Integer> years = reporteService.listAvailableYears();
        int currentYear = Year.now().getValue();
        assertTrue(years.contains(currentYear));
        assertTrue(years.contains(2024));
        assertTrue(years.get(0) >= years.get(years.size() - 1));
    }

    @Test
    void formatDocumentsPreviewFormatsCountsAndUniqueExtensions() {
        assertEquals("Sin archivos", ReporteService.formatDocumentsPreview(List.of()));

        Documento pdfDoc = new Documento();
        pdfDoc.setNombreOriginal("Acta.PDF");
        assertEquals("1 archivo (.pdf)", ReporteService.formatDocumentsPreview(List.of(pdfDoc)));

        Documento secondPdf = new Documento();
        secondPdf.setNombreOriginal("Constancia.pdf");
        Documento jpgDoc = new Documento();
        jpgDoc.setNombreOriginal("Foto.jpg");
        assertEquals(
                "3 archivos (.pdf, .jpg)",
                ReporteService.formatDocumentsPreview(List.of(pdfDoc, secondPdf, jpgDoc))
        );
    }

    private PlanAcademico createPlan(int year, String period, boolean activate) throws Exception {
        planSequence++;
        PlanAcademico plan = planService.createPlan("Plan Reportes " + planSequence, year, period);
        if (activate) {
            planService.activatePlan(plan.getIdPlanAcademico());
        }
        return plan;
    }

    private Evidencia createEvidence(
            PlanAcademico plan,
            String title,
            String period,
            int statusId,
            List<File> attachments) throws Exception {
        Evidencia evidence = new Evidencia();
        evidence.setIdPlanAcademico(plan.getIdPlanAcademico());
        evidence.setTitulo(title);
        evidence.setPeriodo(period);
        evidence.setIdTipoEvidencia(TIPO_DISENO_PLANES);
        evidence.setIdOpcion(OPCION_COORDINADOR);
        Evidencia created = planService.addRecord(evidence);

        Evidencia stored = evidenciaService.findById(created.getIdEvidencia()).orElseThrow();
        stored.setIdEstatus(statusId);
        stored.setIdAcreditacion(ACREDITACION_ACEPTADO);
        evidenciaService.updateTracking(stored, attachments, List.of());
        return evidenciaService.findById(created.getIdEvidencia()).orElseThrow();
    }

    private File createSampleFile(String fileName) throws Exception {
        Path filePath = tempDir.resolve("inputs").resolve(fileName);
        Files.createDirectories(filePath.getParent());
        Files.writeString(filePath, "contenido de prueba", StandardCharsets.UTF_8);
        return filePath.toFile();
    }
}
