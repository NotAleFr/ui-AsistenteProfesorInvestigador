package mx.unison.assistant.service;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Year;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import mx.unison.assistant.data.AlertaDAO;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.data.DocumentoDAO;
import mx.unison.assistant.data.EvidenciaDAO;
import mx.unison.assistant.data.PlanAcademicoDAO;
import mx.unison.assistant.model.ArchivosConcentrado;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.PlanAcademico;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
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
    private DocumentoService documentoService;
    private ReporteService reporteService;
    private int planSequence;

    @BeforeEach
    void setUp() {
        DatabaseConnection.setDbFilePath(tempDir.resolve("test_reportes.db").toString());

        documentoService = new DocumentoService(
                new DocumentoDAO(), tempDir.resolve("archivos_adjuntos").toString());
        EvidenciaDAO evidenciaDAO = new EvidenciaDAO();
        AlertaService alertaService = new AlertaService(evidenciaDAO, new AlertaDAO());
        planService = new PlanService(new PlanAcademicoDAO(), evidenciaDAO, documentoService, alertaService);
        evidenciaService = new EvidenciaService(evidenciaDAO, documentoService, alertaService);
        reporteService = new ReporteService(evidenciaDAO, documentoService);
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
            assertNull(sheet.getPaneInformation());
            assertNull(sheet.getRow(5));

            Row headerRow = sheet.getRow(6);
            assertEquals("Categoría", headerRow.getCell(0).getStringCellValue());
            assertEquals("Título", headerRow.getCell(1).getStringCellValue());
            assertEquals("Criterio", headerRow.getCell(3).getStringCellValue());
            assertEquals("Puntaje", headerRow.getCell(5).getStringCellValue());
            assertEquals("Documentos", headerRow.getCell(6).getStringCellValue());

            Row firstRow = sheet.getRow(7);
            assertEquals("Evaluación académica año 2026", firstRow.getCell(1).getStringCellValue());
            assertEquals("2026-1", firstRow.getCell(4).getStringCellValue());
            assertEquals(CellType.NUMERIC, firstRow.getCell(5).getCellType());
            assertTrue(firstRow.getCell(5).getNumericCellValue() > 0);
            String docsCell = firstRow.getCell(6).getStringCellValue();
            assertTrue(docsCell.contains("2 archivos"));
            assertTrue(docsCell.contains("constancia_evaluación.pdf"));
            assertTrue(docsCell.contains("evidencia_ñ.jpg"));

            Row secondRow = sheet.getRow(8);
            assertEquals("Revisión de plan de estudios", secondRow.getCell(1).getStringCellValue());
            assertEquals("Sin archivos", secondRow.getCell(6).getStringCellValue());

            Row totalRow = sheet.getRow(9);
            assertEquals("Puntaje de referencia", totalRow.getCell(0).getStringCellValue());
            Cell formulaCell = totalRow.getCell(5);
            assertEquals(CellType.FORMULA, formulaCell.getCellType());
            assertEquals("SUM(F8:F9)", formulaCell.getCellFormula());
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
            String notice = sheet.getRow(7).getCell(0).getStringCellValue();
            assertTrue(notice.contains("No hay evidencias"));
            assertNull(sheet.getRow(8));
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
            assertEquals("Actividad semestre 1", sheet.getRow(7).getCell(1).getStringCellValue());
            assertEquals("Puntaje de referencia", sheet.getRow(8).getCell(0).getStringCellValue());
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

    @Test
    void exportAnnualReportWritesPdfWithAllFieldsAndZipWithAttachments() throws Exception {
        PlanAcademico activePlan = createPlan(2026, "2026-1", true);
        File actaFile = createSampleFile("acta.pdf", "acta minúsculas");
        File actaUpperFile = createSampleFile("mayusculas/ACTA.pdf", "acta mayúsculas");
        File photoFile = createSampleFile("foto_ñ.jpg", "foto");

        Evidencia firstSemester = createDetailedEvidence(
                activePlan,
                "Evaluación ñ α Ж",
                "Descripción con acentos\ny un salto de línea",
                "2026-1",
                "2026-02-01",
                "2026-06-30",
                List.of(actaFile, actaUpperFile)
        );
        Evidencia secondSemester = createDetailedEvidence(
                activePlan, "Revisión de plan", null, "2026-2", null, null, List.of(photoFile));

        Path chosenFile = tempDir.resolve("salida").resolve("reporte_anual_2026");
        ArchivosConcentrado savedFiles = reporteService.exportAnnualReport(2026, chosenFile);

        assertEquals("reporte_anual_2026.pdf", savedFiles.getArchivoPdf().getFileName().toString());
        assertEquals("reporte_anual_2026_adjuntos.zip", savedFiles.getArchivoZip().getFileName().toString());

        String pdfText = readPdfText(savedFiles.getArchivoPdf());
        assertTrue(pdfText.contains("UNIVERSIDAD DE SONORA"));
        assertTrue(pdfText.contains("Concentrado anual de evidencias entregadas del año 2026"));
        assertTrue(pdfText.contains("Evaluación ñ α Ж"));
        assertTrue(pdfText.contains("Descripción con acentos"));
        assertTrue(pdfText.contains("Sin descripción"));
        assertTrue(pdfText.contains("01/02/2026"));
        assertTrue(pdfText.contains("30/06/2026"));
        assertTrue(pdfText.contains("2026-1"));
        assertTrue(pdfText.contains("2026-2"));
        assertTrue(pdfText.contains(firstSemester.getNombreAcreditacion()));
        assertTrue(pdfText.contains("foto_ñ.jpg"));
        assertTrue(pdfText.contains("Puntaje de referencia"));
        // Sin estatus ni fecha de modificación (glosario del SRS)
        assertFalse(pdfText.contains(firstSemester.getNombreEstatus()));
        if (firstSemester.getFechaModificacion() != null) {
            assertFalse(pdfText.contains(firstSemester.getFechaModificacion()));
        }

        String firstFolder = firstSemester.getNombreCategoria() + "/" + firstSemester.getIdEvidencia() + " - Evaluación ñ α Ж";
        String secondFolder = secondSemester.getNombreCategoria() + "/" + secondSemester.getIdEvidencia() + " - Revisión de plan";
        try (ZipFile zipFile = new ZipFile(savedFiles.getArchivoZip().toFile(), StandardCharsets.UTF_8)) {
            List<String> entryNames = listEntryNames(zipFile);
            assertEquals(3, entryNames.size());
            assertTrue(entryNames.contains(firstFolder + "/acta.pdf"));
            // Mismo nombre sin importar mayúsculas: el número va antes de la extensión
            assertTrue(entryNames.contains(firstFolder + "/ACTA (2).pdf"));
            assertTrue(entryNames.contains(secondFolder + "/foto_ñ.jpg"));
            assertEquals("acta minúsculas", readZipEntry(zipFile, firstFolder + "/acta.pdf"));
            assertEquals("acta mayúsculas", readZipEntry(zipFile, firstFolder + "/ACTA (2).pdf"));
        }
        assertNoTempFilesLeft(savedFiles.getArchivoPdf().getParent());
    }

    @Test
    void exportPeriodSummaryWritesOnlyTheSelectedPeriodToPdfAndZip() throws Exception {
        PlanAcademico firstSemesterPlan = createPlan(2026, "2026-1", true);
        PlanAcademico secondSemesterPlan = createPlan(2026, "2026-2", true);
        createEvidence(firstSemesterPlan, "Del primer semestre", "2026-1", ESTATUS_ENTREGADO,
                List.of(createSampleFile("primero.pdf")));
        createEvidence(secondSemesterPlan, "Del segundo semestre", "2026-2", ESTATUS_ENTREGADO,
                List.of(createSampleFile("segundo.pdf")));

        ArchivosConcentrado savedFiles = reporteService.exportPeriodSummary("2026-1", tempDir.resolve("concentrado"));

        assertEquals("concentrado.pdf", savedFiles.getArchivoPdf().getFileName().toString());
        assertEquals("concentrado_adjuntos.zip", savedFiles.getArchivoZip().getFileName().toString());
        String pdfText = readPdfText(savedFiles.getArchivoPdf());
        assertTrue(pdfText.contains("periodo 2026-1"));
        assertTrue(pdfText.contains("Del primer semestre"));
        assertFalse(pdfText.contains("Del segundo semestre"));
        try (ZipFile zipFile = new ZipFile(savedFiles.getArchivoZip().toFile())) {
            List<String> entryNames = listEntryNames(zipFile);
            assertEquals(1, entryNames.size());
            assertTrue(entryNames.get(0).endsWith("/primero.pdf"));
        }
    }

    @Test
    void exportAnnualReportWithNoDeliveredEvidencesWritesNoticeAndEmptyZip() throws Exception {
        ArchivosConcentrado savedFiles = reporteService.exportAnnualReport(2024, tempDir.resolve("vacio.PDF"));

        assertEquals("vacio.PDF", savedFiles.getArchivoPdf().getFileName().toString());
        assertEquals("vacio_adjuntos.zip", savedFiles.getArchivoZip().getFileName().toString());
        assertTrue(readPdfText(savedFiles.getArchivoPdf()).contains("No hay evidencias en estatus Entregado"));
        try (ZipFile zipFile = new ZipFile(savedFiles.getArchivoZip().toFile())) {
            assertEquals(0, zipFile.size());
        }
    }

    @Test
    void exportAnnualReportWithMissingAttachmentFailsAndKeepsExistingFiles() throws Exception {
        PlanAcademico activePlan = createPlan(2026, "2026-1", true);
        Evidencia evidence = createEvidence(
                activePlan, "Con adjunto borrado", "2026-1", ESTATUS_ENTREGADO, List.of(createSampleFile("constancia.pdf")));
        Files.delete(documentoService.resolveFile(evidence.getDocumentos().get(0)));

        Path outputFolder = tempDir.resolve("existentes");
        Files.createDirectories(outputFolder);
        Path pdfFile = outputFolder.resolve("reporte.pdf");
        Path zipFile = outputFolder.resolve("reporte_adjuntos.zip");
        Files.writeString(pdfFile, "pdf anterior", StandardCharsets.UTF_8);
        Files.writeString(zipFile, "zip anterior", StandardCharsets.UTF_8);

        IOException error = assertThrows(IOException.class, () -> reporteService.exportAnnualReport(2026, pdfFile));
        assertTrue(error.getMessage().contains("constancia.pdf"));
        assertTrue(error.getMessage().contains("Con adjunto borrado"));
        assertEquals("pdf anterior", Files.readString(pdfFile, StandardCharsets.UTF_8));
        assertEquals("zip anterior", Files.readString(zipFile, StandardCharsets.UTF_8));
        assertNoTempFilesLeft(outputFolder);
    }

    @Test
    void exportAnnualReportFailsWhenTextHasCharactersThePdfCannotDraw() throws Exception {
        PlanAcademico activePlan = createPlan(2026, "2026-1", true);
        createEvidence(activePlan, "Título con 漢", "2026-1", ESTATUS_ENTREGADO, List.of());

        Path outputFolder = tempDir.resolve("sin_glifos");
        IOException error = assertThrows(
                IOException.class, () -> reporteService.exportAnnualReport(2026, outputFolder.resolve("reporte.pdf")));
        assertTrue(error.getMessage().contains("漢"));
        assertTrue(error.getMessage().contains("Título"));
        // La revisión corre antes de crear la carpeta de destino
        assertFalse(Files.exists(outputFolder));
    }

    @Test
    void exportAnnualReportTurnsLineAndControlSeparatorsIntoSpacesOrLineBreaks() throws Exception {
        PlanAcademico activePlan = createPlan(2026, "2026-1", true);
        createDetailedEvidence(
                activePlan, "Separadores", "Alfa Beta Gamma\u000BDelta", "2026-1", "", "", List.of());

        ArchivosConcentrado savedFiles = reporteService.exportAnnualReport(2026, tempDir.resolve("separadores.pdf"));

        String pdfText = readPdfText(savedFiles.getArchivoPdf());
        assertFalse(pdfText.contains("AlfaBeta"));
        assertFalse(pdfText.contains("GammaDelta"));
        assertTrue(pdfText.contains("Gamma Delta"));
    }

    @Test
    void exportAnnualReportRejectsFolderWithTheReportNameAndLeavesItUntouched() throws Exception {
        Path zipNamedFolder = tempDir.resolve("reporte_adjuntos.zip");
        Files.createDirectories(zipNamedFolder);
        Files.writeString(zipNamedFolder.resolve("nota.txt"), "no tocar", StandardCharsets.UTF_8);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> reporteService.exportAnnualReport(2026, tempDir.resolve("reporte.pdf")));
        assertTrue(error.getMessage().contains("reporte_adjuntos.zip"));
        assertEquals("no tocar", Files.readString(zipNamedFolder.resolve("nota.txt"), StandardCharsets.UTF_8));
        assertFalse(Files.exists(tempDir.resolve("reporte.pdf")));
    }

    @Test
    void exportAnnualReportRejectsDestinationInsideAttachmentsFolder() {
        Path insideAttachments = tempDir.resolve("archivos_adjuntos").resolve("carpeta_nueva").resolve("reporte.pdf");
        assertThrows(IllegalArgumentException.class, () -> reporteService.exportAnnualReport(2026, insideAttachments));
        assertFalse(Files.exists(insideAttachments.getParent()));
    }

    @Test
    void exportAnnualReportXlsxRejectsAttachmentPathAndKeepsTheAttachment() throws Exception {
        PlanAcademico activePlan = createPlan(2026, "2026-1", true);
        Evidencia evidence = createEvidence(
                activePlan, "Con Excel adjunto", "2026-1", ESTATUS_ENTREGADO, List.of(createSampleFile("original.xlsx")));
        Path attachmentFile = documentoService.resolveFile(evidence.getDocumentos().get(0));

        assertThrows(
                IllegalArgumentException.class, () -> reporteService.exportAnnualReportXlsx(2026, attachmentFile));
        assertEquals("contenido de prueba", Files.readString(attachmentFile, StandardCharsets.UTF_8));
    }

    @Test
    void exportAnnualReportRejectsLinkInsideAttachmentsThatPointsOutside() throws Exception {
        Path attachmentsFolder = tempDir.resolve("archivos_adjuntos");
        Files.createDirectories(attachmentsFolder);
        Path outsideTarget = tempDir.resolve("fuera.pdf");
        Path linkInsideAttachments = attachmentsFolder.resolve("reporte.pdf");
        try {
            Files.createSymbolicLink(linkInsideAttachments, outsideTarget);
        } catch (IOException | UnsupportedOperationException e) {
            Assumptions.abort("Este sistema no permite crear enlaces simbólicos: " + e.getMessage());
        }
        assertThrows(IllegalArgumentException.class, () -> reporteService.exportAnnualReport(2026, linkInsideAttachments));
    }

    @Test
    void normalizePdfPathAndZipPathForUseTheSameBaseName() {
        assertEquals("reporte.pdf", ReporteService.normalizePdfPath(Path.of("reporte")).getFileName().toString());
        assertEquals("REPORTE.PDF", ReporteService.normalizePdfPath(Path.of("REPORTE.PDF")).getFileName().toString());
        assertEquals("REPORTE_adjuntos.zip", ReporteService.zipPathFor(Path.of("REPORTE.PDF")).getFileName().toString());
        assertEquals("anual_adjuntos.zip", ReporteService.zipPathFor(Path.of("anual")).getFileName().toString());
    }

    @Test
    void exportAnnualReportWithManyEvidencesFinishesWithinTenSeconds() throws Exception {
        PlanAcademico activePlan = createPlan(2026, "2026-1", true);
        for (int i = 1; i <= 100; i++) {
            List<File> attachments = List.of(
                    createSampleFile("lote/" + i + "_constancia.pdf"),
                    createSampleFile("lote/" + i + "_foto.jpg"));
            createEvidence(activePlan, "Evidencia número " + i, "2026-1", ESTATUS_ENTREGADO, attachments);
        }

        long startTime = System.nanoTime();
        ArchivosConcentrado savedFiles = reporteService.exportAnnualReport(2026, tempDir.resolve("grande.pdf"));
        long elapsedMillis = (System.nanoTime() - startTime) / 1_000_000;

        // RNF-PERF-02: cada archivo en 10 segundos o menos
        assertTrue(elapsedMillis < 10_000, "La exportación tardó " + elapsedMillis + " ms");
        try (ZipFile zipFile = new ZipFile(savedFiles.getArchivoZip().toFile())) {
            assertEquals(200, zipFile.size());
        }
        assertTrue(readPdfText(savedFiles.getArchivoPdf()).contains("Evidencia número 100"));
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

    private Evidencia createDetailedEvidence(
            PlanAcademico plan,
            String title,
            String description,
            String period,
            String startDate,
            String endDate,
            List<File> attachments) throws Exception {
        Evidencia created = createEvidence(plan, title, period, ESTATUS_ENTREGADO, List.of());
        created.setDescripcion(description);
        created.setFechaInicio(startDate);
        created.setFechaFinalizacion(endDate);
        evidenciaService.updateTracking(created, attachments, List.of());
        return evidenciaService.findById(created.getIdEvidencia()).orElseThrow();
    }

    private File createSampleFile(String fileName) throws Exception {
        return createSampleFile(fileName, "contenido de prueba");
    }

    private File createSampleFile(String fileName, String content) throws Exception {
        Path filePath = tempDir.resolve("inputs").resolve(fileName);
        Files.createDirectories(filePath.getParent());
        Files.writeString(filePath, content, StandardCharsets.UTF_8);
        return filePath.toFile();
    }

    private static String readPdfText(Path pdfFile) throws Exception {
        // Con bytes: si se abre por ruta, Windows deja el archivo bloqueado
        PdfReader reader = new PdfReader(Files.readAllBytes(pdfFile));
        try {
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            StringBuilder allText = new StringBuilder();
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                allText.append(extractor.getTextFromPage(page)).append("\n");
            }
            return allText.toString();
        } finally {
            reader.close();
        }
    }

    private static List<String> listEntryNames(ZipFile zipFile) {
        List<String> entryNames = new ArrayList<>();
        Enumeration<? extends ZipEntry> entries = zipFile.entries();
        while (entries.hasMoreElements()) {
            entryNames.add(entries.nextElement().getName());
        }
        return entryNames;
    }

    private static String readZipEntry(ZipFile zipFile, String entryName) throws Exception {
        try (InputStream entryStream = zipFile.getInputStream(zipFile.getEntry(entryName))) {
            return new String(entryStream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void assertNoTempFilesLeft(Path folder) throws Exception {
        if (!Files.isDirectory(folder)) {
            return;
        }
        try (var files = Files.list(folder)) {
            for (Path file : files.toList()) {
                assertFalse(file.getFileName().toString().endsWith(".tmp"), "Quedó un temporal: " + file);
            }
        }
    }
}
