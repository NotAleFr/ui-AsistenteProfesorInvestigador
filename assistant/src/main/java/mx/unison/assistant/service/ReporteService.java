package mx.unison.assistant.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.time.Year;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import mx.unison.assistant.data.EvidenciaDAO;
import mx.unison.assistant.data.PlanAcademicoDAO;
import mx.unison.assistant.data.UsuarioDAO;
import mx.unison.assistant.model.ArchivosConcentrado;
import mx.unison.assistant.model.ConcentradoOptions;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.Periodo;
import mx.unison.assistant.model.PlanAcademico;

/**
 * Coordina la consulta y exportación de evidencias para reportes y concentrados.
 */
public class ReporteService {

    private static final String XLSX_EXTENSION = ".xlsx";
    private static final String PDF_EXTENSION = ".pdf";
    private static final String ZIP_SUFFIX = "_adjuntos.zip";
    private static final String TEMP_FILE_PREFIX = "reporte-";
    private static final String BACKUP_FILE_PREFIX = "respaldo-";
    private static final String TEMP_FILE_SUFFIX = ".tmp";

    private final EvidenciaDAO evidenciaDAO;
    private final PlanAcademicoDAO planAcademicoDAO;
    private final DocumentoService documentoService;
    private final AuthService auth;
    private final XlsxExporter xlsxExporter = new XlsxExporter();
    private final PdfExporter pdfExporter = new PdfExporter();
    private final ZipExporter zipExporter = new ZipExporter();

    public ReporteService(EvidenciaDAO evidenciaDAO, PlanAcademicoDAO planAcademicoDAO,
            DocumentoService documentoService) {
        this(evidenciaDAO, planAcademicoDAO, documentoService, new AuthService(new UsuarioDAO()));
    }

    public ReporteService(EvidenciaDAO evidenciaDAO, PlanAcademicoDAO planAcademicoDAO,
            DocumentoService documentoService, AuthService auth) {
        this.auth = auth;
        this.evidenciaDAO = evidenciaDAO;
        this.planAcademicoDAO = planAcademicoDAO;
        this.documentoService = documentoService;
    }

    /**
     * Devuelve las evidencias entregadas de planes activos para el año indicado (RF-17).
     */
    public List<Evidencia> getAnnualReport(int year) throws SQLException {
        return getAnnualReport(year, Set.of("Entregado"));
    }

    public List<Evidencia> getAnnualReport(int year, Set<String> statuses) throws SQLException {
        validateStatuses(statuses);
        return evidenciaDAO.findByYearAndStatuses(year, statuses);
    }

    /**
     * Devuelve los años disponibles en planes activos (más el año actual), del más reciente al más antiguo.
     */
    public List<Integer> listAvailableYears() throws SQLException {
        Set<Integer> uniqueYears = new LinkedHashSet<>();
        uniqueYears.add(Year.now().getValue());
        for (Evidencia evidence : evidenciaDAO.findActive()) {
            if (evidence.getAnio() > 0) {
                uniqueYears.add(evidence.getAnio());
            }
        }
        List<Integer> sortedYears = new ArrayList<>(uniqueYears);
        sortedYears.sort(Collections.reverseOrder());
        return sortedYears;
    }

    /**
     * Exporta el reporte anual Anexo 5 en formato Excel (.xlsx).
     */
    public Path exportAnnualReportXlsx(int year, Path outputFile) throws SQLException, IOException {
        Path normalizedFile = normalizeXlsxPath(outputFile);
        checkDestinationCanBeUsed(normalizedFile);
        List<Evidencia> deliveredEvidences = getAnnualReport(year);
        xlsxExporter.writeAnnualReport(year, auth.getAcademicName(), deliveredEvidences, normalizedFile);
        return normalizedFile;
    }

    // Exporta el concentrado anual (RF-18): el PDF elegido y, junto a él, el ZIP con los adjuntos.
    public ArchivosConcentrado exportAnnualReport(int year, Path chosenPdfFile) throws SQLException, IOException {
        Path pdfFile = normalizePdfPath(chosenPdfFile).toAbsolutePath().normalize();
        checkDestinationCanBeUsed(pdfFile);
        checkDestinationCanBeUsed(zipPathFor(pdfFile));
        List<Evidencia> deliveredEvidences = getAnnualReport(year);
        return exportConcentrado(PdfExporter.annualReportTexts(year, auth.getAcademicName()), deliveredEvidences, pdfFile);
    }

    public ArchivosConcentrado exportAnnualReport(int year, Set<String> statuses, Path chosenPdfFile)
            throws SQLException, IOException {
        return exportAnnualByStatus(year, statuses, chosenPdfFile, false);
    }

    public ArchivosConcentrado exportAnnualReportXlsx(int year, Set<String> statuses, Path chosenXlsxFile)
            throws SQLException, IOException {
        return exportAnnualByStatus(year, statuses, chosenXlsxFile, true);
    }

    private ArchivosConcentrado exportAnnualByStatus(int year, Set<String> statuses, Path chosenFile, boolean excel)
            throws SQLException, IOException {
        List<Evidencia> evidences = getAnnualReport(year, statuses);
        String subtitle = "Concentrado anual de evidencias del año " + year;
        StatusSummaryWriter writer = excel
                ? (title, name, groups, rows, output) -> xlsxExporter.writeAnnualReport(year, name, groups, rows, output)
                : pdfExporter::writeStatusSummary;
        return exportByStatus(chosenFile, excel, true, statuses, evidences, subtitle, writer);
    }

    public ArchivosConcentrado exportPeriodSummary(ConcentradoOptions options, Path chosenPdfFile)
            throws SQLException, IOException {
        return exportPeriodSummary(options, chosenPdfFile, false, pdfExporter::writeStatusSummary);
    }

    public ArchivosConcentrado exportPeriodSummaryXlsx(ConcentradoOptions options, Path chosenXlsxFile)
            throws SQLException, IOException {
        return exportPeriodSummary(options, chosenXlsxFile, true, xlsxExporter::writeStatusSummary);
    }

    private ArchivosConcentrado exportPeriodSummary(
            ConcentradoOptions options, Path chosenFile, boolean excel, StatusSummaryWriter writer)
            throws SQLException, IOException {
        validateSummaryOptions(options);
        List<Evidencia> evidences = evidenciaDAO.findByPlanAndStatuses(
                options.period(), options.planId(), options.statuses());
        return exportByStatus(chosenFile, excel, options.includeAttachmentsZip(), options.statuses(), evidences,
                summarySubtitle(options, evidences), writer);
    }

    private ArchivosConcentrado exportByStatus(Path chosenFile, boolean excel, boolean includeAttachmentsZip,
            Set<String> statuses, List<Evidencia> evidences, String subtitle, StatusSummaryWriter writer)
            throws SQLException, IOException {
        ArchivosConcentrado destinations = resolveExportPaths(chosenFile, excel, includeAttachmentsZip);
        Path documentFile = destinations.getArchivoPrincipal();
        Path zipFile = destinations.getArchivoZip();
        checkDestinationCanBeUsed(documentFile);
        if (zipFile != null) {
            checkDestinationCanBeUsed(zipFile);
        }

        Map<String, List<Evidencia>> rowsByStatus = new LinkedHashMap<>();
        for (String status : ConcentradoOptions.STATUS_ORDER) {
            if (statuses.contains(status)) {
                rowsByStatus.put(status, new ArrayList<>());
            }
        }
        for (Evidencia evidence : evidences) {
            rowsByStatus.get(evidence.getNombreEstatus()).add(evidence);
        }

        if (!excel) {
            pdfExporter.checkReportCanBeDrawn(evidences, subtitle);
        }
        Map<String, Path> zipEntries = zipFile == null ? Map.of() : collectSummaryAttachments(evidences);
        String academicName = auth.getAcademicName();
        return writeExport(documentFile, zipFile, zipEntries,
                tempFile -> writer.write(subtitle, academicName, rowsByStatus, evidences, tempFile));
    }

    public ArchivosConcentrado resolveExportPaths(Path chosenFile, boolean excel, boolean includeAttachmentsZip) {
        Path documentFile = (excel ? normalizeXlsxPath(chosenFile) : normalizePdfPath(chosenFile))
                .toAbsolutePath().normalize();
        return new ArchivosConcentrado(documentFile, includeAttachmentsZip ? zipPathFor(documentFile) : null);
    }

    private static void validateSummaryOptions(ConcentradoOptions options) {
        if (options == null) {
            throw new IllegalArgumentException("Elige las opciones del concentrado.");
        }
        validateStatuses(options.statuses());
        if ((options.period() == null && options.planId() == null)
                || (options.period() != null && !Periodo.isValid(options.period()))
                || (options.planId() != null && options.planId() <= 0)) {
            throw new IllegalArgumentException("Selecciona un plan o semestre válido.");
        }
    }

    private static void validateStatuses(Set<String> statuses) {
        if (statuses == null || statuses.isEmpty() || !ConcentradoOptions.STATUS_ORDER.containsAll(statuses)) {
            throw new IllegalArgumentException("Selecciona al menos un estatus válido.");
        }
    }

    public String suggestedSummaryFileName(String scopeName, boolean excel) {
        return "concentrado_" + ZipExporter.cleanFolderName(scopeName) + (excel ? XLSX_EXTENSION : PDF_EXTENSION);
    }

    private String summarySubtitle(ConcentradoOptions options, List<Evidencia> evidences) throws SQLException {
        if (options.planId() == null) {
            return "Concentrado de evidencias del semestre " + options.period();
        }
        String planName = evidences.isEmpty()
                ? planAcademicoDAO.findById(options.planId()).map(PlanAcademico::getNombrePlan)
                        .orElseThrow(() -> new IllegalArgumentException("El plan seleccionado ya no existe."))
                : evidences.getFirst().getNombrePlan();
        String periodLabel = options.period() == null ? "" : " · Semestre " + options.period();
        return "Concentrado de evidencias · " + planName + periodLabel;
    }

    private ArchivosConcentrado exportConcentrado(
            PdfExporter.ReportTexts texts, List<Evidencia> deliveredEvidences, Path pdfFile) throws IOException {
        Map<String, Path> zipEntries = collectAttachments(deliveredEvidences,
                evidence -> ZipExporter.cleanFolderName(evidence.getNombreCategoria()));
        pdfExporter.checkReportCanBeDrawn(deliveredEvidences);
        return writeExport(pdfFile, zipPathFor(pdfFile), zipEntries,
                tempFile -> pdfExporter.writeReport(texts, deliveredEvidences, tempFile));
    }

    private ArchivosConcentrado writeExport(
            Path documentFile, Path zipFile, Map<String, Path> zipEntries, DocumentWriter writer) throws IOException {
        Files.createDirectories(documentFile.getParent());
        Path tempDocumentFile = createTempFileNextTo(documentFile);
        Path tempZipFile = null;
        try {
            writer.write(tempDocumentFile);
            if (zipFile == null) {
                checkIsNotFolder(documentFile);
                Files.move(tempDocumentFile, documentFile, StandardCopyOption.REPLACE_EXISTING);
            } else {
                tempZipFile = createTempFileNextTo(zipFile);
                zipExporter.writeZip(zipEntries, tempZipFile);
                publishBothFiles(tempDocumentFile, documentFile, tempZipFile, zipFile);
            }
        } finally {
            Files.deleteIfExists(tempDocumentFile);
            if (tempZipFile != null) {
                Files.deleteIfExists(tempZipFile);
            }
        }
        return new ArchivosConcentrado(documentFile, zipFile);
    }

    @FunctionalInterface
    private interface DocumentWriter {
        void write(Path outputFile) throws IOException;
    }

    @FunctionalInterface
    private interface StatusSummaryWriter {
        void write(String subtitle, String academicName, Map<String, List<Evidencia>> rowsByStatus,
                List<Evidencia> rows, Path outputFile)
                throws IOException;
    }

    public static Path zipPathFor(Path documentFile) {
        Path normalizedFile = documentFile != null && documentFile.getFileName() != null
                && documentFile.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(XLSX_EXTENSION)
                ? documentFile : normalizePdfPath(documentFile);
        String fileName = normalizedFile.getFileName().toString();
        String baseName = fileName.substring(0, fileName.lastIndexOf('.'));
        return normalizedFile.resolveSibling(baseName + ZIP_SUFFIX);
    }

    public static Path normalizePdfPath(Path outputFile) {
        if (outputFile == null || outputFile.getFileName() == null) {
            throw new IllegalArgumentException("Selecciona un archivo de destino para exportar el reporte en PDF.");
        }
        String fileName = outputFile.getFileName().toString();
        if (fileName.toLowerCase(Locale.ROOT).endsWith(PDF_EXTENSION)) {
            return outputFile;
        }
        return outputFile.resolveSibling(fileName + PDF_EXTENSION);
    }

    // El reporte no puede caer dentro de los adjuntos (los sobrescribiría) ni encima de una carpeta
    private void checkDestinationCanBeUsed(Path outputFile) throws IOException {
        if (documentoService.isInsideAttachmentsDir(outputFile)) {
            throw new IllegalArgumentException(
                    "Elige una carpeta fuera de la carpeta de adjuntos de la aplicación para guardar el reporte.");
        }
        checkIsNotFolder(outputFile);
    }

    private static void checkIsNotFolder(Path outputFile) {
        if (Files.isDirectory(outputFile, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("Ya existe una carpeta llamada \""
                    + outputFile.getFileName() + "\". Elige otro nombre para el reporte.");
        }
    }

    private Map<String, Path> collectSummaryAttachments(List<Evidencia> evidences) throws IOException {
        Map<Integer, String> foldersByPlanId = new HashMap<>();
        Set<String> usedFolderNames = new HashSet<>();
        return collectAttachments(evidences, evidence -> {
            String planFolder = foldersByPlanId.computeIfAbsent(evidence.getIdPlanAcademico(),
                    planId -> ZipExporter.uniqueFolderName(evidence.getNombrePlan(), usedFolderNames));
            return planFolder + "/" + ZipExporter.cleanFolderName(evidence.getNombreEstatus());
        });
    }

    private Map<String, Path> collectAttachments(List<Evidencia> evidences, Function<Evidencia, String> folderPrefix)
            throws IOException {
        Map<String, Path> zipEntries = new LinkedHashMap<>();
        Set<String> usedEntryNames = new HashSet<>();
        for (Evidencia evidence : evidences) {
            if (evidence.getDocumentos().isEmpty()) {
                continue;
            }
            String evidenceFolder = folderPrefix.apply(evidence) + "/"
                    + ZipExporter.cleanFolderName(evidence.getIdEvidencia() + " - " + evidence.getTitulo());
            for (Documento document : evidence.getDocumentos()) {
                Path attachmentFile = findAttachmentFile(evidence, document);
                String fileName = ZipExporter.cleanFileName(document.getNombreOriginal());
                String entryName = ZipExporter.uniqueEntryName(evidenceFolder, fileName, usedEntryNames);
                zipEntries.put(entryName, attachmentFile);
            }
        }
        return zipEntries;
    }

    private Path findAttachmentFile(Evidencia evidence, Documento document) throws IOException {
        String missingFileMessage = "No se encontró el archivo adjunto \"" + document.getNombreOriginal()
                + "\" de la evidencia \"" + evidence.getTitulo() + "\". Revisa que siga en la carpeta de adjuntos.";
        String storedPath = document.getRutaAlmacenamiento();
        if (storedPath == null || storedPath.isBlank()) {
            throw new IOException(missingFileMessage);
        }
        Path attachmentFile;
        try {
            attachmentFile = documentoService.resolveFile(document);
        } catch (InvalidPathException e) {
            throw new IOException(missingFileMessage, e);
        }
        if (!Files.isRegularFile(attachmentFile) || !Files.isReadable(attachmentFile)) {
            throw new IOException(missingFileMessage);
        }
        return attachmentFile;
    }

    // Prefijo corto para que un nombre de reporte largo no alargue de más el nombre del temporal
    private static Path createTempFileNextTo(Path finalFile) throws IOException {
        return Files.createTempFile(finalFile.getParent(), TEMP_FILE_PREFIX, TEMP_FILE_SUFFIX);
    }

    // Mueve los temporales a su lugar. Si el segundo falla, regresa el primero como estaba.
    // Los movimientos no reemplazan: si otro programa crea el archivo a medio camino, se cancela.
    private void publishBothFiles(Path tempDocumentFile, Path documentFile, Path tempZipFile, Path zipFile)
            throws IOException {
        Path documentBackup = moveExistingToBackup(documentFile);
        try {
            Files.move(tempDocumentFile, documentFile);
        } catch (IOException | RuntimeException e) {
            restoreBackup(documentBackup, documentFile, e);
            throw e;
        }

        Path zipBackup;
        try {
            zipBackup = moveExistingToBackup(zipFile);
        } catch (IOException | RuntimeException e) {
            undoPublishedFile(documentFile, documentBackup, e);
            throw e;
        }
        try {
            Files.move(tempZipFile, zipFile);
        } catch (IOException | RuntimeException e) {
            restoreBackup(zipBackup, zipFile, e);
            undoPublishedFile(documentFile, documentBackup, e);
            throw e;
        }

        deleteBackup(documentBackup);
        deleteBackup(zipBackup);
    }

    // NOFOLLOW_LINKS: si la ruta es un enlace (aunque esté roto) se respalda el enlace mismo
    private static Path moveExistingToBackup(Path file) throws IOException {
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        // Se revisa otra vez: la carpeta pudo aparecer mientras se generaba el reporte
        checkIsNotFolder(file);
        Path backupFile = Files.createTempFile(file.getParent(), BACKUP_FILE_PREFIX, TEMP_FILE_SUFFIX);
        try {
            Files.move(file, backupFile, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // No se pudo respaldar: se borra el temporal vacío para no dejarlo en la carpeta
            try {
                Files.deleteIfExists(backupFile);
            } catch (IOException cleanupError) {
                e.addSuppressed(cleanupError);
            }
            throw e;
        }
        return backupFile;
    }

    private static void undoPublishedFile(Path publishedFile, Path backupFile, Exception originalError) {
        try {
            Files.deleteIfExists(publishedFile);
        } catch (IOException cleanupError) {
            originalError.addSuppressed(cleanupError);
        }
        restoreBackup(backupFile, publishedFile, originalError);
    }

    private static void restoreBackup(Path backupFile, Path originalFile, Exception originalError) {
        if (backupFile == null) {
            return;
        }
        try {
            Files.move(backupFile, originalFile, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException restoreError) {
            originalError.addSuppressed(restoreError);
        }
    }

    private static void deleteBackup(Path backupFile) {
        if (backupFile == null) {
            return;
        }
        try {
            Files.deleteIfExists(backupFile);
        } catch (IOException e) {
            // El reporte ya quedó guardado; un respaldo que no se pudo borrar no cambia el resultado
            e.printStackTrace();
        }
    }

    /** Texto usado cuando el tipo de actividad no tiene acreditaciones permitidas (RF-27). */
    public static final String NOT_APPLICABLE_ACCREDITATION = "N/A";

    /**
     * Acreditación que se muestra en reportes: "N/A" si el tipo no usa acreditación (RF-18, RF-27),
     * también para registros guardados antes de configurar las reglas.
     */
    public String accreditationLabel(Evidencia evidence) {
        return accreditationText(evidence);
    }

    static String accreditationText(Evidencia evidence) {
        if (!evidence.isAplicaAcreditacion()) {
            return NOT_APPLICABLE_ACCREDITATION;
        }
        String accreditationName = evidence.getNombreAcreditacion();
        if (accreditationName == null || accreditationName.isBlank()) {
            return "Sin acreditación";
        }
        return accreditationName;
    }

    /**
     * Resume los archivos adjuntos para la vista previa tabular (por ejemplo, "2 archivos (.pdf, .jpg)").
     */
    public static String formatDocumentsPreview(List<Documento> documents) {
        if (documents == null || documents.isEmpty()) {
            return "Sin archivos";
        }
        Set<String> extensions = new LinkedHashSet<>();
        for (Documento document : documents) {
            String ext = extractExtension(document.getNombreOriginal());
            if (!ext.isEmpty()) {
                extensions.add(ext);
            }
        }
        String countLabel = documents.size() == 1 ? "1 archivo" : documents.size() + " archivos";
        if (extensions.isEmpty()) {
            return countLabel;
        }
        return countLabel + " (" + String.join(", ", extensions) + ")";
    }

    private static String extractExtension(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "";
        }
        String trimmed = fileName.trim();
        int dotIndex = trimmed.lastIndexOf('.');
        if (dotIndex < 0 || dotIndex == trimmed.length() - 1) {
            return "";
        }
        return trimmed.substring(dotIndex).toLowerCase(Locale.ROOT);
    }

    public static Path normalizeXlsxPath(Path outputFile) {
        if (outputFile == null || outputFile.getFileName() == null) {
            throw new IllegalArgumentException("Selecciona un archivo de destino para exportar a Excel.");
        }
        String fileName = outputFile.getFileName().toString();
        if (fileName.toLowerCase(Locale.ROOT).endsWith(XLSX_EXTENSION)) {
            return outputFile;
        }
        return outputFile.resolveSibling(fileName + XLSX_EXTENSION);
    }
}
