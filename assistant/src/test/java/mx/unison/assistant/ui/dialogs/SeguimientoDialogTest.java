package mx.unison.assistant.ui.dialogs;

import static org.junit.jupiter.api.Assertions.*;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import java.awt.GraphicsEnvironment;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.SwingUtilities;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.Periodo;
import mx.unison.assistant.model.PlanAcademico;
import mx.unison.assistant.service.AppServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SeguimientoDialogTest {

    // I.1.1.1 no usa acreditación; I.2.4.1 es publicación; I.2.5.2 es una ponencia
    private static final int TIPO_SIN_ACREDITACION = 1;
    private static final int TIPO_ARTICULO_INDEXADO = 36;
    private static final int TIPO_PONENCIA = 42;
    private static final int ACREDITACION_ACEPTADO = 3;
    private static final int ACREDITACION_PUBLICADO = 4;

    @TempDir
    Path tempDir;

    private AppServices services;
    private PlanAcademico plan;

    @BeforeEach
    void setUp() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        DatabaseConnection.setDbFilePath(tempDir.resolve("test_ui_dialogo.db").toString());
        services = new AppServices();
        int currentYear = Periodo.yearOf(Periodo.current());
        plan = services.planes.createPlan("Plan diálogo", currentYear, currentYear + "-2");
    }

    @AfterEach
    void tearDown() {
        DatabaseConnection.setDbFilePath(null);
    }

    @Test
    void testAcreditacionOcultaSiElTipoNoLaUsa() throws Exception {
        Evidencia registro = agregarRegistro("Diseño de plan", TIPO_SIN_ACREDITACION);
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            SeguimientoDialog dialog = new SeguimientoDialog(null, services);
            dialog.fill(registro);
            assertFalse(dialog.accreditationField.isVisible());
            assertEquals(0, dialog.accreditationCombo.getItemCount());

            // Los datos de alta se muestran pero no se editan
            assertEquals("Diseño de plan", dialog.titleField.getText());
            assertFalse(dialog.titleField.isEditable());
            assertFalse(dialog.periodField.isEditable());
            assertFalse(dialog.categoryField.isEditable());
            assertFalse(dialog.typeField.isEditable());
            assertTrue(dialog.typeField.getText().startsWith("I.1.1.1"));
            dialog.dispose();
        });
    }

    @Test
    void testAcreditacionSoloMuestraLasValidasDelTipo() throws Exception {
        Evidencia articulo = agregarRegistro("Artículo", TIPO_ARTICULO_INDEXADO);
        Evidencia ponencia = agregarRegistro("Ponencia", TIPO_PONENCIA);
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            SeguimientoDialog dialog = new SeguimientoDialog(null, services);
            dialog.fill(articulo);
            assertTrue(dialog.accreditationField.isVisible());
            assertEquals(List.of("Pendiente", "En revisión", "Aceptado", "Publicado"), nombres(dialog));
            dialog.dispose();

            SeguimientoDialog otroDialog = new SeguimientoDialog(null, services);
            otroDialog.fill(ponencia);
            assertTrue(otroDialog.accreditationField.isVisible());
            assertEquals(List.of("Pendiente", "En revisión", "Aceptado", "Publicado"), nombres(otroDialog));

            // Solo se mandan los campos de seguimiento, no los datos de alta
            Evidencia enviada = otroDialog.buildEvidence(null, null);
            assertNull(enviada.getTitulo());
            assertNull(enviada.getPeriodo());
            assertEquals(TIPO_PONENCIA, enviada.getIdTipoEvidencia());
            otroDialog.dispose();
        });
    }

    @Test
    void testAcreditacionFueraDeLasReglasQuedaSinElegir() throws Exception {
        Evidencia ponencia = agregarRegistro("Ponencia migrada", TIPO_PONENCIA);
        services.catalogo.saveAllowedAccreditations(TIPO_PONENCIA, List.of(ACREDITACION_ACEPTADO));
        // La acreditación guardada quedó fuera de las opciones permitidas.
        ponencia.setIdAcreditacion(ACREDITACION_PUBLICADO);
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            SeguimientoDialog dialog = new SeguimientoDialog(null, services);
            dialog.fill(ponencia);
            assertEquals(-1, dialog.accreditationCombo.getSelectedIndex());
            // No se cambia en silencio por la primera opción
            assertEquals(ACREDITACION_PUBLICADO, dialog.buildEvidence(null, null).getIdAcreditacion());
            dialog.dispose();

            ponencia.setIdAcreditacion(ACREDITACION_ACEPTADO);
            SeguimientoDialog validDialog = new SeguimientoDialog(null, services);
            validDialog.fill(ponencia);
            assertEquals("Aceptado",
                    validDialog.accreditationCombo.getItemAt(validDialog.accreditationCombo.getSelectedIndex())
                            .getNombreAcreditacion());
            validDialog.dispose();
        });
    }

    @Test
    void testPieSoloMuestraGuardarSeguimiento() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            SeguimientoDialog dialog = new SeguimientoDialog(null, services);
            try {
                var layout = (java.awt.BorderLayout) dialog.getContentPane().getLayout();
                var footer = (javax.swing.JPanel) layout.getLayoutComponent(java.awt.BorderLayout.SOUTH);
                assertEquals(1, footer.getComponentCount());
                assertEquals("+ Guardar seguimiento", ((javax.swing.JButton) footer.getComponent(0)).getText());
            } finally {
                dialog.dispose();
            }
        });
    }

    private List<String> nombres(SeguimientoDialog dialog) {
        List<String> nombres = new ArrayList<>();
        for (int i = 0; i < dialog.accreditationCombo.getItemCount(); i++) {
            nombres.add(dialog.accreditationCombo.getItemAt(i).getNombreAcreditacion());
        }
        return nombres;
    }

    private Evidencia agregarRegistro(String titulo, int idTipo) throws Exception {
        Evidencia ev = new Evidencia();
        ev.setTitulo(titulo);
        ev.setPeriodo(plan.getPeriodoPlan());
        ev.setIdTipoEvidencia(idTipo);
        ev.setIdPlanAcademico(plan.getIdPlanAcademico());
        Evidencia guardada = services.planes.addRecord(ev);
        return services.evidencias.findById(guardada.getIdEvidencia()).orElseThrow();
    }

    private void prepararTema() {
        FlatLaf.registerCustomDefaultsSource("theme");
        FlatLightLaf.setup();
    }
}
