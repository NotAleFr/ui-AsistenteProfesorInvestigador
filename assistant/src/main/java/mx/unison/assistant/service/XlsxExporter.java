package mx.unison.assistant.service;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Genera archivos Excel (.xlsx) para el reporte anual Anexo 5 y el concentrado por periodo.
 */
public class XlsxExporter {

    private static final String ANNUAL_FORMAT_LABEL = "Anexo 5 — Reglamento PEDPD";
    private static final String PERIOD_FORMAT_LABEL = "Concentrado semestral de evidencias";
    private static final String EMPTY_REPORT_MESSAGE = "No hay evidencias en estatus Entregado para este periodo.";

    private static final String[] TABLE_COLUMNS = {
        "Categoría",
        "Título",
        "Tipo de actividad",
        "Criterio",
        "Periodo",
        "Puntaje",
        "Documentos"
    };

    private static final int SCORE_COLUMN_INDEX = 5;
    private static final int HEADER_ROW_INDEX = 7;
    private static final int FIRST_DATA_ROW_INDEX = HEADER_ROW_INDEX + 1;
    private static final int[] MIN_COLUMN_CHARS = { 20, 28, 28, 24, 12, 12, 26 };
    private static final int[] MAX_COLUMN_CHARS = { 30, 44, 42, 36, 14, 14, 48 };

    private record ReportSpec(String sheetName, String subtitle, String formatLabel) {}

    public void writeAnnualReport(int year, List<Evidencia> deliveredEvidences, Path outputFile) throws IOException {
        ReportSpec reportSpec = new ReportSpec(
                "Reporte Anual " + year,
                "Informe anual de las actividades académicas para el año escolar " + year,
                ANNUAL_FORMAT_LABEL
        );
        writeWorkbook(reportSpec, deliveredEvidences, outputFile);
    }

    public void writePeriodSummary(String period, List<Evidencia> deliveredEvidences, Path outputFile)
            throws IOException {
        ReportSpec reportSpec = new ReportSpec(
                "Concentrado " + sanitizeSheetSegment(period),
                "Concentrado de evidencias entregadas para el periodo " + period,
                PERIOD_FORMAT_LABEL
        );
        writeWorkbook(reportSpec, deliveredEvidences, outputFile);
    }

    private void writeWorkbook(ReportSpec reportSpec, List<Evidencia> deliveredEvidences, Path outputFile)
            throws IOException {
        if (outputFile == null) {
            throw new IllegalArgumentException("La ruta de salida del archivo Excel es obligatoria.");
        }
        List<Evidencia> rows = deliveredEvidences != null ? deliveredEvidences : List.of();

        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet(reportSpec.sheetName());
            SheetStyles styles = new SheetStyles(workbook);

            writeDocumentHeader(sheet, styles, reportSpec);
            writeTableHeader(sheet, styles);
            writeEvidenceRows(sheet, styles, rows);
            applyColumnWidths(sheet, rows);
            sheet.createFreezePane(0, FIRST_DATA_ROW_INDEX);

            saveWorkbook(workbook, outputFile);
        }
    }

    private void writeDocumentHeader(Sheet sheet, SheetStyles styles, ReportSpec reportSpec) {
        int lastColumnIndex = TABLE_COLUMNS.length - 1;

        writeMergedBannerRow(sheet, 0, 22, ReportHeader.INSTITUTION_LINE, styles.institution, lastColumnIndex);
        writeMergedBannerRow(sheet, 1, 18, ReportHeader.FACULTY_LINE, styles.metaValue, lastColumnIndex);
        writeMergedBannerRow(sheet, 2, 20, reportSpec.subtitle(), styles.subtitle, lastColumnIndex);

        writeMetadataRow(sheet, styles, 4, "Académico:", ReportHeader.ACADEMIC_NAME, "Formato:", reportSpec.formatLabel());
        writeMetadataRow(sheet, styles, 5, "Categoría:", ReportHeader.ACADEMIC_CATEGORY, null, null);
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

    private void writeMetadataRow(
            Sheet sheet,
            SheetStyles styles,
            int rowIndex,
            String leftLabel,
            String leftValue,
            String rightLabel,
            String rightValue) {
        Row row = sheet.createRow(rowIndex);
        row.setHeightInPoints(18);

        writeTextCell(row, 0, leftLabel, styles.metaLabel);
        writeTextCell(row, 1, leftValue, styles.metaValue);
        sheet.addMergedRegion(new CellRangeAddress(rowIndex, rowIndex, 1, 2));

        // La fila de Categoría no lleva dato a la derecha
        if (rightLabel == null) {
            return;
        }
        writeTextCell(row, 3, rightLabel, styles.metaLabel);
        writeTextCell(row, 4, rightValue, styles.metaValue);
        sheet.addMergedRegion(new CellRangeAddress(rowIndex, rowIndex, 4, TABLE_COLUMNS.length - 1));
    }

    private void writeTableHeader(Sheet sheet, SheetStyles styles) {
        Row headerRow = sheet.createRow(HEADER_ROW_INDEX);
        headerRow.setHeightInPoints(24);
        for (int col = 0; col < TABLE_COLUMNS.length; col++) {
            writeTextCell(headerRow, col, TABLE_COLUMNS[col], styles.tableHeader);
        }
    }

    private void writeEvidenceRows(Sheet sheet, SheetStyles styles, List<Evidencia> deliveredEvidences) {
        if (deliveredEvidences.isEmpty()) {
            writeEmptyNoticeRow(sheet, styles);
            return;
        }

        int currentRowIndex = FIRST_DATA_ROW_INDEX;
        for (Evidencia evidence : deliveredEvidences) {
            Row row = sheet.createRow(currentRowIndex++);
            writeTextCell(row, 0, safeText(evidence.getNombreCategoria()), styles.bodyText);
            writeTextCell(row, 1, safeText(evidence.getTitulo()), styles.bodyText);
            writeTextCell(row, 2, safeText(evidence.getNombreTipoEvidencia()), styles.bodyText);
            writeTextCell(row, 3, safeCriterionText(evidence.getNombreOpcion()), styles.bodyText);
            writeTextCell(row, 4, safeText(evidence.getPeriodo()), styles.bodyText);

            Cell scoreCell = row.createCell(SCORE_COLUMN_INDEX);
            scoreCell.setCellValue(evidence.getPuntajeOpcion());
            scoreCell.setCellStyle(styles.score);

            writeTextCell(row, 6, formatDocumentsForExcel(evidence.getDocumentos()), styles.bodyText);
        }

        writeTotalRow(sheet, styles, currentRowIndex, FIRST_DATA_ROW_INDEX, currentRowIndex - 1);
    }

    private void writeEmptyNoticeRow(Sheet sheet, SheetStyles styles) {
        Row emptyRow = sheet.createRow(FIRST_DATA_ROW_INDEX);
        emptyRow.setHeightInPoints(22);
        for (int col = 0; col < TABLE_COLUMNS.length; col++) {
            Cell cell = emptyRow.createCell(col);
            cell.setCellStyle(styles.bodyText);
        }
        emptyRow.getCell(0).setCellValue(EMPTY_REPORT_MESSAGE);
        sheet.addMergedRegion(new CellRangeAddress(
                FIRST_DATA_ROW_INDEX, FIRST_DATA_ROW_INDEX, 0, TABLE_COLUMNS.length - 1));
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
        sheet.addMergedRegion(new CellRangeAddress(totalRowIndex, totalRowIndex, 0, 4));

        int excelFirstRow = firstDataRowIndex + 1;
        int excelLastRow = lastDataRowIndex + 1;
        Cell totalScoreCell = totalRow.getCell(SCORE_COLUMN_INDEX);
        totalScoreCell.setCellFormula("SUM(F" + excelFirstRow + ":F" + excelLastRow + ")");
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
            updateMaxWidth(maxObservedChars, 6, formatDocumentsForExcel(evidence.getDocumentos()));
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

    private static String sanitizeSheetSegment(String text) {
        if (text == null || text.isBlank()) {
            return "Periodo";
        }
        String cleaned = text.trim().replaceAll("[\\\\/?*\\[\\]:]", "-");
        return cleaned.length() > 18 ? cleaned.substring(0, 18) : cleaned;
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
