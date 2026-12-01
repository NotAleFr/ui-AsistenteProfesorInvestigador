package mx.unison.assistant.ui.views;

import static org.junit.jupiter.api.Assertions.*;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import java.awt.GraphicsEnvironment;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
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

// Navegación de Seguimiento: planes activos -> evidencias de un plan (o de todos)
class SeguimientoNavigationTest {

    private static final int TIPO_DISENO_PLANES = 1;

    @TempDir
    Path tempDir;

    private AppServices services;
    private int currentYear;
    private PlanAcademico planA;
    private PlanAcademico planB;
    private Evidencia evidenciaA;
    private Evidencia evidenciaB;

    @BeforeEach
    void setUp() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        DatabaseConnection.setDbFilePath(tempDir.resolve("test_ui_navegacion.db").toString());
        services = new AppServices();
        currentYear = Periodo.yearOf(Periodo.current());

        planA = services.planes.createPlan("Plan A", currentYear, currentYear + "-2");
        evidenciaA = agregarRegistro(planA, "Evidencia A", currentYear + "-2");
        services.planes.activatePlan(planA.getIdPlanAcademico());

        planB = services.planes.createPlan("Plan B", currentYear, currentYear + "-1");
        evidenciaB = agregarRegistro(planB, "Evidencia B", currentYear + "-1");
        services.planes.activatePlan(planB.getIdPlanAcademico());

        // Un borrador no aparece en Seguimiento
        PlanAcademico borrador = services.planes.createPlan("Plan borrador", currentYear, currentYear + "-2");
        agregarRegistro(borrador, "Evidencia borrador", currentYear + "-2");
    }

    @AfterEach
    void tearDown() {
        DatabaseConnection.setDbFilePath(null);
    }

    @Test
    void testTarjetasDePlanesYRegresoALaVistaDePlanes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            SeguimientoView view = new SeguimientoView(services);
            assertEquals(SeguimientoView.PLANS_OVERVIEW, view.currentLevel);
            assertEquals(String.valueOf(currentYear), view.overviewYearCombo.getSelectedItem());

            // "Todos los planes activos" + una tarjeta por plan activo del año
            assertEquals(3, view.planCardsPanel.getComponentCount());

            // Abrir la tarjeta del plan A muestra solo sus evidencias
            ((JButton) view.planCardsPanel.getComponent(1)).doClick();
            assertEquals(SeguimientoView.PLAN_TRACKING, view.currentLevel);
            assertEquals("Plan A", view.trackingTitleLabel.getText());
            assertEquals(Integer.valueOf(planA.getIdPlanAcademico()), view.filtrosPanel.getAppliedPlanId());
            assertEquals(currentYear + "-2", view.selectedSemesterKey);
            assertEquals(List.of("Evidencia A"), titulos(view.visibleRows));

            view.showPlansOverview();
            assertEquals(SeguimientoView.PLANS_OVERVIEW, view.currentLevel);

            // "Todos los planes activos" junta las evidencias de los dos planes
            ((JButton) view.planCardsPanel.getComponent(0)).doClick();
            assertEquals(SeguimientoView.ALL_PLANS_TITLE, view.trackingTitleLabel.getText());
            assertNull(view.filtrosPanel.getAppliedPlanId());
            view.filtrosPanel.setSelectedPeriod(FiltrosPanel.ALL);
            view.selectedSemesterKey = FiltrosPanel.ALL;
            view.applyFilter();
            assertEquals(2, view.visibleRows.size());
        });
    }

    @Test
    void testFiltroDePlanAcademicoEnElPanelLateral() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            SeguimientoView view = new SeguimientoView(services);
            view.showPlanTracking(null);

            // El combo tiene "Todos" y los dos planes activos; el borrador no aparece
            assertEquals(3, view.filtrosPanel.planCombo.getItemCount());
            seleccionarPlan(view, planB.getIdPlanAcademico());
            view.filtrosPanel.periodCombo.setSelectedItem(FiltrosPanel.ALL);
            view.filtrosPanel.onApply();
            assertEquals("Plan B", view.trackingTitleLabel.getText());
            assertEquals(List.of("Evidencia B"), titulos(view.visibleRows));

            // "Limpiar filtros" regresa a todos los planes activos
            view.filtrosPanel.onClearAll();
            assertEquals(SeguimientoView.ALL_PLANS_TITLE, view.trackingTitleLabel.getText());
            assertEquals(2, view.visibleRows.size());
        });
    }

    @Test
    void testAbrirEvidenciaPorIdLlevaASuPlanYSemestre() throws Exception {
        List<Evidencia> abiertas = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            SeguimientoView view = new SeguimientoView(services) {
                @Override
                void openTrackingDialog(Evidencia item) {
                    abiertas.add(item);
                }
            };

            view.openEvidenceById(evidenciaB.getIdEvidencia());
            assertEquals(SeguimientoView.PLAN_TRACKING, view.currentLevel);
            assertEquals(Integer.valueOf(planB.getIdPlanAcademico()), view.filtrosPanel.getAppliedPlanId());
            assertEquals(currentYear + "-1", view.selectedSemesterKey);
            assertEquals(List.of("Evidencia B"), titulos(view.visibleRows));
            assertEquals(1, abiertas.size());
            assertEquals(evidenciaB.getIdEvidencia(), abiertas.get(0).getIdEvidencia());
        });
    }

    @Test
    void testCambiarDePlanEnFiltrosVaAlPeriodoDelPlan() throws Exception {
        // Plan C solo tiene registros en el año siguiente
        int nextYear = currentYear + 1;
        PlanAcademico planC = services.planes.createPlan("Plan C", nextYear, nextYear + "-1");
        agregarRegistro(planC, "Evidencia C", nextYear + "-1");
        services.planes.activatePlan(planC.getIdPlanAcademico());

        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            SeguimientoView view = new SeguimientoView(services);

            // Desde la tarjeta del plan A y luego cambiando a C en Filtros sin tocar el periodo
            view.showPlanTracking(planA.getIdPlanAcademico());
            assertEquals(currentYear + "-2", view.selectedSemesterKey);
            seleccionarPlan(view, planC.getIdPlanAcademico());
            view.filtrosPanel.onApply();
            assertEquals(String.valueOf(nextYear), view.yearCombo.getSelectedItem());
            assertEquals(nextYear + "-1", view.selectedSemesterKey);
            assertEquals(List.of("Evidencia C"), titulos(view.visibleRows));

            // Abrir su tarjeta da el mismo año y periodo
            view.showPlansOverview();
            view.showPlanTracking(planC.getIdPlanAcademico());
            assertEquals(String.valueOf(nextYear), view.yearCombo.getSelectedItem());
            assertEquals(nextYear + "-1", view.selectedSemesterKey);
        });
    }

    @Test
    void testPlanLlamadoTodosNoSeConfundeConLaOpcionGlobal() throws Exception {
        PlanAcademico planTodos = services.planes.createPlan(FiltrosPanel.ALL, currentYear, currentYear + "-1");
        agregarRegistro(planTodos, "Evidencia del plan Todos", currentYear + "-1");
        services.planes.activatePlan(planTodos.getIdPlanAcademico());

        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            SeguimientoView view = new SeguimientoView(services);
            view.showPlanTracking(planTodos.getIdPlanAcademico());
            assertEquals(Integer.valueOf(planTodos.getIdPlanAcademico()), view.filtrosPanel.getAppliedPlanId());
            assertEquals(List.of("Evidencia del plan Todos"), titulos(view.visibleRows));

            view.filtrosPanel.setSelectedPlan(null);
            assertNull(view.filtrosPanel.getAppliedPlanId());
            assertEquals(FiltrosPanel.PlanOption.ALL_PLANS, view.filtrosPanel.planCombo.getSelectedItem());
        });
    }

    @Test
    void testAbrirEvidenciaDeUnPlanQueYaNoEstaActivo() throws Exception {
        List<Evidencia> abiertas = new ArrayList<>();
        try (var connection = DatabaseConnection.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE PlanAcademico SET Estado = 'ARCHIVADO' WHERE IdPlanAcademico = "
                    + planB.getIdPlanAcademico());
        }
        List<String> avisos = new ArrayList<>();

        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            SeguimientoView view = new SeguimientoView(services) {
                @Override
                void openTrackingDialog(Evidencia item) {
                    abiertas.add(item);
                }

                @Override
                void showInactivePlanNotice() {
                    avisos.add(SeguimientoView.INACTIVE_PLAN_NOTICE);
                }
            };
            view.openEvidenceById(evidenciaB.getIdEvidencia());
            assertTrue(abiertas.isEmpty());
            assertEquals(1, avisos.size());
        });
    }

    @Test
    void testTarjetaMuestraLaVersionDelLinaje() throws Exception {
        PlanAcademico versionA = services.planes.duplicatePlan(planA.getIdPlanAcademico(),
                mx.unison.assistant.service.PlanService.DuplicateMode.NEW_VERSION, "Plan A nuevo",
                currentYear, currentYear + "-2");
        services.planes.activatePlan(versionA.getIdPlanAcademico());

        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            SeguimientoView view = new SeguimientoView(services);
            assertEquals(Integer.valueOf(2), view.planVersions.get(versionA.getIdPlanAcademico()));
            assertEquals(Integer.valueOf(1), view.planVersions.get(planB.getIdPlanAcademico()));
            assertEquals("Periodo " + currentYear + "-2 · v2",
                    SeguimientoView.planSubtitle(versionA, view.planVersions.get(versionA.getIdPlanAcademico())));
        });
    }

    private void seleccionarPlan(SeguimientoView view, int planId) {
        for (int i = 0; i < view.filtrosPanel.planCombo.getItemCount(); i++) {
            FiltrosPanel.PlanOption opcion = view.filtrosPanel.planCombo.getItemAt(i);
            if (Integer.valueOf(planId).equals(opcion.planId())) {
                view.filtrosPanel.planCombo.setSelectedIndex(i);
            }
        }
    }

    @Test
    void testSinEnlaceAPieYConExportarConcentrado() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            SeguimientoView view = new SeguimientoView(services);
            assertNull(buscarBoton(view, "Plan académico."));
            assertNotNull(buscarBoton(view, "Exportar concentrado"));
        });
    }

    private JButton buscarBoton(java.awt.Container contenedor, String texto) {
        for (java.awt.Component hijo : contenedor.getComponents()) {
            if (hijo instanceof JButton boton && texto.equals(boton.getText())) {
                return boton;
            }
            if (hijo instanceof java.awt.Container subcontenedor) {
                JButton encontrado = buscarBoton(subcontenedor, texto);
                if (encontrado != null) {
                    return encontrado;
                }
            }
        }
        return null;
    }

    private List<String> titulos(List<Evidencia> filas) {
        List<String> titulos = new ArrayList<>();
        for (Evidencia fila : filas) {
            titulos.add(fila.getTitulo());
        }
        return titulos;
    }

    private Evidencia agregarRegistro(PlanAcademico plan, String titulo, String periodo) throws Exception {
        Evidencia ev = new Evidencia();
        ev.setTitulo(titulo);
        ev.setPeriodo(periodo);
        ev.setIdTipoEvidencia(TIPO_DISENO_PLANES);
        ev.setIdPlanAcademico(plan.getIdPlanAcademico());
        return services.planes.addRecord(ev);
    }

    private void prepararTema() {
        FlatLaf.registerCustomDefaultsSource("theme");
        FlatLightLaf.setup();
    }
}
