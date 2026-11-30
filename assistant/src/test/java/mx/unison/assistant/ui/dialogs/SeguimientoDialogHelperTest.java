package mx.unison.assistant.ui.dialogs;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import mx.unison.assistant.model.Documento;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SeguimientoDialogHelperTest {

    @TempDir
    Path tempDir;

    @Test
    void testEvitaAgregarElMismoArchivoDosVeces() {
        List<File> stagedFiles = new ArrayList<>();
        File firstFile = tempDir.resolve("constancia.pdf").toFile();
        File sameFileRelative = tempDir.resolve("./constancia.pdf").toFile();
        File secondFile = tempDir.resolve("oficio.pdf").toFile();

        assertTrue(SeguimientoDialog.addUniqueStagedFiles(stagedFiles, new File[] { firstFile }));
        assertFalse(SeguimientoDialog.addUniqueStagedFiles(stagedFiles, new File[] { firstFile, sameFileRelative }));
        assertTrue(SeguimientoDialog.addUniqueStagedFiles(stagedFiles, new File[] { sameFileRelative, secondFile }));

        assertEquals(2, stagedFiles.size());
        assertEquals(firstFile, stagedFiles.get(0));
        assertEquals(secondFile, stagedFiles.get(1));
    }

    @Test
    void testMensajesDeConfirmacionYErrorAlQuitarAdjuntos() {
        Documento firstDoc = new Documento();
        firstDoc.setNombreOriginal("constancia.pdf");
        Documento secondDoc = new Documento();
        secondDoc.setNombreOriginal("oficio.jpg");

        String singleConfirm = SeguimientoDialog.removeDocumentsConfirmMessage(List.of(firstDoc));
        assertTrue(singleConfirm.contains("constancia.pdf"));

        String multiConfirm = SeguimientoDialog.removeDocumentsConfirmMessage(List.of(firstDoc, secondDoc));
        assertTrue(multiConfirm.contains("2 archivos adjuntos"));

        String warning = SeguimientoDialog.undeletedFilesMessage(List.of("constancia.pdf", "oficio.jpg"));
        assertTrue(warning.contains("constancia.pdf, oficio.jpg"));
    }

    @Test
    void testFechaInicioPorDefectoRespetaFinPasado() {
        LocalDate today = LocalDate.of(2026, 11, 30);

        assertEquals("30/11/2026", SeguimientoDialog.defaultStartDateText(null, null, today));
        assertEquals("30/11/2026", SeguimientoDialog.defaultStartDateText("", "2026-12-31", today));
        assertEquals("", SeguimientoDialog.defaultStartDateText(null, "2026-06-30", today));
        assertEquals("15/01/2026", SeguimientoDialog.defaultStartDateText("2026-01-15", "2026-06-30", today));
    }
}
