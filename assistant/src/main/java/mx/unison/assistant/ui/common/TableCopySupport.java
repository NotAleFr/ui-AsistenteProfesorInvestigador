package mx.unison.assistant.ui.common;

import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.JTextComponent;

/** Selección y copia de texto en tablas, combos y campos de solo lectura (RF-29). */
public class TableCopySupport {

    static final String COPY_ACTION_KEY = "copiarTexto";
    private static final KeyStroke COPY_SHORTCUT = KeyStroke.getKeyStroke(KeyEvent.VK_C,
            GraphicsEnvironment.isHeadless() ? InputEvent.CTRL_DOWN_MASK
                    : Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());

    private TableCopySupport() {
    }

    public static void install(JTable table) {
        table.getInputMap(JComponent.WHEN_FOCUSED).put(COPY_SHORTCUT, COPY_ACTION_KEY);
        table.getActionMap().put(COPY_ACTION_KEY, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                copyToClipboard(selectionText(table));
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                showTableMenuIfPopup(table, e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                showTableMenuIfPopup(table, e);
            }
        });
    }

    public static void install(JComboBox<?> combo) {
        combo.getInputMap(JComponent.WHEN_FOCUSED).put(COPY_SHORTCUT, COPY_ACTION_KEY);
        combo.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(COPY_SHORTCUT, COPY_ACTION_KEY);
        combo.getActionMap().put(COPY_ACTION_KEY, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                copyToClipboard(comboText(combo));
            }
        });
        JPopupMenu menu = new JPopupMenu();
        menu.add(menuItem("Copiar selección", () -> copyToClipboard(comboText(combo))));
        menu.add(menuItem("Seleccionar texto", () -> showText(combo, "Texto seleccionado", comboText(combo))));
        combo.setComponentPopupMenu(menu);
        // El botón de la flecha también abre el menú
        for (Component child : combo.getComponents()) {
            if (child instanceof JComponent component) {
                component.setInheritsPopupMenu(true);
            }
        }
    }

    public static void makeCopyable(JTextComponent textComponent) {
        textComponent.setFocusable(true);
        JPopupMenu menu = new JPopupMenu();
        menu.add(menuItem("Copiar", () -> copyToClipboard(textToCopy(textComponent))));
        menu.add(menuItem("Seleccionar todo", () -> {
            textComponent.requestFocusInWindow();
            textComponent.selectAll();
        }));
        textComponent.setComponentPopupMenu(menu);
    }

    static String cellText(JTable table, int viewRow, int viewColumn) {
        Object value = table.getValueAt(viewRow, viewColumn);
        return value == null ? "" : value.toString();
    }

    static String rowText(JTable table, int viewRow) {
        StringBuilder text = new StringBuilder();
        for (int column = 0; column < table.getColumnCount(); column++) {
            if (column > 0) {
                text.append('\t');
            }
            text.append(cellText(table, viewRow, column));
        }
        return text.toString();
    }

    // Con varias filas elegidas copia las filas; con una sola, la celda activa
    static String selectionText(JTable table) {
        int[] selectedRows = table.getSelectedRows();
        if (selectedRows.length > 1) {
            StringBuilder text = new StringBuilder();
            for (int index = 0; index < selectedRows.length; index++) {
                if (index > 0) {
                    text.append('\n');
                }
                text.append(rowText(table, selectedRows[index]));
            }
            return text.toString();
        }
        if (selectedRows.length == 0) {
            return "";
        }
        int row = selectedRows[0];
        int column = table.getColumnModel().getSelectionModel().getLeadSelectionIndex();
        if (column < 0 || column >= table.getColumnCount()) {
            return rowText(table, row);
        }
        return cellText(table, row, column);
    }

    static String comboText(JComboBox<?> combo) {
        Object selected = combo.getSelectedItem();
        return selected == null ? "" : selected.toString();
    }

    static String textToCopy(JTextComponent textComponent) {
        String selected = textComponent.getSelectedText();
        if (selected != null && !selected.isEmpty()) {
            return selected;
        }
        Document document = textComponent.getDocument();
        try {
            return document.getText(0, document.getLength());
        } catch (BadLocationException e) {
            throw new IllegalStateException(e);
        }
    }

    static void copyToClipboard(String text) {
        if (text == null || text.isEmpty() || GraphicsEnvironment.isHeadless()) {
            return;
        }
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
    }

    private static void showTableMenuIfPopup(JTable table, MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        Point point = e.getPoint();
        int row = table.rowAtPoint(point);
        int column = table.columnAtPoint(point);
        if (row < 0 || column < 0) {
            return;
        }
        // Solo cambia la selección si la fila no estaba elegida, para no perder una selección múltiple
        if (!table.isRowSelected(row)) {
            table.changeSelection(row, column, false, false);
        }
        tableMenu(table, row, column).show(table, point.x, point.y);
    }

    static JPopupMenu tableMenu(JTable table, int row, int column) {
        JPopupMenu menu = new JPopupMenu();
        menu.add(menuItem("Copiar celda", () -> copyToClipboard(cellText(table, row, column))));
        menu.add(menuItem("Copiar fila", () -> copyToClipboard(rowText(table, row))));
        return menu;
    }

    private static void showText(JComponent source, String title, String text) {
        JTextArea area = new JTextArea(text, 4, 40);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        makeCopyable(area);

        Window owner = SwingUtilities.getWindowAncestor(source);
        JDialog dialog = new JDialog(owner, title, JDialog.ModalityType.MODELESS);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.add(new JScrollPane(area));
        dialog.pack();
        dialog.setLocationRelativeTo(source);
        dialog.setVisible(true);
        area.requestFocusInWindow();
        area.selectAll();
    }

    private static JMenuItem menuItem(String text, Runnable action) {
        JMenuItem item = new JMenuItem(text);
        item.addActionListener(e -> action.run());
        return item;
    }
}
