package mx.unison.assistant.service;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Year;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import mx.unison.assistant.data.EvidenciaDAO;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;

/**
 * Coordina la consulta de evidencias entregadas y la exportación de reportes anuales y por periodo.
 */
public class ReporteService {

    private static final String XLSX_EXTENSION = ".xlsx";

    private final EvidenciaDAO evidenciaDAO;
    private final XlsxExporter xlsxExporter;

    public ReporteService(EvidenciaDAO evidenciaDAO) {
        this(evidenciaDAO, new XlsxExporter());
    }

    public ReporteService(EvidenciaDAO evidenciaDAO, XlsxExporter xlsxExporter) {
        this.evidenciaDAO = evidenciaDAO;
        this.xlsxExporter = xlsxExporter;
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
        List<Evidencia> deliveredEvidences = getAnnualReport(year);
        xlsxExporter.writeAnnualReport(year, deliveredEvidences, normalizedFile);
        return normalizedFile;
    }

    /**
     * Exporta el concentrado de evidencias de un periodo en formato Excel (.xlsx).
     */
    public Path exportPeriodSummaryXlsx(String period, Path outputFile) throws SQLException, IOException {
        Path normalizedFile = normalizeXlsxPath(outputFile);
        List<Evidencia> deliveredEvidences = getPeriodSummary(period);
        xlsxExporter.writePeriodSummary(period.trim(), deliveredEvidences, normalizedFile);
        return normalizedFile;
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
        if (outputFile == null) {
            throw new IllegalArgumentException("Selecciona un archivo de destino para exportar a Excel.");
        }
        String fileName = outputFile.getFileName().toString();
        if (fileName.toLowerCase(Locale.ROOT).endsWith(XLSX_EXTENSION)) {
            return outputFile;
        }
        return outputFile.resolveSibling(fileName + XLSX_EXTENSION);
    }
}
