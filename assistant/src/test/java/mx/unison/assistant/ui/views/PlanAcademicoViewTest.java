package mx.unison.assistant.ui.views;

import static org.junit.jupiter.api.Assertions.*;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.Periodo;
import mx.unison.assistant.model.PlanAcademico;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.service.PlanService.DuplicateMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanAcademicoViewTest {

    private static final int TIPO_DISENO_PLANES = 1;
    private static final int ESTATUS_ENTREGADO = 3;

    @TempDir
    Path tempDir;

    private AppServices services;
    private int currentYear;

    @BeforeEach
    void setUp() {
        DatabaseConnection.setDbFilePath(tempDir.resolve("test_ui_plan.db").toString());
        services = new AppServices();
        currentYear = Periodo.yearOf(Periodo.current());
    }

    @AfterEach
    void tearDown() {
        DatabaseConnection.setDbFilePath(null);
    }

    @Test
    void testRecargarMuestraCambiosHechosEnSeguimiento() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        PlanAcademico plan = services.planes.createPlan("Plan recarga", currentYear, currentYear + "-2");
        Evidencia registro = agregarRegistro(plan);
        services.planes.activatePlan(plan.getIdPlanAcademico());

        PlanAcademicoView[] vista = new PlanAcademicoView[1];
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            vista[0] = new PlanAcademicoView(services);
            vista[0].selectPlanById(plan.getIdPlanAcademico());
        });

        // Seguimiento cambia las notas y el estatus del registro
        Evidencia seguido = services.evidencias.findById(registro.getIdEvidencia()).orElseThrow();
        seguido.setDescripcion("Notas de seguimiento");
        seguido.setIdEstatus(ESTATUS_ENTREGADO);
        services.evidencias.updateTracking(seguido, null, null);

        SwingUtilities.invokeAndWait(() -> {
            PlanAcademicoView view = vista[0];
            assertNotEquals(ESTATUS_ENTREGADO, registrosMostrados(view).get(0).getIdEstatus());

            // Al editar se usa el registro recién leído, no la copia de la tabla
            Evidencia recienLeido = view.loadFreshRecord(registro.getIdEvidencia());
            assertEquals("Notas de seguimiento", recienLeido.getDescripcion());
            assertEquals(ESTATUS_ENTREGADO, recienLeido.getIdEstatus());

            view.reload();
            assertEquals(ESTATUS_ENTREGADO, registrosMostrados(view).get(0).getIdEstatus());
        });
    }

    @Test
    void testPieSinGuardarBorradorYEstadosDelPlan() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        PlanAcademico borrador = services.planes.createPlan("Plan borrador", currentYear, currentYear + "-2");
        PlanAcademico activo = services.planes.createPlan("Plan activo", currentYear, currentYear + "-1");
        services.planes.activatePlan(activo.getIdPlanAcademico());

        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            PlanAcademicoView view = new PlanAcademicoView(services);

            assertFalse(tieneBotonConTexto(view, "Guardar borrador"));

            view.selectPlanById(borrador.getIdPlanAcademico());
            assertTrue(view.activatePlanButton.isEnabled());
            assertTrue(view.deletePlanButton.isEnabled());
            assertEquals("Borrador", view.statusValue.getText());

            view.selectPlanById(activo.getIdPlanAcademico());
            assertFalse(view.activatePlanButton.isEnabled());
            assertTrue(view.deletePlanButton.isEnabled());
            assertEquals("Activo", view.statusValue.getText());
        });
    }

    @Test
    void testVersionesActivasYPlantilla() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        PlanAcademico v1 = services.planes.createPlan("Plan base", currentYear, currentYear + "-2");
        services.planes.activatePlan(v1.getIdPlanAcademico());
        PlanAcademico v2 = services.planes.duplicatePlan(v1.getIdPlanAcademico(), DuplicateMode.NEW_VERSION,
                "Plan base (v2)", currentYear, currentYear + "-2");
        PlanAcademico plantilla = services.planes.duplicatePlan(v1.getIdPlanAcademico(), DuplicateMode.TEMPLATE,
                "Plantilla base", currentYear, currentYear + "-2");

        PlanAcademicoView[] vista = new PlanAcademicoView[1];
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            vista[0] = new PlanAcademicoView(services);
            PlanAcademicoView view = vista[0];
            assertTrue(tieneBotonConTexto(view, "Dar de alta plan"));

            // La versión nueva muestra su origen.
            view.selectPlanById(v2.getIdPlanAcademico());
            assertTrue(view.activatePlanButton.isEnabled());
            assertEquals(currentYear + "-2", view.periodValue.getText());
            assertEquals(javax.swing.JLabel.class, view.statusValue.getClass());
            assertEquals("Eliminar Plan", view.deletePlanButton.getText());
            assertEquals("danger", view.deletePlanButton.getClientProperty("FlatLaf.styleClass"));
            assertSame(view.activatePlanButton.getParent(), view.deletePlanButton.getParent());
            var footer = view.activatePlanButton.getParent();
            assertEquals(java.awt.FlowLayout.LEFT, ((java.awt.FlowLayout) footer.getLayout()).getAlignment());
            assertArrayEquals(new java.awt.Component[] {view.activatePlanButton, view.deletePlanButton},
                    footer.getComponents());
            assertTrue(view.openOriginButton.isVisible());

            // Una plantilla no se puede dar de alta
            view.selectPlanById(plantilla.getIdPlanAcademico());
            assertTrue(view.showingTemplates);
            assertEquals("Plantilla", view.statusValue.getText());
            assertFalse(view.activatePlanButton.isEnabled());
        });

        services.planes.activatePlan(v2.getIdPlanAcademico());
        SwingUtilities.invokeAndWait(() -> {
            PlanAcademicoView view = vista[0];
            view.reload();
            view.selectPlanById(v1.getIdPlanAcademico());
            assertFalse(view.showingTemplates);
            assertEquals("Activo", view.statusValue.getText());
            assertFalse(view.activatePlanButton.isEnabled());
            view.selectPlanById(v2.getIdPlanAcademico());
            assertEquals("Activo", view.statusValue.getText());
        });
    }

    @Test
    void testRecargarActualizaSeccionesSiCambiaElCatalogo() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        PlanAcademicoView[] vista = new PlanAcademicoView[1];
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            vista[0] = new PlanAcademicoView(services);
            assertEquals(5, vista[0].sections.size());
        });

        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + DatabaseConnection.getDbFilePath());
             Statement stmt = conn.createStatement()) {
            stmt.execute("INSERT INTO Categoria (ClaveCategoria, NombreCategoria) VALUES ('X.1', 'Categoría extra')");
        }
        SwingUtilities.invokeAndWait(() -> {
            vista[0].reload();
            assertEquals(6, vista[0].sections.size());
        });

        services.ajustes.restoreCatalog(); // RF-22
        SwingUtilities.invokeAndWait(() -> {
            vista[0].reload();
            assertEquals(5, vista[0].sections.size());
            assertEquals(5, vista[0].recordsByCategory.size());
        });
    }

    @Test
    void testEditarSoloSePermiteEnPlanBorrador() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        PlanAcademico plan = services.planes.createPlan("Plan bloqueo", currentYear, currentYear + "-2");
        agregarRegistro(plan);

        PlanAcademicoView[] vista = new PlanAcademicoView[1];
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            vista[0] = new PlanAcademicoView(services);
            PlanAcademicoView view = vista[0];
            view.selectPlanById(plan.getIdPlanAcademico());
            seleccionarPrimerRegistro(view);
            assertTrue(view.editRecordButton.isEnabled());
            assertNull(view.editRecordButton.getToolTipText());
        });

        services.planes.activatePlan(plan.getIdPlanAcademico());
        SwingUtilities.invokeAndWait(() -> {
            PlanAcademicoView view = vista[0];
            view.reload();
            view.selectPlanById(plan.getIdPlanAcademico());
            seleccionarPrimerRegistro(view);
            // En un plan activo los datos de alta están bloqueados, pero se puede seguir eliminando
            assertFalse(view.editRecordButton.isEnabled());
            assertEquals(PlanAcademicoView.LOCKED_EDIT_TOOLTIP, view.editRecordButton.getToolTipText());
            assertTrue(view.deleteRecordsButton.isEnabled());
            assertTrue(view.addRecordButton.isEnabled());
        });
    }

    // Selecciona la primera fila de la primera tabla de categoría que tenga registros
    private void seleccionarPrimerRegistro(PlanAcademicoView view) {
        for (Component seccion : view.sections.values()) {
            JTable tabla = buscarTabla((Container) seccion);
            if (tabla != null && tabla.getRowCount() > 0) {
                tabla.setRowSelectionInterval(0, 0);
                return;
            }
        }
        fail("No hay registros para seleccionar");
    }

    private JTable buscarTabla(Container contenedor) {
        for (Component hijo : contenedor.getComponents()) {
            if (hijo instanceof JTable tabla) {
                return tabla;
            }
            if (hijo instanceof Container subcontenedor) {
                JTable encontrada = buscarTabla(subcontenedor);
                if (encontrada != null) {
                    return encontrada;
                }
            }
        }
        return null;
    }

    private List<Evidencia> registrosMostrados(PlanAcademicoView view) {
        for (List<Evidencia> registros : view.recordsByCategory.values()) {
            if (!registros.isEmpty()) {
                return registros;
            }
        }
        return List.of();
    }

    private Evidencia agregarRegistro(PlanAcademico plan) throws Exception {
        Evidencia ev = new Evidencia();
        ev.setTitulo("Registro del plan");
        ev.setPeriodo(plan.getPeriodoPlan());
        ev.setIdTipoEvidencia(TIPO_DISENO_PLANES);
        ev.setIdPlanAcademico(plan.getIdPlanAcademico());
        return services.planes.addRecord(ev);
    }

    private boolean tieneBotonConTexto(Container contenedor, String texto) {
        for (Component hijo : contenedor.getComponents()) {
            if (hijo instanceof JButton boton && texto.equals(boton.getText())) {
                return true;
            }
            if (hijo instanceof Container subcontenedor && tieneBotonConTexto(subcontenedor, texto)) {
                return true;
            }
        }
        return false;
    }

    private void prepararTema() {
        FlatLaf.registerCustomDefaultsSource("theme");
        FlatLightLaf.setup();
    }
}
