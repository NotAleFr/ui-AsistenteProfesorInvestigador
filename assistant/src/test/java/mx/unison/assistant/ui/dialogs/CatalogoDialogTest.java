package mx.unison.assistant.ui.dialogs;

import static org.junit.jupiter.api.Assertions.*;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import java.awt.GraphicsEnvironment;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import javax.swing.DefaultCellEditor;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.model.Categoria;
import mx.unison.assistant.model.TipoEvidencia;
import mx.unison.assistant.service.AppServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CatalogoDialogTest {

    private static final int TIPO_PONENCIA = 42;

    @TempDir
    Path tempDir;

    private AppServices services;

    @BeforeEach
    void setUp() {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        DatabaseConnection.setDbFilePath(tempDir.resolve("test_ui_catalogo.db").toString());
        services = new AppServices();
    }

    @AfterEach
    void tearDown() {
        DatabaseConnection.setDbFilePath(null);
    }

    @Test
    void testArbolCargaCategoriasYTiposYElBuscadorFiltra() throws Exception {
        int totalTipos = services.catalogo.getAllTypes().size();
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            CatalogoDialog dialog = new CatalogoDialog(null, services);
            assertEquals(5, dialog.rootNode.getChildCount());
            assertEquals(totalTipos, contarTipos(dialog));
            assertEquals(CatalogoDialog.EMPTY_CARD, dialog.visibleCard);
            assertFalse(dialog.unsavedLabel.isVisible());

            dialog.searchField.setText("i.2.5.2");
            assertEquals(1, dialog.rootNode.getChildCount());
            assertEquals(1, contarTipos(dialog));

            // Si la categoría coincide se muestran todos sus tipos
            dialog.searchField.setText("Tutoría");
            assertEquals(1, dialog.rootNode.getChildCount());
            assertTrue(contarTipos(dialog) > 1);

            dialog.searchField.setText("");
            assertEquals(5, dialog.rootNode.getChildCount());
            dialog.dispose();
        });
    }

    @Test
    void testElegirTipoMuestraDetalleOpcionesYAcreditaciones() throws Exception {
        int opcionesPonencia = services.catalogo.getOptions(TIPO_PONENCIA).size();
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            CatalogoDialog dialog = new CatalogoDialog(null, services);
            TipoEvidencia ponencia = new TipoEvidencia();
            ponencia.setIdTipoEvidencia(TIPO_PONENCIA);
            dialog.selectNodeFor(ponencia);
            dialog.fillTypeForm(tipoDelArbol(dialog, TIPO_PONENCIA));

            assertEquals(CatalogoDialog.TYPE_CARD, dialog.visibleCard);
            assertEquals("I.2.5.2", dialog.typeKeyField.getText());
            assertEquals(opcionesPonencia, dialog.optionsModel.getRowCount());
            assertEquals(1, dialog.optionsModel.getValueAt(0, 2));
            assertEquals(List.of(1, 2, 3, 4), CatalogoDialog.checkedAccreditationIds(dialog.typeAccreditationChecks));
            assertEquals("En uso: 0 registros", dialog.typeUsageBadge.getText());
            assertFalse(dialog.dirty);

            // Mover una opción marca cambios sin guardar
            dialog.optionsTable.setRowSelectionInterval(0, 0);
            dialog.onMoveOption(1);
            assertTrue(dialog.dirty);
            assertTrue(dialog.unsavedLabel.isVisible());
            assertEquals(1, dialog.optionsModel.getValueAt(0, 2));
            assertEquals(2, dialog.optionsModel.getValueAt(1, 2));

            dialog.dispose();
        });
    }

    @Test
    void testAccionesDelArbolCabenYElPieSoloOfreceGuardar() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            CatalogoDialog dialog = new CatalogoDialog(null, services);
            try {
                dialog.addNotify();
                dialog.validate();
                var layout = (java.awt.BorderLayout) dialog.getContentPane().getLayout();
                var split = (javax.swing.JSplitPane) layout.getLayoutComponent(java.awt.BorderLayout.CENTER);
                var treePanel = (javax.swing.JPanel) split.getLeftComponent();
                var actions = (javax.swing.JPanel) ((java.awt.BorderLayout) treePanel.getLayout())
                        .getLayoutComponent(java.awt.BorderLayout.SOUTH);
                assertEquals(List.of("+ Categoría", "+ Tipo", "Eliminar"), java.util.Arrays.stream(actions.getComponents())
                        .map(component -> ((javax.swing.JButton) component).getText()).toList());
                for (java.awt.Component button : actions.getComponents()) {
                    assertTrue(button.getWidth() >= button.getPreferredSize().width,
                            ((javax.swing.JButton) button).getText() + " tiene ancho " + button.getWidth());
                }
                var footer = (javax.swing.JPanel) layout.getLayoutComponent(java.awt.BorderLayout.SOUTH);
                var footerButtons = (javax.swing.JPanel) ((java.awt.BorderLayout) footer.getLayout())
                        .getLayoutComponent(java.awt.BorderLayout.EAST);
                assertArrayEquals(new java.awt.Component[] {dialog.saveButton}, footerButtons.getComponents());
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    void testGuardarCategoriaNuevaLaAgregaAlArbol() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            CatalogoDialog dialog = new CatalogoDialog(null, services);
            dialog.onNewCategory();
            assertEquals(CatalogoDialog.CATEGORY_CARD, dialog.visibleCard);
            assertTrue(dialog.dirty);

            dialog.categoryKeyField.setText("X.1");
            dialog.categoryNameField.setText("Divulgación");
            dialog.onSaveNode();

            assertFalse(dialog.dirty);
            assertTrue(dialog.hasSavedChanges());
            assertEquals(6, dialog.rootNode.getChildCount());
            assertTrue(dialog.editingCategory.getIdCategoria() > 0);
            dialog.dispose();
        });
        List<Categoria> categorias = services.catalogo.getCategories();
        assertEquals("Divulgación", categorias.get(categorias.size() - 1).getNombreCategoria());
    }

    @Test
    void guardarSeDetieneSiElEditorRechazaElValor() throws Exception {
        String originalOptionName = services.catalogo.getOptions(TIPO_PONENCIA).getFirst().getNombreOpcion();
        SwingUtilities.invokeAndWait(() -> {
            prepararTema();
            StringBuilder warning = new StringBuilder();
            CatalogoDialog dialog = new CatalogoDialog(null, services) {
                @Override
                void showWarning(String message) {
                    warning.append(message);
                }
            };
            try {
                dialog.fillTypeForm(tipoDelArbol(dialog, TIPO_PONENCIA));
                dialog.typeNameField.setText("Cambio pendiente");
                dialog.optionsTable.getColumnModel().getColumn(0).setCellEditor(
                        new DefaultCellEditor(new JTextField()) {
                            @Override
                            public boolean stopCellEditing() {
                                return false;
                            }
                        });
                assertTrue(dialog.optionsTable.editCellAt(0, 0));
                ((JTextField) dialog.optionsTable.getEditorComponent()).setText("Valor rechazado");

                dialog.saveButton.doClick();

                assertTrue(dialog.optionsTable.isEditing());
                assertFalse(dialog.hasSavedChanges());
                assertTrue(dialog.dirty);
                assertEquals("Corrige el valor de la opción en edición antes de guardar.", warning.toString());
            } finally {
                dialog.dispose();
            }
        });
        assertEquals(originalOptionName, services.catalogo.getOptions(TIPO_PONENCIA).getFirst().getNombreOpcion());
        assertNotEquals("Cambio pendiente", services.catalogo.getAllTypes().stream()
                .filter(type -> type.getIdTipoEvidencia() == TIPO_PONENCIA).findFirst().orElseThrow()
                .getNombreTipoEvidencia());
    }

    @Test
    void falloAlCargarAcreditacionesBloqueaEscrituras() throws Exception {
        probarCargaIncompleta("Acreditacion", true);
    }

    @Test
    void falloAlCargarReglasBloqueaEscrituras() throws Exception {
        probarCargaIncompleta("TipoAcreditacionPermitida", false);
    }

    private void probarCargaIncompleta(String table, boolean missingCatalog) throws Exception {
        try (Connection conn = DatabaseConnection.getConnection(); Statement statement = conn.createStatement()) {
            statement.executeUpdate("ALTER TABLE " + table + " RENAME TO AcreditacionesPrueba");
            try {
                SwingUtilities.invokeAndWait(() -> {
                    prepararTema();
                    CatalogoDialog dialog = new CatalogoDialog(null, services) {
                        @Override
                        void showError(String message) {}
                    };
                    try {
                        TipoEvidencia type = tipoDelArbol(dialog, TIPO_PONENCIA);
                        Categoria category = dialog.categories.stream()
                                .filter(item -> item.getIdCategoria() == type.getIdCategoria())
                                .findFirst().orElseThrow();
                        dialog.fillCategoryForm(category);
                        assertFalse(dialog.applyToCategoryButton.isEnabled());
                        assertFalse(dialog.saveButton.isEnabled());
                        dialog.applyToCategoryButton.doClick();

                        dialog.fillTypeForm(type);
                        assertFalse(dialog.saveButton.isEnabled());
                        dialog.saveButton.doClick();
                        assertFalse(dialog.hasSavedChanges());

                        dialog.onNewCategory();
                        assertEquals(!missingCatalog, dialog.saveButton.isEnabled());
                    } finally {
                        dialog.dispose();
                    }
                });
            } finally {
                statement.executeUpdate("ALTER TABLE AcreditacionesPrueba RENAME TO " + table);
            }
        }
        assertEquals(List.of(1, 2, 3, 4), services.catalogo.findAllowedAccreditations(TIPO_PONENCIA).stream()
                .map(accreditation -> accreditation.getIdAcreditacion()).toList());
    }

    private static int contarTipos(CatalogoDialog dialog) {
        int total = 0;
        for (int index = 0; index < dialog.rootNode.getChildCount(); index++) {
            total += dialog.rootNode.getChildAt(index).getChildCount();
        }
        return total;
    }

    private static TipoEvidencia tipoDelArbol(CatalogoDialog dialog, int idTipo) {
        for (int category = 0; category < dialog.rootNode.getChildCount(); category++) {
            DefaultMutableTreeNode categoryNode = (DefaultMutableTreeNode) dialog.rootNode.getChildAt(category);
            for (int type = 0; type < categoryNode.getChildCount(); type++) {
                Object userObject = ((DefaultMutableTreeNode) categoryNode.getChildAt(type)).getUserObject();
                if (((TipoEvidencia) userObject).getIdTipoEvidencia() == idTipo) {
                    return (TipoEvidencia) userObject;
                }
            }
        }
        fail("El tipo " + idTipo + " no está en el árbol");
        return null;
    }

    private void prepararTema() {
        FlatLaf.registerCustomDefaultsSource("theme");
        FlatLightLaf.setup();
    }
}
