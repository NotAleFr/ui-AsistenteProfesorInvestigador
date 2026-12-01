package mx.unison.assistant.ui.views;

import static org.junit.jupiter.api.Assertions.*;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.PlanAcademico;
import mx.unison.assistant.service.AppServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReportesViewTest {

    @TempDir
    Path tempDir;

    @AfterEach
    void resetDatabasePath() {
        DatabaseConnection.setDbFilePath(null);
    }

    @Test
    void previewFiltersByStatusAndRequiresASelectionForExport() throws Exception {
        DatabaseConnection.setDbFilePath(tempDir.resolve("reportes.db").toString());
        AppServices services = new AppServices();
        PlanAcademico plan = services.planes.createPlan("Plan de actividades", 2026, "2026-1");
        Evidencia record = new Evidencia();
        record.setTitulo("Actividad pendiente");
        record.setPeriodo("2026-1");
        record.setIdPlanAcademico(plan.getIdPlanAcademico());
        record.setIdTipoEvidencia(1);
        services.planes.addRecord(record);
        services.planes.activatePlan(plan.getIdPlanAcademico());

        SwingUtilities.invokeAndWait(() -> {
            FlatLaf.registerCustomDefaultsSource("theme");
            FlatLightLaf.setup();
            ReportesView view = new ReportesView(services);
            view.loadYear(2026);
            JTable preview = find(view, JTable.class, table -> true);
            assertEquals(1, preview.getRowCount());
            assertEquals("Pendiente", preview.getValueAt(0, 0));

            for (String status : List.of("Pendiente", "En proceso", "Entregado")) {
                JCheckBox checkBox = find(view, JCheckBox.class, candidate -> status.equals(candidate.getText()));
                assertTrue(checkBox.isSelected(), status);
                checkBox.doClick();
                assertEquals(0, preview.getRowCount());
            }

            JButton exportPdf = find(view, JButton.class, button -> "Exportar reporte anual".equals(button.getText()));
            JButton exportXlsx = find(view, JButton.class, button -> "Exportar Excel (.xlsx)".equals(button.getText()));
            assertFalse(exportPdf.isEnabled());
            assertFalse(exportXlsx.isEnabled());
            find(view, JCheckBox.class, checkBox -> "Pendiente".equals(checkBox.getText())).doClick();
            assertTrue(exportPdf.isEnabled());
            assertTrue(exportXlsx.isEnabled());
            assertEquals(1, preview.getRowCount());
        });
    }

    private static <T extends Component> T find(Container root, Class<T> type, Predicate<T> matches) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child) && matches.test(type.cast(child))) {
                return type.cast(child);
            }
            if (child instanceof Container container) {
                T match = find(container, type, matches);
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }
}
