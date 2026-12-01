package mx.unison.assistant.ui.common;

import java.awt.*;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;

// Bloque de una categoría en Plan Académico: barra de color + tabla.
// Las acciones sobre la selección (Editar, Mover, Eliminar) están en la barra compartida de la vista.
public class CategorySection extends JPanel {

    String categoryName;
    DefaultTableModel model;
    JTable table;

    public CategorySection(String categoryName, Color bannerColor, Runnable onSelectionChanged) {
        this.categoryName = categoryName;

        setLayout(new BorderLayout());
        setOpaque(false);
        setAlignmentX(Component.LEFT_ALIGNMENT);

        add(createBanner(categoryName, bannerColor), BorderLayout.NORTH);
        add(createTableBox(onSelectionChanged), BorderLayout.CENTER);
    }

    private JPanel createBanner(String name, Color color) {
        JPanel banner = new JPanel(new BorderLayout());
        banner.setBackground(color);
        banner.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        banner.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));

        JLabel title = new JLabel(name);
        title.setForeground(Color.WHITE);
        title.putClientProperty("FlatLaf.style", "font: bold, size: 13");
        banner.add(title, BorderLayout.WEST);
        return banner;
    }

    private JPanel createTableBox(Runnable onSelectionChanged) {
        // Columnas de RF-03
        String[] columns = { "Título", "Tipo de actividad", "Periodo", "Descripción" };
        model = new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };

        table = new JTable(model);
        table.setRowSelectionAllowed(true);
        // Varias filas para "Mover a otro plan" (RF-26)
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, Ui.tooltipCellRenderer());
        TableCopySupport.install(table);
        if (onSelectionChanged != null) {
            table.getSelectionModel().addListSelectionListener(e -> {
                if (!e.getValueIsAdjusting()) {
                    onSelectionChanged.run();
                }
            });
        }

        JPanel box = new JPanel(new BorderLayout());
        box.setBackground(Color.WHITE);
        box.setBorder(Ui.lineBorder());
        box.add(table.getTableHeader(), BorderLayout.NORTH);
        box.add(table, BorderLayout.CENTER);
        return box;
    }

    // Agrega un registro con las columnas de RF-03
    public void addRow(String title, String type, String period, String description) {
        model.addRow(new Object[] { title, type, period, description });
    }

    public int[] getSelectedRows() {
        return table.getSelectedRows();
    }

    public DefaultTableModel getModel() {
        return model;
    }

    public String getCategoryName() {
        return categoryName;
    }
}
