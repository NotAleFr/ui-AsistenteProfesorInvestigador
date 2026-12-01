package mx.unison.assistant.service;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Genera archivos Excel (.xlsx) para el reporte anual Anexo 5 y el concentrado por periodo.
 */
public class XlsxExporter {

    private static final String EMPTY_REPORT_MESSAGE = "No hay evidencias en estatus Entregado para este periodo.";

    private static final String[] TABLE_COLUMNS = {
        "Categoría",
        "Título",
        "Tipo de actividad",
        "Criterio",
        "Periodo",
        "Acreditación",
        "Puntaje",
        "Documentos"
    };

    private static final int ACCREDITATION_COLUMN_INDEX = 5;
    private static final int SCORE_COLUMN_INDEX = 6;
    private static final int DOCUMENTS_COLUMN_INDEX = 7;
    private static final int HEADER_ROW_INDEX = 6;
    private static final int[] MIN_COLUMN_CHARS = { 20, 28, 28, 24, 12, 16, 12, 26 };
    private static final int[] MAX_COLUMN_CHARS = { 30, 44, 42, 36, 14, 18, 14, 48 };

    private record ReportSpec(String sheetName, String subtitle, String academicName) {}

    void writeAnnualReport(int year, String academicName, List<Evidencia> deliveredEvidences, Path outputFile)
            throws IOException {
        writeAnnualReport(year, academicName, Map.of(), deliveredEvidences, outputFile);
    }

    void writeAnnualReport(int year, String academicName, Map<String, List<Evidencia>> rowsByStatus,
            List<Evidencia> evidences, Path outputFile) throws IOException {
        ReportSpec reportSpec = new ReportSpec(
                "Reporte Anual " + year,
                "Informe anual de las actividades académicas para el año escolar " + year,
                academicName
        );
        writeWorkbook(reportSpec, evidences, rowsByStatus, outputFile);
    }

    void writeStatusSummary(String subtitle, String academicName, Map<String, List<Evidencia>> rowsByStatus,
            List<Evidencia> rows, Path outputFile) throws IOException {
        writeWorkbook(new ReportSpec("Concentrado", subtitle, academicName), rows, rowsByStatus, outputFile);
    }

    private void writeWorkbook(ReportSpec reportSpec, List<Evidencia> evidences,
            Map<String, List<Evidencia>> rowsByStatus, Path outputFile)
            throws IOException {
        if (outputFile == null) {
            throw new IllegalArgumentException("La ruta de salida del archivo Excel es obligatoria.");
        }
        List<Evidencia> rows = evidences != null ? evidences : List.of();

        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet(reportSpec.sheetName());
            SheetStyles styles = new SheetStyles(workbook);

            writeDocumentHeader(sheet, styles, reportSpec);
            if (rowsByStatus.isEmpty()) {
                writeTableHeader(sheet, styles, HEADER_ROW_INDEX);
                int firstDataRowIndex = HEADER_ROW_INDEX + 1;
                int totalRowIndex = writeEvidenceRows(sheet, styles, rows, firstDataRowIndex, EMPTY_REPORT_MESSAGE);
                if (!rows.isEmpty()) {
                    writeTotalRow(sheet, styles, totalRowIndex, firstDataRowIndex, totalRowIndex - 1);
                }
            } else {
                writeStatusTables(sheet, styles, rowsByStatus);
            }
            applyColumnWidths(sheet, rows);

            saveWorkbook(workbook, outputFile);
        }
    }

    private void writeStatusTables(Sheet sheet, SheetStyles styles, Map<String, List<Evidencia>> rowsByStatus) {
        int headingRowIndex = HEADER_ROW_INDEX;
        for (Map.Entry<String, List<Evidencia>> section : rowsByStatus.entrySet()) {
            List<Evidencia> rows = section.getValue();
            String heading = section.getKey() + " (" + rows.size() + ")";
            writeMergedBannerRow(sheet, headingRowIndex, 20, heading, styles.subtitle, TABLE_COLUMNS.length - 1);
            writeTableHeader(sheet, styles, headingRowIndex + 1);
            int firstDataRowIndex = headingRowIndex + 2;
            int totalRowIndex = writeEvidenceRows(sheet, styles, rows, firstDataRowIndex,
                    "No hay evidencias en este estatus.");
            writeTotalRow(sheet, styles, totalRowIndex, firstDataRowIndex, firstDataRowIndex + rows.size() - 1);
            headingRowIndex = totalRowIndex + 2;
        }
    }

    private void writeDocumentHeader(Sheet sheet, SheetStyles styles, ReportSpec reportSpec) {
        int lastColumnIndex = TABLE_COLUMNS.length - 1;

        writeMergedBannerRow(sheet, 0, 22, ReportHeader.INSTITUTION_LINE, styles.institution, lastColumnIndex);
        writeMergedBannerRow(sheet, 1, 18, ReportHeader.FACULTY_LINE, styles.metaValue, lastColumnIndex);
        writeMergedBannerRow(sheet, 2, 20, reportSpec.subtitle(), styles.subtitle, lastColumnIndex);

        Row academicRow = sheet.createRow(4);
        academicRow.setHeightInPoints(18);
        writeTextCell(academicRow, 0, "Académico:", styles.metaLabel);
        writeTextCell(academicRow, 1, reportSpec.academicName(), styles.metaValue);
        sheet.addMergedRegion(new CellRangeAddress(4, 4, 1, lastColumnIndex));
    }

    private void writeMergedBannerRow(
            Sheet sheet,
            int rowIndex,
            float heightPoints,
            String text,
            CellStyle style,
            int lastColumnIndex) {
        Row row = sheet.createRow(rowIndex);
        row.setHeightInPoints(heightPoints);
        Cell cell = row.createCell(0);
        cell.setCellValue(text);
        cell.setCellStyle(style);
        sheet.addMergedRegion(new CellRangeAddress(rowIndex, rowIndex, 0, lastColumnIndex));
    }

    private void writeTableHeader(Sheet sheet, SheetStyles styles, int headerRowIndex) {
        Row headerRow = sheet.createRow(headerRowIndex);
        headerRow.setHeightInPoints(24);
        for (int col = 0; col < TABLE_COLUMNS.length; col++) {
            writeTextCell(headerRow, col, TABLE_COLUMNS[col], styles.tableHeader);
        }
    }

    private int writeEvidenceRows(Sheet sheet, SheetStyles styles, List<Evidencia> evidences,
            int firstDataRowIndex, String emptyMessage) {
        if (evidences.isEmpty()) {
            writeEmptyNoticeRow(sheet, styles, firstDataRowIndex, emptyMessage);
            return firstDataRowIndex + 1;
        }

        int currentRowIndex = firstDataRowIndex;
        for (Evidencia evidence : evidences) {
            Row row = sheet.createRow(currentRowIndex++);
            writeTextCell(row, 0, safeText(evidence.getNombreCategoria()), styles.bodyText);
            writeTextCell(row, 1, safeText(evidence.getTitulo()), styles.bodyText);
            writeTextCell(row, 2, safeText(evidence.getNombreTipoEvidencia()), styles.bodyText);
            writeTextCell(row, 3, safeCriterionText(evidence.getNombreOpcion()), styles.bodyText);
            writeTextCell(row, 4, safeText(evidence.getPeriodo()), styles.bodyText);
            writeTextCell(row, ACCREDITATION_COLUMN_INDEX,
                    ReporteService.accreditationText(evidence), styles.bodyText);

            Cell scoreCell = row.createCell(SCORE_COLUMN_INDEX);
            scoreCell.setCellValue(evidence.getPuntajeOpcion());
            scoreCell.setCellStyle(styles.score);

            writeTextCell(row, DOCUMENTS_COLUMN_INDEX,
                    formatDocumentsForExcel(evidence.getDocumentos()), styles.bodyText);
        }

        return currentRowIndex;
    }

    private void writeEmptyNoticeRow(Sheet sheet, SheetStyles styles, int rowIndex, String emptyMessage) {
        Row emptyRow = sheet.createRow(rowIndex);
        emptyRow.setHeightInPoints(22);
        for (int col = 0; col < TABLE_COLUMNS.length; col++) {
            Cell cell = emptyRow.createCell(col);
            cell.setCellStyle(styles.bodyText);
        }
        emptyRow.getCell(0).setCellValue(emptyMessage);
        sheet.addMergedRegion(new CellRangeAddress(rowIndex, rowIndex, 0, TABLE_COLUMNS.length - 1));
    }

    private void writeTotalRow(
            Sheet sheet,
            SheetStyles styles,
            int totalRowIndex,
            int firstDataRowIndex,
            int lastDataRowIndex) {
        Row totalRow = sheet.createRow(totalRowIndex);
        totalRow.setHeightInPoints(22);

        for (int col = 0; col < TABLE_COLUMNS.length; col++) {
            Cell cell = totalRow.createCell(col);
            cell.setCellStyle(styles.totalLabel);
        }

        totalRow.getCell(0).setCellValue("Puntaje de referencia");
        sheet.addMergedRegion(new CellRangeAddress(totalRowIndex, totalRowIndex, 0, SCORE_COLUMN_INDEX - 1));

        int excelFirstRow = firstDataRowIndex + 1;
        int excelLastRow = lastDataRowIndex + 1;
        Cell totalScoreCell = totalRow.getCell(SCORE_COLUMN_INDEX);
        if (lastDataRowIndex < firstDataRowIndex) {
            totalScoreCell.setCellValue(0);
        } else {
            String scoreColumn = CellReference.convertNumToColString(SCORE_COLUMN_INDEX);
            totalScoreCell.setCellFormula("SUM(" + scoreColumn + excelFirstRow + ":" + scoreColumn + excelLastRow + ")");
        }
        totalScoreCell.setCellStyle(styles.totalScore);
    }

    private void writeTextCell(Row row, int columnIndex, String value, CellStyle style) {
        Cell cell = row.createCell(columnIndex);
        cell.setCellValue(value);
        cell.setCellStyle(style);
    }

    private void applyColumnWidths(Sheet sheet, List<Evidencia> deliveredEvidences) {
        int[] maxObservedChars = new int[TABLE_COLUMNS.length];
        for (int col = 0; col < TABLE_COLUMNS.length; col++) {
            maxObservedChars[col] = Math.max(MIN_COLUMN_CHARS[col], TABLE_COLUMNS[col].length() + 4);
        }

        for (Evidencia evidence : deliveredEvidences) {
            updateMaxWidth(maxObservedChars, 0, safeText(evidence.getNombreCategoria()));
            updateMaxWidth(maxObservedChars, 1, safeText(evidence.getTitulo()));
            updateMaxWidth(maxObservedChars, 2, safeText(evidence.getNombreTipoEvidencia()));
            updateMaxWidth(maxObservedChars, 3, safeCriterionText(evidence.getNombreOpcion()));
            updateMaxWidth(maxObservedChars, 4, safeText(evidence.getPeriodo()));
            updateMaxWidth(maxObservedChars, ACCREDITATION_COLUMN_INDEX, ReporteService.accreditationText(evidence));
            updateMaxWidth(maxObservedChars, DOCUMENTS_COLUMN_INDEX, formatDocumentsForExcel(evidence.getDocumentos()));
        }

        for (int col = 0; col < TABLE_COLUMNS.length; col++) {
            int clampedChars = Math.min(MAX_COLUMN_CHARS[col], maxObservedChars[col]);
            sheet.setColumnWidth(col, clampedChars * 256);
        }
    }

    private void updateMaxWidth(int[] widths, int columnIndex, String text) {
        int candidateChars = text.length() + 3;
        if (candidateChars > widths[columnIndex]) {
            widths[columnIndex] = candidateChars;
        }
    }

    private void saveWorkbook(Workbook workbook, Path outputFile) throws IOException {
        Path absoluteOutput = outputFile.toAbsolutePath().normalize();
        Path parentDirectory = absoluteOutput.getParent();
        if (parentDirectory != null) {
            Files.createDirectories(parentDirectory);
        }
        // Temporal + reemplazo: si el destino es un enlace simbólico, se reemplaza el enlace y no su destino
        Path tempFile = Files.createTempFile(parentDirectory, "reporte-xlsx-", ".tmp");
        try {
            try (OutputStream outputStream = Files.newOutputStream(tempFile)) {
                workbook.write(outputStream);
            }
            Files.move(tempFile, absoluteOutput, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    private static String safeText(String value) {
        return value != null ? value.trim() : "";
    }

    private static String safeCriterionText(String optionName) {
        if (optionName == null || optionName.isBlank()) {
            return "Sin criterio";
        }
        return optionName.trim();
    }

    static String formatDocumentsForExcel(List<Documento> documents) {
        if (documents == null || documents.isEmpty()) {
            return "Sin archivos";
        }
        List<String> fileNames = new ArrayList<>();
        for (Documento document : documents) {
            String originalName = document.getNombreOriginal();
            if (originalName != null && !originalName.isBlank()) {
                fileNames.add(originalName.trim());
            }
        }
        String countLabel = documents.size() == 1 ? "1 archivo" : documents.size() + " archivos";
        if (fileNames.isEmpty()) {
            return countLabel;
        }
        return countLabel + ": " + String.join(", ", fileNames);
    }

    private static final class SheetStyles {
        final CellStyle institution;
        final CellStyle subtitle;
        final CellStyle metaLabel;
        final CellStyle metaValue;
        final CellStyle tableHeader;
        final CellStyle bodyText;
        final CellStyle score;
        final CellStyle totalLabel;
        final CellStyle totalScore;

        SheetStyles(Workbook workbook) {
            DataFormat dataFormat = workbook.createDataFormat();
            short scoreFormat = dataFormat.getFormat("0.##");

            Font institutionFont = createFont(workbook, 12, true, IndexedColors.BLACK.getIndex());
            Font subtitleFont = createFont(workbook, 11, true, IndexedColors.DARK_BLUE.getIndex());
            Font boldFont = createFont(workbook, 10, true, IndexedColors.BLACK.getIndex());
            Font regularFont = createFont(workbook, 10, false, IndexedColors.BLACK.getIndex());

            institution = workbook.createCellStyle();
            institution.setFont(institutionFont);

            subtitle = workbook.createCellStyle();
            subtitle.setFont(subtitleFont);

            metaLabel = workbook.createCellStyle();
            metaLabel.setFont(boldFont);

            metaValue = workbook.createCellStyle();
            metaValue.setFont(regularFont);

            tableHeader = createHeaderStyle(workbook, boldFont, HorizontalAlignment.LEFT);

            bodyText = workbook.createCellStyle();
            bodyText.setFont(regularFont);
            bodyText.setAlignment(HorizontalAlignment.LEFT);
            bodyText.setVerticalAlignment(VerticalAlignment.TOP);
            bodyText.setWrapText(true);
            applyThinBorders(bodyText);

            score = workbook.createCellStyle();
            score.setFont(regularFont);
            score.setAlignment(HorizontalAlignment.RIGHT);
            score.setVerticalAlignment(VerticalAlignment.TOP);
            score.setDataFormat(scoreFormat);
            applyThinBorders(score);

            totalLabel = createHeaderStyle(workbook, boldFont, HorizontalAlignment.RIGHT);

            totalScore = createHeaderStyle(workbook, boldFont, HorizontalAlignment.RIGHT);
            totalScore.setDataFormat(scoreFormat);
        }

        private static CellStyle createHeaderStyle(
                Workbook workbook, Font font, HorizontalAlignment alignment) {
            CellStyle style = workbook.createCellStyle();
            style.setFont(font);
            style.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            style.setAlignment(alignment);
            style.setVerticalAlignment(VerticalAlignment.CENTER);
            style.setWrapText(true);
            applyThinBorders(style);
            return style;
        }

        private static Font createFont(Workbook workbook, int sizePoints, boolean bold, short colorIndex) {
            Font font = workbook.createFont();
            font.setFontName("Calibri");
            font.setFontHeightInPoints((short) sizePoints);
            font.setBold(bold);
            font.setColor(colorIndex);
            return font;
        }

        private static void applyThinBorders(CellStyle style) {
            style.setBorderTop(BorderStyle.THIN);
            style.setBorderBottom(BorderStyle.THIN);
            style.setBorderLeft(BorderStyle.THIN);
            style.setBorderRight(BorderStyle.THIN);
            style.setTopBorderColor(IndexedColors.GREY_50_PERCENT.getIndex());
            style.setBottomBorderColor(IndexedColors.GREY_50_PERCENT.getIndex());
            style.setLeftBorderColor(IndexedColors.GREY_50_PERCENT.getIndex());
            style.setRightBorderColor(IndexedColors.GREY_50_PERCENT.getIndex());
        }
    }
}
