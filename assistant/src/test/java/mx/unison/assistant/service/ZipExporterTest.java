package mx.unison.assistant.service;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ZipExporterTest {

    @Test
    void cleanFileNameAvoidsWindowsReservedNamesBeforeTheFirstDot() {
        assertEquals("CON_.pdf", ZipExporter.cleanFileName("CON.pdf"));
        assertEquals("nul_", ZipExporter.cleanFileName("nul"));
        assertEquals("com1_.txt", ZipExporter.cleanFileName("com1.txt"));
        assertEquals("LPT9_.backup.pdf", ZipExporter.cleanFileName("LPT9.backup.pdf"));
        assertEquals("COM¹_.pdf", ZipExporter.cleanFileName("COM¹.pdf"));
        assertEquals("lpt³_.jpg", ZipExporter.cleanFileName("lpt³.jpg"));
        // COM0 y CONSTANCIA no son reservados
        assertEquals("COM0.pdf", ZipExporter.cleanFileName("COM0.pdf"));
        assertEquals("CONSTANCIA.pdf", ZipExporter.cleanFileName("CONSTANCIA.pdf"));
    }

    @Test
    void cleanFolderNameRemovesCharactersWindowsAndMacCannotExtract() {
        assertEquals("a-b-c-d", ZipExporter.cleanFolderName("a/b\\c:d"));
        assertEquals("linea uno linea dos", ZipExporter.cleanFolderName("linea uno\nlinea dos"));
        assertEquals("termina en punto", ZipExporter.cleanFolderName("termina en punto. . "));
        assertEquals("sin_nombre", ZipExporter.cleanFolderName(".."));
        assertEquals("sin_nombre", ZipExporter.cleanFolderName("   "));
        assertEquals("sin_nombre", ZipExporter.cleanFolderName(null));
        assertEquals("AUX_", ZipExporter.cleanFolderName("AUX"));
    }

    @Test
    void cleanFolderNameCutsLongTitles() {
        String longTitle = "x".repeat(200);
        assertEquals(ZipExporter.MAX_FOLDER_NAME_LENGTH, ZipExporter.cleanFolderName(longTitle).length());
    }

    @Test
    void cleanFileNameKeepsTheExtensionWhenTheNameIsCut() {
        String longName = "y".repeat(300) + ".pdf";
        String cleaned = ZipExporter.cleanFileName(longName);
        assertTrue(cleaned.endsWith(".pdf"));
        assertEquals(ZipExporter.MAX_FILE_BASE_NAME_LENGTH + ".pdf".length(), cleaned.length());
    }

    @Test
    void uniqueEntryNameAddsNumberBeforeExtensionIgnoringCase() {
        Set<String> usedEntryNames = new HashSet<>();
        assertEquals("cat/ev/acta.pdf", ZipExporter.uniqueEntryName("cat/ev", "acta.pdf", usedEntryNames));
        assertEquals("cat/ev/ACTA (2).PDF", ZipExporter.uniqueEntryName("cat/ev", "ACTA.PDF", usedEntryNames));
        assertEquals("cat/ev/acta (3).pdf", ZipExporter.uniqueEntryName("cat/ev", "acta.pdf", usedEntryNames));
        assertEquals("cat/ev/notas", ZipExporter.uniqueEntryName("cat/ev", "notas", usedEntryNames));
        assertEquals("cat/ev/Notas (2)", ZipExporter.uniqueEntryName("cat/ev", "Notas", usedEntryNames));
    }

    @Test
    void sameAccentedNameWrittenTwoWaysGetsANumberedCopy() {
        // "é" como una sola letra y como "e" + acento combinado
        String composedName = ZipExporter.cleanFileName("é.pdf");
        String decomposedName = ZipExporter.cleanFileName("é.pdf");
        assertEquals(composedName, decomposedName);

        Set<String> usedEntryNames = new HashSet<>();
        assertEquals("cat/ev/é.pdf", ZipExporter.uniqueEntryName("cat/ev", composedName, usedEntryNames));
        assertEquals("cat/ev/é (2).pdf", ZipExporter.uniqueEntryName("cat/ev", decomposedName, usedEntryNames));
    }
}
