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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import mx.unison.assistant.data.EvidenciaDAO;
import mx.unison.assistant.model.ArchivosConcentrado;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;

/**
 * Coordina la consulta de evidencias entregadas y la exportación de reportes anuales y por periodo.
 */
public class ReporteService {

    private static final String XLSX_EXTENSION = ".xlsx";
    private static final String PDF_EXTENSION = ".pdf";
    private static final String ZIP_SUFFIX = "_adjuntos.zip";
    private static final String TEMP_FILE_PREFIX = "reporte-";
    private static final String BACKUP_FILE_PREFIX = "respaldo-";
    private static final String TEMP_FILE_SUFFIX = ".tmp";

    private final EvidenciaDAO evidenciaDAO;
    private final DocumentoService documentoService;
    private final XlsxExporter xlsxExporter = new XlsxExporter();
    private final PdfExporter pdfExporter = new PdfExporter();
    private final ZipExporter zipExporter = new ZipExporter();

    public ReporteService(EvidenciaDAO evidenciaDAO, DocumentoService documentoService) {
        this.evidenciaDAO = evidenciaDAO;
        this.documentoService = documentoService;
    }

    /**
     * Devuelve las evidencias entregadas de planes activos para el año indicado (RF-17).
     */
    public List<Evidencia> getAnnualReport(int year) throws SQLException {
        return evidenciaDAO.findDeliveredByAnio(year);
    }

    /**
     * Devuelve las evidencias entregadas de planes activos para el periodo indicado (RF-16).
     */
    public List<Evidencia> getPeriodSummary(String period) throws SQLException {
        if (period == null || period.isBlank()) {
            throw new IllegalArgumentException("Selecciona un periodo válido para generar el concentrado.");
        }
        return evidenciaDAO.findDeliveredByPeriodo(period.trim());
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
        xlsxExporter.writeAnnualReport(year, deliveredEvidences, normalizedFile);
        return normalizedFile;
    }

    /**
     * Exporta el concentrado de evidencias de un periodo en formato Excel (.xlsx).
     */
    public Path exportPeriodSummaryXlsx(String period, Path outputFile) throws SQLException, IOException {
        Path normalizedFile = normalizeXlsxPath(outputFile);
        checkDestinationCanBeUsed(normalizedFile);
        List<Evidencia> deliveredEvidences = getPeriodSummary(period);
        xlsxExporter.writePeriodSummary(period.trim(), deliveredEvidences, normalizedFile);
        return normalizedFile;
    }

    // Exporta el concentrado anual (RF-18): el PDF elegido y, junto a él, el ZIP con los adjuntos.
    public ArchivosConcentrado exportAnnualReport(int year, Path chosenPdfFile) throws SQLException, IOException {
        Path pdfFile = normalizePdfPath(chosenPdfFile).toAbsolutePath().normalize();
        checkDestinationCanBeUsed(pdfFile);
        checkDestinationCanBeUsed(zipPathFor(pdfFile));
        List<Evidencia> deliveredEvidences = getAnnualReport(year);
        return exportConcentrado(PdfExporter.annualReportTexts(year), deliveredEvidences, pdfFile);
    }

    // Exporta el concentrado de un periodo (RF-16), igual que el anual pero solo con ese periodo.
    public ArchivosConcentrado exportPeriodSummary(String period, Path chosenPdfFile) throws SQLException, IOException {
        Path pdfFile = normalizePdfPath(chosenPdfFile).toAbsolutePath().normalize();
        checkDestinationCanBeUsed(pdfFile);
        checkDestinationCanBeUsed(zipPathFor(pdfFile));
        List<Evidencia> deliveredEvidences = getPeriodSummary(period);
        return exportConcentrado(PdfExporter.periodSummaryTexts(period.trim()), deliveredEvidences, pdfFile);
    }

    // Escribe el PDF y el ZIP primero como temporales; si algo falla, los archivos que ya existían no cambian.
    private ArchivosConcentrado exportConcentrado(
            PdfExporter.ReportTexts texts, List<Evidencia> deliveredEvidences, Path pdfFile) throws IOException {
        Path zipFile = zipPathFor(pdfFile);
        Map<String, Path> zipEntries = collectAttachments(deliveredEvidences);
        // Antes de crear carpetas o temporales, para no dejar nada en disco si el texto no se puede dibujar
        pdfExporter.checkReportCanBeDrawn(deliveredEvidences);

        Path destinationFolder = pdfFile.getParent();
        Files.createDirectories(destinationFolder);
        Path tempPdfFile = createTempFileNextTo(pdfFile);
        Path tempZipFile = null;
        try {
            tempZipFile = createTempFileNextTo(zipFile);
            pdfExporter.writeReport(texts, deliveredEvidences, tempPdfFile);
            zipExporter.writeZip(zipEntries, tempZipFile);
            publishBothFiles(tempPdfFile, pdfFile, tempZipFile, zipFile);
        } finally {
            Files.deleteIfExists(tempPdfFile);
            if (tempZipFile != null) {
                Files.deleteIfExists(tempZipFile);
            }
        }
        return new ArchivosConcentrado(pdfFile, zipFile);
    }

    // Para reporte.pdf regresa reporte_adjuntos.zip en la misma carpeta
    public static Path zipPathFor(Path pdfFile) {
        Path normalizedPdfFile = normalizePdfPath(pdfFile);
        String pdfFileName = normalizedPdfFile.getFileName().toString();
        String baseName = pdfFileName.substring(0, pdfFileName.length() - PDF_EXTENSION.length());
        return normalizedPdfFile.resolveSibling(baseName + ZIP_SUFFIX);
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

    // Arma las entradas del ZIP: Categoría/Id - Título/archivo. Falla si falta algún adjunto (CU-08).
    private Map<String, Path> collectAttachments(List<Evidencia> deliveredEvidences) throws IOException {
        Map<String, Path> zipEntries = new LinkedHashMap<>();
        Set<String> usedEntryNames = new HashSet<>();
        for (Evidencia evidence : deliveredEvidences) {
            String evidenceFolder = ZipExporter.cleanFolderName(evidence.getNombreCategoria()) + "/"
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
    private void publishBothFiles(Path tempPdfFile, Path pdfFile, Path tempZipFile, Path zipFile) throws IOException {
        Path pdfBackup = moveExistingToBackup(pdfFile);
        try {
            Files.move(tempPdfFile, pdfFile);
        } catch (IOException | RuntimeException e) {
            restoreBackup(pdfBackup, pdfFile, e);
            throw e;
        }

        Path zipBackup;
        try {
            zipBackup = moveExistingToBackup(zipFile);
        } catch (IOException | RuntimeException e) {
            undoPublishedFile(pdfFile, pdfBackup, e);
            throw e;
        }
        try {
            Files.move(tempZipFile, zipFile);
        } catch (IOException | RuntimeException e) {
            restoreBackup(zipBackup, zipFile, e);
            undoPublishedFile(pdfFile, pdfBackup, e);
            throw e;
        }

        deleteBackup(pdfBackup);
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
