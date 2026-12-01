package mx.unison.assistant.ui.common;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.ActionEvent;
import javax.swing.JComboBox;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class TableCopySupportTest {

    private JTable tablaDePrueba() {
        DefaultTableModel model = new DefaultTableModel(new String[] { "Título", "Periodo", "Puntaje" }, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        model.addRow(new Object[] { "Artículo indexado", "2026-2", 30 });
        model.addRow(new Object[] { "Ponencia", "2026-1", null });
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        return table;
    }

    @Test
    void tableMenuOffersCellAndRowCopy() {
        JTable table = new JTable(new Object[][] {{"Registro"}}, new String[] {"Título"});
        var menu = TableCopySupport.tableMenu(table, 0, 0);
        assertEquals(2, menu.getComponentCount());
        assertEquals("Copiar celda", ((javax.swing.JMenuItem) menu.getComponent(0)).getText());
        assertEquals("Copiar fila", ((javax.swing.JMenuItem) menu.getComponent(1)).getText());
    }

    @Test
    void testCopiaCeldaYFila() {
        JTable table = tablaDePrueba();
        assertEquals("Artículo indexado", TableCopySupport.cellText(table, 0, 0));
        assertEquals("", TableCopySupport.cellText(table, 1, 2));
        assertEquals("Artículo indexado\t2026-2\t30", TableCopySupport.rowText(table, 0));
    }

    @Test
    void testCopiaCeldaActivaOFilasSeleccionadas() {
        JTable table = tablaDePrueba();
        table.changeSelection(0, 1, false, false);
        assertEquals("2026-2", TableCopySupport.selectionText(table));

        // Con varias filas elegidas se copian las filas completas
        table.setRowSelectionInterval(0, 1);
        assertEquals("Artículo indexado\t2026-2\t30\nPonencia\t2026-1\t", TableCopySupport.selectionText(table));

        table.clearSelection();
        assertEquals("", TableCopySupport.selectionText(table));
    }

    @Test
    void testInstalarNoCambiaSeleccionNiEdicion() {
        JTable table = tablaDePrueba();
        TableCopySupport.install(table);
        assertEquals(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION, table.getSelectionModel().getSelectionMode());
        assertFalse(table.isCellEditable(0, 0));
        assertNotNull(table.getActionMap().get(TableCopySupport.COPY_ACTION_KEY));
    }

    @Test
    void testCopiaSeleccionDeComboYTexto() {
        JComboBox<String> combo = new JComboBox<>(new String[] { "Pendiente", "Entregado" });
        combo.setSelectedIndex(1);
        assertEquals("Entregado", TableCopySupport.comboText(combo));
        combo.setSelectedIndex(-1);
        assertEquals("", TableCopySupport.comboText(combo));

        TableCopySupport.install(combo);
        assertNotNull(combo.getComponentPopupMenu());

        JTextField field = new JTextField("Diseño de planes de estudio");
        field.setEditable(false);
        TableCopySupport.makeCopyable(field);
        assertNotNull(field.getComponentPopupMenu());
        assertEquals("Diseño de planes de estudio", TableCopySupport.textToCopy(field));
        field.select(0, 6);
        assertEquals("Diseño", TableCopySupport.textToCopy(field));
        assertFalse(field.isEditable());
    }

    @Test
    void testCtrlCDejaElTextoEnElPortapapeles() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        JTable table = tablaDePrueba();
        TableCopySupport.install(table);
        table.changeSelection(1, 0, false, false);
        table.getActionMap().get(TableCopySupport.COPY_ACTION_KEY)
                .actionPerformed(new ActionEvent(table, ActionEvent.ACTION_PERFORMED, "copy"));
        assertEquals("Ponencia", portapapeles());

        JTextArea area = new JTextArea("Definición PEDPD");
        TableCopySupport.makeCopyable(area);
        TableCopySupport.copyToClipboard(TableCopySupport.textToCopy(area));
        assertEquals("Definición PEDPD", portapapeles());
    }

    private static String portapapeles() throws Exception {
        return (String) Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
    }
}
