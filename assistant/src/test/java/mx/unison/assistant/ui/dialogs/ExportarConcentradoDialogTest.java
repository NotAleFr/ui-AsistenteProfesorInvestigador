package mx.unison.assistant.ui.dialogs;

import static org.junit.jupiter.api.Assertions.*;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import java.awt.GraphicsEnvironment;
import java.util.List;
import java.util.Set;
import javax.swing.JCheckBox;
import javax.swing.SwingUtilities;
import mx.unison.assistant.model.ConcentradoOptions;
import mx.unison.assistant.model.EstadoPlan;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.PlanAcademico;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class ExportarConcentradoDialogTest {

    @Test
    void selectsCurrentPlanAndUpdatesStatusCountsWhenScopeChanges() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        PlanAcademico firstPlan = activePlan(1, "Plan uno");
        PlanAcademico secondPlan = activePlan(2, "Plan dos");
        PlanAcademico draft = new PlanAcademico(3, "Borrador", 2026, "2026-1");
        PlanAcademico template = activePlan(4, "Plantilla");
        template.setEsPlantilla(true);
        List<Evidencia> evidences = List.of(
                evidence(1, "2026-1", "Entregado"),
                evidence(1, "2026-2", "Pendiente"),
                evidence(2, "2026-1", "Entregado"),
                evidence(2, "2026-1", "En proceso"));

        SwingUtilities.invokeAndWait(() -> {
            prepareTheme();
            ExportarConcentradoDialog dialog = new ExportarConcentradoDialog(
                    null, List.of(firstPlan, secondPlan, draft, template), evidences, "2026-1", 1);
            try {
                assertEquals(3, dialog.scopeCombo.getItemCount());
                assertEquals("Plan uno (plan completo)", dialog.scopeCombo.getSelectedItem().toString());
                assertEquals("Plan uno", dialog.getSelectedScopeName());
                assertCounts(dialog, "Entregado (1)", "En proceso (0)", "Pendiente (1)");

                dialog.scopeCombo.setSelectedIndex(0);
                assertEquals("Todos los planes activos · Semestre 2026-1",
                        dialog.scopeCombo.getSelectedItem().toString());
                assertCounts(dialog, "Entregado (2)", "En proceso (1)", "Pendiente (0)");

                dialog.scopeCombo.setSelectedIndex(2);
                assertCounts(dialog, "Entregado (1)", "En proceso (1)", "Pendiente (0)");
                dialog.exportButton.doClick();
                assertEquals(new ConcentradoOptions(null, 2, Set.copyOf(ConcentradoOptions.STATUS_ORDER), true),
                        dialog.getOptions());
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    void defaultsToPdfWithZipAndRequiresAStatusBeforeExportingExcelWithoutZip() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        SwingUtilities.invokeAndWait(() -> {
            prepareTheme();
            ExportarConcentradoDialog dialog = new ExportarConcentradoDialog(
                    null, List.of(), List.of(), "2026-2", null);
            try {
                assertTrue(dialog.pdfButton.isSelected());
                assertFalse(dialog.isExcelSelected());
                assertTrue(dialog.zipCheck.isSelected());
                assertEquals(0, dialog.scopeCombo.getSelectedIndex());
                for (JCheckBox checkbox : dialog.statusChecks.values()) {
                    assertTrue(checkbox.isSelected());
                    checkbox.doClick();
                }
                assertFalse(dialog.exportButton.isEnabled());
                dialog.exportButton.doClick();
                assertNull(dialog.getOptions());

                dialog.statusChecks.get("Pendiente").doClick();
                assertTrue(dialog.exportButton.isEnabled());
                dialog.excelButton.doClick();
                dialog.zipCheck.doClick();
                dialog.exportButton.doClick();
                assertTrue(dialog.isExcelSelected());
                assertFalse(dialog.pdfButton.isSelected());
                assertEquals(new ConcentradoOptions("2026-2", null, Set.of("Pendiente"), false),
                        dialog.getOptions());
            } finally {
                dialog.dispose();
            }
        });
    }

    private static void assertCounts(ExportarConcentradoDialog dialog, String delivered,
            String inProgress, String pending) {
        assertEquals(delivered, dialog.statusChecks.get("Entregado").getText());
        assertEquals(inProgress, dialog.statusChecks.get("En proceso").getText());
        assertEquals(pending, dialog.statusChecks.get("Pendiente").getText());
    }

    private static PlanAcademico activePlan(int id, String name) {
        PlanAcademico plan = new PlanAcademico(id, name, 2026, "2026-1");
        plan.setEstado(EstadoPlan.ACTIVO);
        return plan;
    }

    private static Evidencia evidence(int planId, String period, String status) {
        Evidencia evidence = new Evidencia();
        evidence.setIdPlanAcademico(planId);
        evidence.setPeriodo(period);
        evidence.setNombreEstatus(status);
        return evidence;
    }

    private static void prepareTheme() {
        FlatLaf.registerCustomDefaultsSource("theme");
        FlatLightLaf.setup();
    }
}
