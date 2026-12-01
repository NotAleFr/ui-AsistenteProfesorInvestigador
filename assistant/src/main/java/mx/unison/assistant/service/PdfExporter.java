package mx.unison.assistant.service;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.HeaderFooter;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import java.awt.Color;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.Fechas;

class PdfExporter {

    // Inter viene en flatlaf-fonts-inter; se incrusta para mostrar acentos, ñ y otros alfabetos
    private static final String FONT_FOLDER = "/com/formdev/flatlaf/fonts/inter/";
    private static final String REGULAR_FONT_FILE = "Inter-Regular.otf";
    private static final String BOLD_FONT_FILE = "Inter-SemiBold.otf";

    private static final String TOTAL_LABEL = "Puntaje de referencia";
    private static final int MAX_LISTED_TEXT_PROBLEMS = 5;

    private static final String[] TABLE_COLUMNS = {
        "Categoría",
        "Título",
        "Descripción",
        "Tipo de actividad",
        "Criterio",
        "Periodo",
        "Fechas",
        "Acreditación",
        "Puntaje",
        "Documentos"
    };
    private static final float[] COLUMN_WIDTHS = { 9, 13, 15, 12, 11, 6, 10.5f, 8, 5, 12 };
    private static final int SCORE_COLUMN_INDEX = 8;

    private static final float PAGE_MARGIN = 28;
    private static final float CELL_PADDING = 4;
    private static final Color HEADER_BACKGROUND = new Color(230, 230, 230);
    private static final Color BORDER_COLOR = new Color(150, 150, 150);
    private static final Color SUBTITLE_COLOR = new Color(31, 56, 100);

    // Revisión previa: el servicio la llama antes de crear carpetas o temporales
    void checkReportCanBeDrawn(List<Evidencia> deliveredEvidences) throws IOException {
        List<Evidencia> rows = deliveredEvidences != null ? deliveredEvidences : List.of();
        checkAllTextCanBeDrawn(rows, loadFont(REGULAR_FONT_FILE));
    }

    void checkReportCanBeDrawn(List<Evidencia> evidences, String subtitle) throws IOException {
        checkReportCanBeDrawn(evidences);
        checkSubtitleCanBeDrawn(subtitle, loadFont(BOLD_FONT_FILE));
    }

    // Textos del concentrado anual (RF-18)
    static ReportTexts annualReportTexts(int year, String academicName) {
        return new ReportTexts(
                "Concentrado anual de evidencias entregadas del año " + year,
                "No hay evidencias en estatus Entregado para este año.", academicName);
    }

    void writeReport(ReportTexts texts, List<Evidencia> deliveredEvidences, Path outputFile) throws IOException {
        writeReport(texts, deliveredEvidences, Map.of(), outputFile);
    }

    void writeStatusSummary(String subtitle, String academicName, Map<String, List<Evidencia>> rowsByStatus,
            List<Evidencia> rows, Path outputFile) throws IOException {
        writeReport(new ReportTexts(subtitle, "No hay evidencias en este estatus.", academicName),
                rows, rowsByStatus, outputFile);
    }

    private void writeReport(ReportTexts texts, List<Evidencia> evidences,
            Map<String, List<Evidencia>> rowsByStatus, Path outputFile) throws IOException {
        List<Evidencia> rows = evidences != null ? evidences : List.of();
        BaseFont regularFont = loadFont(REGULAR_FONT_FILE);
        BaseFont boldFont = loadFont(BOLD_FONT_FILE);

        // Se revisa antes de escribir: el PDF sale completo o no sale
        checkAllTextCanBeDrawn(rows, regularFont);
        checkSubtitleCanBeDrawn(texts.subtitle, boldFont);

        ReportFonts fonts = new ReportFonts(regularFont, boldFont);
        writeDocument(texts, rows, rowsByStatus, fonts, outputFile);
    }

    private static void checkSubtitleCanBeDrawn(String subtitle, BaseFont boldFont) throws IOException {
        String missingCharacters = findCharactersWithoutGlyph(subtitle, boldFont);
        if (!missingCharacters.isEmpty()) {
            throw new IOException("El encabezado del PDF contiene caracteres no compatibles: " + missingCharacters);
        }
    }

    private void writeDocument(ReportTexts texts, List<Evidencia> rows,
            Map<String, List<Evidencia>> rowsByStatus, ReportFonts fonts, Path outputFile)
            throws IOException {
        Document document = new Document(PageSize.LETTER.rotate(), PAGE_MARGIN, PAGE_MARGIN, PAGE_MARGIN, PAGE_MARGIN);
        try (OutputStream outputStream = Files.newOutputStream(outputFile)) {
            PdfWriter.getInstance(document, outputStream);
            document.setFooter(createPageFooter(fonts));
            document.open();

            writeDocumentHeader(document, texts, fonts);
            if (rowsByStatus.isEmpty()) {
                document.add(createEvidenceTable(rows, texts.emptyMessage, fonts, null));
            } else {
                for (Map.Entry<String, List<Evidencia>> section : rowsByStatus.entrySet()) {
                    List<Evidencia> statusRows = section.getValue();
                    String heading = section.getKey() + " (" + statusRows.size() + ")";
                    document.add(createEvidenceTable(statusRows, texts.emptyMessage, fonts, heading));
                }
            }

            document.close();
        } catch (DocumentException e) {
            throw new IOException("No se pudo generar el PDF: " + e.getMessage(), e);
        }
    }

    private HeaderFooter createPageFooter(ReportFonts fonts) {
        HeaderFooter footer = new HeaderFooter(new Phrase("Página ", fonts.small), true);
        footer.setAlignment(Element.ALIGN_RIGHT);
        footer.setBorder(Rectangle.NO_BORDER);
        return footer;
    }

    private void writeDocumentHeader(Document document, ReportTexts texts, ReportFonts fonts) {
        document.add(new Paragraph(ReportHeader.INSTITUTION_LINE, fonts.institution));
        document.add(new Paragraph(ReportHeader.FACULTY_LINE, fonts.body));

        Paragraph subtitleParagraph = new Paragraph(texts.subtitle, fonts.subtitle);
        subtitleParagraph.setSpacingBefore(8);
        subtitleParagraph.setSpacingAfter(6);
        document.add(subtitleParagraph);

        Paragraph academicParagraph = new Paragraph();
        academicParagraph.add(new Phrase("Académico: ", fonts.bold));
        academicParagraph.add(new Phrase(texts.academicName, fonts.body));
        academicParagraph.setSpacingAfter(10);
        document.add(academicParagraph);
    }

    private PdfPTable createEvidenceTable(List<Evidencia> rows, String emptyMessage, ReportFonts fonts,
            String heading) {
        PdfPTable table = new PdfPTable(COLUMN_WIDTHS);
        table.setWidthPercentage(100);
        // El encabezado de la tabla se repite en cada página
        table.setHeaderRows(heading == null ? 1 : 2);
        // Una fila larga puede continuar en la página siguiente
        table.setSplitLate(false);

        if (heading != null) {
            PdfPCell headingCell = createBorderedCell(heading, fonts.subtitle);
            headingCell.setColspan(TABLE_COLUMNS.length);
            headingCell.setBorder(Rectangle.NO_BORDER);
            table.addCell(headingCell);
            table.setSpacingBefore(10);
        }

        for (String columnName : TABLE_COLUMNS) {
            table.addCell(createHeaderCell(columnName, fonts.bold));
        }

        if (rows.isEmpty()) {
            PdfPCell emptyCell = createBorderedCell(emptyMessage, fonts.body);
            emptyCell.setColspan(TABLE_COLUMNS.length);
            table.addCell(emptyCell);
            if (heading != null) {
                addTotalRow(table, BigDecimal.ZERO, fonts);
            }
            return table;
        }

        BigDecimal totalScore = BigDecimal.ZERO;
        for (Evidencia evidence : rows) {
            List<String> rowTexts = buildRowTexts(evidence);
            for (int column = 0; column < rowTexts.size(); column++) {
                PdfPCell cell = createBorderedCell(rowTexts.get(column), fonts.body);
                if (column == SCORE_COLUMN_INDEX) {
                    cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
                }
                table.addCell(cell);
            }
            totalScore = totalScore.add(BigDecimal.valueOf(evidence.getPuntajeOpcion()));
        }
        addTotalRow(table, totalScore, fonts);
        return table;
    }

    private void addTotalRow(PdfPTable table, BigDecimal totalScore, ReportFonts fonts) {
        PdfPCell labelCell = createHeaderCell(TOTAL_LABEL, fonts.bold);
        labelCell.setColspan(SCORE_COLUMN_INDEX);
        labelCell.setHorizontalAlignment(Element.ALIGN_RIGHT);
        table.addCell(labelCell);

        PdfPCell scoreCell = createHeaderCell(formatScore(totalScore), fonts.bold);
        scoreCell.setHorizontalAlignment(Element.ALIGN_RIGHT);
        table.addCell(scoreCell);

        table.addCell(createHeaderCell("", fonts.bold));
    }

    // Todos los campos de la evidencia menos el estatus y las fechas de subida y modificación
    private static List<String> buildRowTexts(Evidencia evidence) {
        List<String> rowTexts = new ArrayList<>();
        rowTexts.add(textOrDefault(evidence.getNombreCategoria(), ""));
        rowTexts.add(textOrDefault(evidence.getTitulo(), ""));
        rowTexts.add(textOrDefault(evidence.getDescripcion(), "Sin descripción"));
        rowTexts.add(textOrDefault(evidence.getNombreTipoEvidencia(), ""));
        rowTexts.add(textOrDefault(evidence.getNombreOpcion(), "Sin criterio"));
        rowTexts.add(textOrDefault(evidence.getPeriodo(), ""));
        rowTexts.add(formatDates(evidence.getFechaInicio(), evidence.getFechaFinalizacion()));
        rowTexts.add(ReporteService.accreditationText(evidence));
        rowTexts.add(formatScore(BigDecimal.valueOf(evidence.getPuntajeOpcion())));
        rowTexts.add(formatDocumentNames(evidence.getDocumentos()));
        return rowTexts;
    }

    private void checkAllTextCanBeDrawn(List<Evidencia> rows, BaseFont font) throws IOException {
        List<String> problems = new ArrayList<>();
        for (Evidencia evidence : rows) {
            List<String> rowTexts = buildRowTexts(evidence);
            for (int column = 0; column < rowTexts.size(); column++) {
                String missingCharacters = findCharactersWithoutGlyph(rowTexts.get(column), font);
                if (!missingCharacters.isEmpty()) {
                    problems.add("• \"" + textOrDefault(evidence.getTitulo(), "Sin título") + "\", campo "
                            + TABLE_COLUMNS[column] + ": " + missingCharacters);
                }
            }
        }
        if (problems.isEmpty()) {
            return;
        }

        StringBuilder message = new StringBuilder("Hay evidencias con caracteres que el PDF no puede mostrar:\n");
        int listedCount = Math.min(problems.size(), MAX_LISTED_TEXT_PROBLEMS);
        for (int i = 0; i < listedCount; i++) {
            message.append(problems.get(i)).append("\n");
        }
        if (problems.size() > listedCount) {
            message.append("• y ").append(problems.size() - listedCount).append(" campos más\n");
        }
        message.append("Edita esos textos para quitar esos caracteres.");
        throw new IOException(message.toString());
    }

    // Regresa los caracteres que la fuente no tiene, sin repetir; vacío si todos se pueden dibujar
    static String findCharactersWithoutGlyph(String text, BaseFont font) {
        StringBuilder missingCharacters = new StringBuilder();
        int index = 0;
        while (index < text.length()) {
            int codePoint = text.codePointAt(index);
            index += Character.charCount(codePoint);
            if (Character.isWhitespace(codePoint)) {
                continue;
            }
            String character = new String(Character.toChars(codePoint));
            if (!font.charExists(codePoint) && missingCharacters.indexOf(character) < 0) {
                missingCharacters.append(character);
            }
        }
        return missingCharacters.toString();
    }

    private static BaseFont loadFont(String fontFileName) throws IOException {
        byte[] fontBytes;
        try (InputStream fontStream = PdfExporter.class.getResourceAsStream(FONT_FOLDER + fontFileName)) {
            if (fontStream == null) {
                throw new IOException("No se encontró la fuente " + fontFileName + " para generar el PDF.");
            }
            fontBytes = fontStream.readAllBytes();
        }
        try {
            return BaseFont.createFont(fontFileName, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, fontBytes, null);
        } catch (DocumentException e) {
            throw new IOException("No se pudo cargar la fuente " + fontFileName + ": " + e.getMessage(), e);
        }
    }

    private static PdfPCell createHeaderCell(String text, Font font) {
        PdfPCell cell = createBorderedCell(text, font);
        cell.setBackgroundColor(HEADER_BACKGROUND);
        return cell;
    }

    private static PdfPCell createBorderedCell(String text, Font font) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font));
        cell.setPadding(CELL_PADDING);
        cell.setBorderColor(BORDER_COLOR);
        return cell;
    }

    private static String formatDates(String startDate, String endDate) {
        String startText = Fechas.toScreen(startDate);
        String endText = Fechas.toScreen(endDate);
        if (startText.isEmpty() && endText.isEmpty()) {
            return "Sin fecha";
        }
        return "Inicio: " + textOrDefault(startText, "Sin fecha") + "\nFin: " + textOrDefault(endText, "Sin fecha");
    }

    private static String formatDocumentNames(List<Documento> documents) {
        if (documents == null || documents.isEmpty()) {
            return "Sin archivos";
        }
        List<String> fileNames = new ArrayList<>();
        for (Documento document : documents) {
            fileNames.add(textOrDefault(document.getNombreOriginal(), "Archivo sin nombre"));
        }
        return String.join("\n", fileNames);
    }

    private static String formatScore(BigDecimal score) {
        if (score.signum() == 0) {
            return "0";
        }
        return score.stripTrailingZeros().toPlainString();
    }

    // Conserva los saltos de línea de la descripción; tabuladores y otros caracteres de control
    // se vuelven espacios para que las palabras no se peguen en el PDF
    private static String textOrDefault(String value, String defaultText) {
        if (value == null || value.isBlank()) {
            return defaultText;
        }
        String text = value.replace("\r\n", "\n");
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (character == '\n' || character == '\r' || character == ' ' || character == ' ') {
                cleaned.append('\n');
            } else if (Character.isISOControl(character)) {
                cleaned.append(' ');
            } else {
                cleaned.append(character);
            }
        }
        return cleaned.toString().trim();
    }

    // Los textos que cambian entre el concentrado anual y el de periodo
    static final class ReportTexts {
        final String subtitle;
        final String emptyMessage;
        final String academicName;

        ReportTexts(String subtitle, String emptyMessage, String academicName) {
            this.subtitle = subtitle;
            this.emptyMessage = emptyMessage;
            this.academicName = academicName;
        }
    }

    private static final class ReportFonts {
        final Font institution;
        final Font subtitle;
        final Font bold;
        final Font body;
        final Font small;

        ReportFonts(BaseFont regularFont, BaseFont boldFont) {
            institution = new Font(boldFont, 12);
            subtitle = new Font(boldFont, 11, Font.NORMAL, SUBTITLE_COLOR);
            bold = new Font(boldFont, 7.5f);
            body = new Font(regularFont, 7.5f);
            small = new Font(regularFont, 7);
        }
    }
}
