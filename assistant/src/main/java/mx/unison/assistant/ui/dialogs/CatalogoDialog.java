package mx.unison.assistant.ui.dialogs;

import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import mx.unison.assistant.model.Acreditacion;
import mx.unison.assistant.model.Categoria;
import mx.unison.assistant.model.Opcion;
import mx.unison.assistant.model.TipoEvidencia;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.ui.common.StatusBadge;
import mx.unison.assistant.ui.common.TableCopySupport;
import mx.unison.assistant.ui.common.Ui;

// Mantenimiento del catálogo PEDPD (RF-28): árbol Categoría → Tipo a la izquierda y detalle a la derecha.
// Los cambios del formulario se guardan con "Guardar cambios"; eliminar y "Aplicar a todos los tipos"
// piden confirmación y se aplican al momento.
public class CatalogoDialog extends JDialog {

    static final String EMPTY_CARD = "vacio";
    static final String CATEGORY_CARD = "categoria";
    static final String TYPE_CARD = "tipo";
    static final String SEARCH_PLACEHOLDER = "Buscar clave o actividad...";
    static final String DISCARD_QUESTION = "Hay cambios sin guardar. ¿Deseas descartarlos?";
    private static final String[] OPTION_COLUMNS = { "Nombre de la opción", "Puntaje", "Orden" };
    private static final int OPTION_NAME_COLUMN = 0;
    private static final int OPTION_SCORE_COLUMN = 1;
    private static final int OPTION_ORDER_COLUMN = 2;

    final AppServices services;

    List<Categoria> categories = new ArrayList<>();
    List<TipoEvidencia> allTypes = new ArrayList<>();
    List<Acreditacion> accreditations = new ArrayList<>();

    JTextField searchField = new JTextField();
    DefaultMutableTreeNode rootNode = new DefaultMutableTreeNode("Catálogo PEDPD");
    DefaultTreeModel treeModel = new DefaultTreeModel(rootNode);
    JTree tree = new JTree(treeModel);
    JButton deleteNodeButton;

    CardLayout detailCards = new CardLayout();
    JPanel detailPanel = new JPanel(detailCards);
    String visibleCard = EMPTY_CARD;

    // Formulario de categoría
    JTextField categoryKeyField = new JTextField();
    JTextField categoryNameField = new JTextField();
    JTextArea categoryDefinitionArea = new JTextArea(4, 20);
    StatusBadge categoryUsageBadge = usageBadge();
    List<JCheckBox> categoryAccreditationChecks = new ArrayList<>();
    JButton applyToCategoryButton;
    JButton saveButton;

    // Formulario de tipo de actividad
    JTextField typeKeyField = new JTextField();
    JTextField typeNameField = new JTextField();
    JTextField typeMaxScoreField = new JTextField();
    JTextArea typeDefinitionArea = new JTextArea(3, 20);
    JTextArea typeAccreditationContentArea = new JTextArea(3, 20);
    StatusBadge typeUsageBadge = usageBadge();
    List<JCheckBox> typeAccreditationChecks = new ArrayList<>();
    DefaultTableModel optionsModel;
    JTable optionsTable;
    List<Integer> optionRowIds = new ArrayList<>();
    List<Integer> removedOptionIds = new ArrayList<>();

    JLabel unsavedLabel = new JLabel("●  Cambios sin guardar");

    Categoria editingCategory;
    TipoEvidencia editingType;
    boolean dirty = false;
    boolean changesSaved = false;
    private boolean accreditationCatalogLoaded;
    private boolean formLoaded;
    private boolean loadingForm;
    private boolean ignoreTreeSelection = false;

    public CatalogoDialog(Window owner, AppServices services) {
        super(owner, "Catálogo PEDPD", ModalityType.APPLICATION_MODAL);
        this.services = services;

        setLayout(new BorderLayout());
        setSize(1040, 680);
        setMinimumSize(new Dimension(900, 600));
        setLocationRelativeTo(owner);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                onClose();
            }
        });

        try {
            accreditations = services.catalogo.getAccreditations();
            accreditationCatalogLoaded = true;
        } catch (SQLException e) {
            e.printStackTrace();
            showError("No se pudieron cargar las acreditaciones.");
        }

        add(createHeader(), BorderLayout.NORTH);
        add(createSplitPane(), BorderLayout.CENTER);
        add(createFooter(), BorderLayout.SOUTH);

        loadTree();
        showCard(EMPTY_CARD);
        setDirty(false);
    }

    public boolean hasSavedChanges() {
        return changesSaved;
    }

    // ---------- Armado de la ventana ----------

    private JPanel createHeader() {
        JPanel header = new JPanel(new BorderLayout(16, 0));
        header.setBackground(Color.WHITE);
        header.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, UIManager.getColor("Panel.borderColor")),
            BorderFactory.createEmptyBorder(16, 24, 16, 24)
        ));

        JLabel title = new JLabel("Catálogo PEDPD");
        title.putClientProperty("FlatLaf.styleClass", "h1");

        searchField.putClientProperty("JTextField.placeholderText", SEARCH_PLACEHOLDER);
        searchField.setPreferredSize(new Dimension(260, 34));
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applySearch();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applySearch();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applySearch();
            }
        });

        header.add(title, BorderLayout.WEST);
        header.add(searchField, BorderLayout.EAST);
        return header;
    }

    private JSplitPane createSplitPane() {
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, createTreePanel(), createDetailScroll());
        split.setDividerLocation(split.getLeftComponent().getMinimumSize().width);
        split.setBorder(null);
        return split;
    }

    private JPanel createTreePanel() {
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new CatalogTreeRenderer());
        tree.setRowHeight(26);
        tree.addTreeSelectionListener(e -> onTreeSelectionChanged(e.getOldLeadSelectionPath()));

        JScrollPane treeScroll = new JScrollPane(tree);
        treeScroll.setBorder(BorderFactory.createEmptyBorder());

        deleteNodeButton = Ui.secondaryButton("Eliminar", () -> onDeleteNode());
        JPanel buttons = new JPanel(new GridLayout(1, 3, 8, 0));
        buttons.setOpaque(false);
        buttons.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        buttons.add(Ui.secondaryButton("+ Categoría", () -> onNewCategory()));
        buttons.add(Ui.secondaryButton("+ Tipo", () -> onNewType()));
        buttons.add(deleteNodeButton);

        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(UIManager.getColor("Panel.background"));
        panel.add(treeScroll, BorderLayout.CENTER);
        panel.add(buttons, BorderLayout.SOUTH);
        panel.setMinimumSize(new Dimension(Math.max(310, buttons.getPreferredSize().width), 0));
        return panel;
    }

    private JScrollPane createDetailScroll() {
        JLabel emptyLabel = new JLabel("Elige una categoría o un tipo de actividad del árbol.");
        emptyLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
        JPanel emptyPanel = new JPanel(new GridBagLayout());
        emptyPanel.setBackground(Color.WHITE);
        emptyPanel.add(emptyLabel);

        detailPanel.add(emptyPanel, EMPTY_CARD);
        detailPanel.add(createCategoryForm(), CATEGORY_CARD);
        detailPanel.add(createTypeForm(), TYPE_CARD);

        JScrollPane scroll = new JScrollPane(detailPanel);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    private JPanel createCategoryForm() {
        JPanel form = formPanel();
        GridBagConstraints c = formConstraints();

        addFormTitle(form, c, "Categoría", categoryUsageBadge);

        JPanel keyAndName = new JPanel(new GridBagLayout());
        keyAndName.setOpaque(false);
        addInRow(keyAndName, Ui.field("Clave", categoryKeyField), 0, 0.25);
        addInRow(keyAndName, Ui.field("Nombre", categoryNameField), 1, 0.75);
        addFullRow(form, c, keyAndName);

        addFullRow(form, c, noteField("Definición", categoryDefinitionArea, 90));

        JLabel accreditationTitle = sectionLabel("Acreditaciones permitidas para toda la categoría");
        addFullRow(form, c, accreditationTitle);
        JPanel checks = accreditationChecksPanel(categoryAccreditationChecks, false);
        applyToCategoryButton = Ui.secondaryButton("Aplicar a todos los tipos", () -> onApplyToCategory());
        checks.add(Box.createHorizontalStrut(12));
        checks.add(applyToCategoryButton);
        addFullRow(form, c, checks);

        JLabel hint = new JLabel("Reemplaza las acreditaciones de todos los tipos de actividad de esta categoría.");
        hint.setForeground(UIManager.getColor("Text.secondaryForeground"));
        addFullRow(form, c, hint);

        addFiller(form, c);
        watchForChanges(categoryKeyField, categoryNameField, categoryDefinitionArea);
        return form;
    }

    private JPanel createTypeForm() {
        JPanel form = formPanel();
        GridBagConstraints c = formConstraints();

        addFormTitle(form, c, "Tipo de actividad", typeUsageBadge);

        JPanel keyNameScore = new JPanel(new GridBagLayout());
        keyNameScore.setOpaque(false);
        addInRow(keyNameScore, Ui.field("Clave", typeKeyField), 0, 0.2);
        addInRow(keyNameScore, Ui.field("Nombre", typeNameField), 1, 0.65);
        addInRow(keyNameScore, Ui.field("Puntaje máx.", typeMaxScoreField), 2, 0.15);
        addFullRow(form, c, keyNameScore);

        addFullRow(form, c, noteField("Definición", typeDefinitionArea, 70));
        addFullRow(form, c, noteField("Contenido de acreditación", typeAccreditationContentArea, 70));

        JLabel accreditationTitle = new JLabel("Acreditaciones permitidas (dejar vacío para ocultar Acreditación en Seguimiento)");
        accreditationTitle.setForeground(UIManager.getColor("Text.secondaryForeground"));
        addFullRow(form, c, accreditationTitle);
        addFullRow(form, c, accreditationChecksPanel(typeAccreditationChecks, true));

        addFullRow(form, c, createOptionsHeader());
        addFullRow(form, c, createOptionsTable());

        addFiller(form, c);
        watchForChanges(typeKeyField, typeNameField, typeMaxScoreField, typeDefinitionArea, typeAccreditationContentArea);
        return form;
    }

    private JPanel createOptionsHeader() {
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(sectionLabel("Opciones / Criterios de puntaje"), BorderLayout.WEST);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(Ui.secondaryButton("+ Opción", () -> onAddOption()));
        buttons.add(Ui.secondaryButton("↑", () -> onMoveOption(-1)));
        buttons.add(Ui.secondaryButton("↓", () -> onMoveOption(1)));
        buttons.add(Ui.dangerOutlineButton("Eliminar", () -> onRemoveOption()));
        header.add(buttons, BorderLayout.EAST);
        return header;
    }

    private JPanel createOptionsTable() {
        optionsModel = new DefaultTableModel(OPTION_COLUMNS, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return column != OPTION_ORDER_COLUMN;
            }
        };
        optionsModel.addTableModelListener(e -> {
            if (!loadingForm) {
                setDirty(true);
            }
        });

        optionsTable = new JTable(optionsModel);
        optionsTable.getTableHeader().setReorderingAllowed(false);
        optionsTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        optionsTable.setRowHeight(32);
        optionsTable.getColumnModel().getColumn(OPTION_NAME_COLUMN).setPreferredWidth(420);
        optionsTable.getColumnModel().getColumn(OPTION_SCORE_COLUMN).setPreferredWidth(80);
        optionsTable.getColumnModel().getColumn(OPTION_ORDER_COLUMN).setPreferredWidth(60);
        TableCopySupport.install(optionsTable);

        JPanel box = new JPanel(new BorderLayout());
        box.setBackground(Color.WHITE);
        box.setBorder(Ui.lineBorder());
        box.add(optionsTable.getTableHeader(), BorderLayout.NORTH);
        box.add(optionsTable, BorderLayout.CENTER);
        return box;
    }

    private JPanel createFooter() {
        unsavedLabel.setForeground(new Color(0xB07D2B));
        unsavedLabel.putClientProperty("FlatLaf.style", "font: semibold");

        JPanel footer = new JPanel(new BorderLayout());
        footer.setBackground(Color.WHITE);
        footer.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 0, 0, UIManager.getColor("Panel.borderColor")),
            BorderFactory.createEmptyBorder(12, 24, 12, 24)
        ));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 0));
        buttons.setOpaque(false);
        saveButton = Ui.primaryButton("Guardar cambios", this::onSaveNode);
        buttons.add(saveButton);

        footer.add(unsavedLabel, BorderLayout.WEST);
        footer.add(buttons, BorderLayout.EAST);
        return footer;
    }

    // ---------- Árbol ----------

    void loadTree() {
        try {
            categories = services.catalogo.getCategories();
            allTypes = services.catalogo.getAllTypes();
        } catch (SQLException e) {
            e.printStackTrace();
            showError("No se pudo cargar el catálogo.");
        }
        rebuildTree();
    }

    private void applySearch() {
        Object selected = selectedUserObject();
        rebuildTree();
        if (selected != null) {
            selectNodeFor(selected);
        }
    }

    private void rebuildTree() {
        String filter = searchField.getText().trim().toLowerCase();
        ignoreTreeSelection = true;
        rootNode.removeAllChildren();
        for (Categoria category : categories) {
            boolean categoryMatches = matches(filter, category.getClaveCategoria(), category.getNombreCategoria());
            DefaultMutableTreeNode categoryNode = new DefaultMutableTreeNode(category);
            for (TipoEvidencia type : allTypes) {
                if (type.getIdCategoria() != category.getIdCategoria()) {
                    continue;
                }
                if (categoryMatches || matches(filter, type.getClaveTipoEvidencia(), type.getNombreTipoEvidencia())) {
                    categoryNode.add(new DefaultMutableTreeNode(type));
                }
            }
            if (categoryMatches || categoryNode.getChildCount() > 0) {
                rootNode.add(categoryNode);
            }
        }
        treeModel.reload();
        if (!filter.isEmpty()) {
            for (int row = 0; row < tree.getRowCount(); row++) {
                tree.expandRow(row);
            }
        }
        ignoreTreeSelection = false;
    }

    private static boolean matches(String filter, String key, String name) {
        if (filter.isEmpty()) {
            return true;
        }
        return (key != null && key.toLowerCase().contains(filter))
                || (name != null && name.toLowerCase().contains(filter));
    }

    // Selecciona el nodo de una categoría o tipo (comparando por ID) sin preguntar por cambios
    void selectNodeFor(Object userObject) {
        Enumeration<?> nodes = rootNode.breadthFirstEnumeration();
        while (nodes.hasMoreElements()) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) nodes.nextElement();
            if (userObject.equals(node.getUserObject())) {
                TreePath path = new TreePath(node.getPath());
                ignoreTreeSelection = true;
                tree.setSelectionPath(path);
                tree.scrollPathToVisible(path);
                ignoreTreeSelection = false;
                return;
            }
        }
    }

    private Object selectedUserObject() {
        TreePath path = tree.getSelectionPath();
        if (path == null) {
            return null;
        }
        return ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
    }

    private void onTreeSelectionChanged(TreePath previousPath) {
        if (ignoreTreeSelection) {
            return;
        }
        if (!confirmDiscardChanges()) {
            // Regresa a la selección anterior sin perder lo escrito
            ignoreTreeSelection = true;
            tree.setSelectionPath(previousPath);
            ignoreTreeSelection = false;
            return;
        }
        showSelectedNode();
    }

    private void showSelectedNode() {
        Object selected = selectedUserObject();
        if (selected instanceof Categoria) {
            fillCategoryForm((Categoria) selected);
        } else if (selected instanceof TipoEvidencia) {
            fillTypeForm((TipoEvidencia) selected);
        } else {
            cancelOptionEditing();
            editingCategory = null;
            editingType = null;
            showCard(EMPTY_CARD);
            setDirty(false);
        }
    }

    // ---------- Formularios ----------

    void fillCategoryForm(Categoria category) {
        cancelOptionEditing();
        loadingForm = true;
        editingCategory = category;
        editingType = null;
        categoryKeyField.setText(category.getClaveCategoria());
        categoryNameField.setText(category.getNombreCategoria());
        categoryDefinitionArea.setText(category.getDefinicionCategoria());
        categoryDefinitionArea.setCaretPosition(0);

        boolean saved = category.getIdCategoria() > 0;
        formLoaded = false;
        List<Integer> sharedAccreditationIds = List.of();
        try {
            int usage = saved ? services.catalogo.countRecordsByCategory(category.getIdCategoria()) : 0;
            categoryUsageBadge.setText(usageText(usage));
            if (saved && accreditationCatalogLoaded) {
                sharedAccreditationIds = accreditationsSharedByAllTypes(category.getIdCategoria());
            }
            formLoaded = accreditationCatalogLoaded;
        } catch (SQLException e) {
            e.printStackTrace();
            showError("No se pudo cargar el detalle de la categoría.");
        }
        checkAccreditations(categoryAccreditationChecks, sharedAccreditationIds);
        loadingForm = false;
        showCard(CATEGORY_CARD);
        setDirty(!saved);
    }

    void fillTypeForm(TipoEvidencia type) {
        cancelOptionEditing();
        loadingForm = true;
        editingType = type;
        editingCategory = null;
        typeKeyField.setText(type.getClaveTipoEvidencia());
        typeNameField.setText(type.getNombreTipoEvidencia());
        typeMaxScoreField.setText(formatScore(type.getPuntajeMaximo()));
        typeDefinitionArea.setText(type.getDefinicionTipoEvidencia());
        typeDefinitionArea.setCaretPosition(0);
        typeAccreditationContentArea.setText(type.getContenidoAcreditacion());
        typeAccreditationContentArea.setCaretPosition(0);

        optionsModel.setRowCount(0);
        optionRowIds.clear();
        removedOptionIds.clear();
        List<Integer> allowedIds = List.of();
        formLoaded = false;
        boolean saved = type.getIdTipoEvidencia() > 0;
        try {
            int usage = saved ? services.catalogo.countRecordsByType(type.getIdTipoEvidencia()) : 0;
            typeUsageBadge.setText(usageText(usage));
            if (saved) {
                if (accreditationCatalogLoaded) {
                    allowedIds = allowedAccreditationIds(type.getIdTipoEvidencia());
                }
                for (Opcion option : services.catalogo.getOptions(type.getIdTipoEvidencia())) {
                    optionsModel.addRow(new Object[] {
                        option.getNombreOpcion(), formatScore(option.getPuntajeOpcion()), option.getOrdenOpcion()
                    });
                    optionRowIds.add(option.getIdOpcion());
                }
            }
            formLoaded = accreditationCatalogLoaded;
        } catch (SQLException e) {
            e.printStackTrace();
            showError("No se pudo cargar el detalle del tipo de actividad.");
        }
        checkAccreditations(typeAccreditationChecks, allowedIds);
        loadingForm = false;
        showCard(TYPE_CARD);
        setDirty(!saved);
    }

    // Intersección de las acreditaciones permitidas de cada tipo.
    private List<Integer> accreditationsSharedByAllTypes(int idCategoria) throws SQLException {
        List<Integer> sharedIds = null;
        for (TipoEvidencia type : services.catalogo.getTypes(idCategoria)) {
            List<Integer> typeIds = allowedAccreditationIds(type.getIdTipoEvidencia());
            if (sharedIds == null) {
                sharedIds = typeIds;
            } else {
                sharedIds.retainAll(typeIds);
            }
        }
        return sharedIds == null ? List.of() : sharedIds;
    }

    private List<Integer> allowedAccreditationIds(int typeId) throws SQLException {
        List<Integer> accreditationIds = new ArrayList<>();
        for (Acreditacion accreditation : services.catalogo.findAllowedAccreditations(typeId)) {
            accreditationIds.add(accreditation.getIdAcreditacion());
        }
        return accreditationIds;
    }

    // ---------- Acciones ----------

    void onNewCategory() {
        if (!confirmDiscardChanges()) {
            return;
        }
        clearTreeSelection();
        fillCategoryForm(new Categoria(0, "", "", null));
        categoryKeyField.requestFocusInWindow();
    }

    void onNewType() {
        Integer idCategoria = selectedCategoryId();
        if (idCategoria == null) {
            Ui.info(this, "Catálogo PEDPD", "Elige primero en el árbol la categoría del nuevo tipo de actividad.");
            return;
        }
        if (!confirmDiscardChanges()) {
            return;
        }
        TipoEvidencia newType = new TipoEvidencia();
        newType.setIdCategoria(idCategoria);
        newType.setClaveTipoEvidencia("");
        newType.setNombreTipoEvidencia("");
        clearTreeSelection();
        fillTypeForm(newType);
        typeKeyField.requestFocusInWindow();
    }

    private Integer selectedCategoryId() {
        if (editingCategory != null && editingCategory.getIdCategoria() > 0) {
            return editingCategory.getIdCategoria();
        }
        if (editingType != null && editingType.getIdCategoria() > 0) {
            return editingType.getIdCategoria();
        }
        return null;
    }

    void onDeleteNode() {
        if (editingCategory != null && editingCategory.getIdCategoria() == 0
                || editingType != null && editingType.getIdTipoEvidencia() == 0) {
            // Rubro nuevo sin guardar: solo se descarta
            setDirty(false);
            showSelectedNode();
            return;
        }
        try {
            if (editingCategory != null) {
                String question = "¿Deseas eliminar la categoría \"" + editingCategory.getNombreCategoria()
                        + "\" con todos sus tipos de actividad y opciones?";
                if (Ui.confirm(this, question)) {
                    services.catalogo.deleteCategory(editingCategory.getIdCategoria());
                    afterStructureChange();
                }
            } else if (editingType != null) {
                String question = "¿Deseas eliminar el tipo de actividad \"" + editingType.getClaveTipoEvidencia()
                        + "\" con sus opciones?";
                if (Ui.confirm(this, question)) {
                    services.catalogo.deleteType(editingType.getIdTipoEvidencia());
                    afterStructureChange();
                }
            }
        } catch (IllegalStateException e) {
            showWarning(e.getMessage());
        } catch (SQLException e) {
            e.printStackTrace();
            showError("No se pudo eliminar el elemento del catálogo.");
        }
    }

    private void afterStructureChange() {
        cancelOptionEditing();
        changesSaved = true;
        clearTreeSelection();
        loadTree();
        editingCategory = null;
        editingType = null;
        showCard(EMPTY_CARD);
        setDirty(false);
    }

    void onApplyToCategory() {
        if (!canApplyToCategory()) {
            return;
        }
        List<Integer> chosenIds = checkedAccreditationIds(categoryAccreditationChecks);
        String detail = chosenIds.isEmpty()
                ? "Los tipos de actividad de esta categoría ya no usarán acreditación."
                : "Se reemplazarán las acreditaciones permitidas de todos los tipos de actividad de esta categoría.";
        if (!Ui.confirm(this, detail + "\n¿Deseas continuar?")) {
            return;
        }
        try {
            services.catalogo.applyAccreditationsToCategory(editingCategory.getIdCategoria(), chosenIds);
            changesSaved = true;
            Ui.info(this, "Catálogo PEDPD", "Acreditaciones aplicadas a todos los tipos de la categoría.");
        } catch (SQLException e) {
            e.printStackTrace();
            showError("No se pudieron aplicar las acreditaciones.");
        }
    }

    void onAddOption() {
        if (editingType == null || !stopOptionEditing()) {
            return;
        }
        optionsModel.addRow(new Object[] { "Nueva opción", "0", optionsModel.getRowCount() + 1 });
        optionRowIds.add(0);
        int newRow = optionsModel.getRowCount() - 1;
        optionsTable.setRowSelectionInterval(newRow, newRow);
        optionsTable.editCellAt(newRow, OPTION_NAME_COLUMN);
    }

    void onMoveOption(int direction) {
        if (!stopOptionEditing()) {
            return;
        }
        int row = optionsTable.getSelectedRow();
        int target = row + direction;
        if (row < 0 || target < 0 || target >= optionsModel.getRowCount()) {
            return;
        }
        optionsModel.moveRow(row, row, target);
        Integer movedId = optionRowIds.remove(row);
        optionRowIds.add(target, movedId);
        renumberOptions();
        optionsTable.setRowSelectionInterval(target, target);
        setDirty(true);
    }

    void onRemoveOption() {
        if (!stopOptionEditing()) {
            return;
        }
        int row = optionsTable.getSelectedRow();
        if (row < 0) {
            return;
        }
        int optionId = optionRowIds.remove(row);
        if (optionId > 0) {
            removedOptionIds.add(optionId);
        }
        optionsModel.removeRow(row);
        renumberOptions();
        setDirty(true);
    }

    private void renumberOptions() {
        for (int row = 0; row < optionsModel.getRowCount(); row++) {
            optionsModel.setValueAt(row + 1, row, OPTION_ORDER_COLUMN);
        }
    }

    void onSaveNode() {
        if (!canSave()) {
            return;
        }
        // La edición sigue activa al cambiar de foco para poder validar al guardar.
        if (!stopOptionEditing()) {
            showWarning("Corrige el valor de la opción en edición antes de guardar.");
            return;
        }
        try {
            Object savedItem;
            if (editingCategory != null) {
                savedItem = saveCategoryForm();
            } else if (editingType != null) {
                savedItem = saveTypeForm();
            } else {
                return;
            }
            changesSaved = true;
            setDirty(false);
            loadTree();
            selectNodeFor(savedItem);
            showSelectedNode();
        } catch (IllegalArgumentException | IllegalStateException e) {
            showWarning(e.getMessage());
        } catch (SQLException e) {
            e.printStackTrace();
            showError("No se pudieron guardar los cambios del catálogo.");
        }
    }

    private Categoria saveCategoryForm() throws SQLException {
        Categoria category = new Categoria(editingCategory.getIdCategoria(), categoryKeyField.getText(),
                categoryNameField.getText(), categoryDefinitionArea.getText());
        services.catalogo.saveCategory(category);
        return category;
    }

    private TipoEvidencia saveTypeForm() throws SQLException {
        TipoEvidencia type = new TipoEvidencia();
        type.setIdTipoEvidencia(editingType.getIdTipoEvidencia());
        type.setIdCategoria(editingType.getIdCategoria());
        type.setClaveTipoEvidencia(typeKeyField.getText());
        type.setNombreTipoEvidencia(typeNameField.getText());
        type.setPuntajeMaximo(parseScore(typeMaxScoreField.getText(), "El puntaje máximo"));
        type.setDefinicionTipoEvidencia(typeDefinitionArea.getText());
        type.setContenidoAcreditacion(typeAccreditationContentArea.getText());

        List<Opcion> orderedOptions = new ArrayList<>();
        for (int row = 0; row < optionsModel.getRowCount(); row++) {
            Opcion option = new Opcion();
            option.setIdOpcion(optionRowIds.get(row));
            option.setNombreOpcion(String.valueOf(optionsModel.getValueAt(row, OPTION_NAME_COLUMN)));
            option.setPuntajeOpcion(parseScore(String.valueOf(optionsModel.getValueAt(row, OPTION_SCORE_COLUMN)),
                    "El puntaje de la opción " + (row + 1)));
            orderedOptions.add(option);
        }
        services.catalogo.saveTypeDetails(type, checkedAccreditationIds(typeAccreditationChecks),
                orderedOptions, new ArrayList<>(removedOptionIds));
        return type;
    }

    private void onClose() {
        if (confirmDiscardChanges()) {
            dispose();
        }
    }

    private boolean confirmDiscardChanges() {
        return stopOptionEditing() && !dirty || Ui.confirm(this, DISCARD_QUESTION);
    }

    // ---------- Utilidades ----------

    void setDirty(boolean hasChanges) {
        dirty = hasChanges;
        unsavedLabel.setVisible(hasChanges);
        deleteNodeButton.setEnabled(editingCategory != null || editingType != null);
        saveButton.setEnabled(canSave());
        applyToCategoryButton.setEnabled(canApplyToCategory());
    }

    private boolean canSave() {
        return formLoaded && (editingCategory != null || editingType != null);
    }

    private boolean canApplyToCategory() {
        return formLoaded && editingCategory != null && editingCategory.getIdCategoria() > 0;
    }

    private void showCard(String card) {
        visibleCard = card;
        detailCards.show(detailPanel, card);
    }

    private void clearTreeSelection() {
        ignoreTreeSelection = true;
        tree.clearSelection();
        ignoreTreeSelection = false;
    }

    private boolean stopOptionEditing() {
        return !optionsTable.isEditing() || optionsTable.getCellEditor().stopCellEditing();
    }

    private void cancelOptionEditing() {
        if (optionsTable.isEditing()) {
            optionsTable.getCellEditor().cancelCellEditing();
        }
    }

    private void watchForChanges(javax.swing.text.JTextComponent... fields) {
        DocumentListener listener = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                markDirtyUnlessLoading();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                markDirtyUnlessLoading();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                markDirtyUnlessLoading();
            }
        };
        for (javax.swing.text.JTextComponent field : fields) {
            field.getDocument().addDocumentListener(listener);
        }
    }

    private void markDirtyUnlessLoading() {
        if (!loadingForm) {
            setDirty(true);
        }
    }

    private JPanel accreditationChecksPanel(List<JCheckBox> checks, boolean marksDirty) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.X_AXIS));
        panel.setOpaque(false);
        for (Acreditacion accreditation : accreditations) {
            JCheckBox check = new JCheckBox(accreditation.getNombreAcreditacion());
            check.setOpaque(false);
            check.putClientProperty("idAcreditacion", accreditation.getIdAcreditacion());
            if (marksDirty) {
                check.addActionListener(e -> markDirtyUnlessLoading());
            }
            checks.add(check);
            panel.add(check);
            panel.add(Box.createHorizontalStrut(14));
        }
        return panel;
    }

    private static void checkAccreditations(List<JCheckBox> checks, List<Integer> checkedIds) {
        for (JCheckBox check : checks) {
            check.setSelected(checkedIds.contains((Integer) check.getClientProperty("idAcreditacion")));
        }
    }

    static List<Integer> checkedAccreditationIds(List<JCheckBox> checks) {
        List<Integer> ids = new ArrayList<>();
        for (JCheckBox check : checks) {
            if (check.isSelected()) {
                ids.add((Integer) check.getClientProperty("idAcreditacion"));
            }
        }
        return ids;
    }

    private static double parseScore(String text, String fieldName) {
        String trimmed = text == null ? "" : text.trim().replace(',', '.');
        if (trimmed.isEmpty()) {
            return 0;
        }
        try {
            return Double.parseDouble(trimmed);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(fieldName + " debe ser un número.");
        }
    }

    private static String formatScore(double score) {
        if (score == Math.rint(score)) {
            return String.valueOf((long) score);
        }
        return String.valueOf(score);
    }

    static String usageText(int recordCount) {
        return "En uso: " + recordCount + (recordCount == 1 ? " registro" : " registros");
    }

    private static StatusBadge usageBadge() {
        return new StatusBadge(usageText(0), UIManager.getColor("Panel.subtleBackground"),
                UIManager.getColor("Text.secondaryForeground"));
    }

    void showWarning(String message) {
        JOptionPane.showMessageDialog(this, message, "Aviso", JOptionPane.WARNING_MESSAGE);
    }

    void showError(String message) {
        JOptionPane.showMessageDialog(this, message, "Error", JOptionPane.ERROR_MESSAGE);
    }

    private static JPanel formPanel() {
        JPanel form = new JPanel(new GridBagLayout());
        form.setBackground(Color.WHITE);
        form.setBorder(BorderFactory.createEmptyBorder(18, 24, 18, 24));
        return form;
    }

    private static GridBagConstraints formConstraints() {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(0, 0, 12, 0);
        return c;
    }

    private static void addFormTitle(JPanel form, GridBagConstraints c, String text, StatusBadge usageBadge) {
        JPanel titleRow = new JPanel(new BorderLayout());
        titleRow.setOpaque(false);
        JLabel title = new JLabel(text);
        title.putClientProperty("FlatLaf.style", "font: semibold, size: 15");
        JPanel badgeWrapper = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        badgeWrapper.setOpaque(false);
        badgeWrapper.add(usageBadge);
        titleRow.add(title, BorderLayout.WEST);
        titleRow.add(badgeWrapper, BorderLayout.EAST);
        addFullRow(form, c, titleRow);
    }

    private static void addFullRow(JPanel form, GridBagConstraints c, JComponent component) {
        form.add(component, c);
        c.gridy++;
    }

    private static void addFiller(JPanel form, GridBagConstraints c) {
        c.weighty = 1;
        form.add(Box.createVerticalGlue(), c);
        c.weighty = 0;
    }

    private static void addInRow(JPanel row, JComponent component, int column, double weight) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = column;
        c.gridy = 0;
        c.weightx = weight;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, column == 0 ? 0 : 12, 0, 0);
        row.add(component, c);
    }

    private static JPanel noteField(String labelText, JTextArea area, int height) {
        JPanel box = Ui.noteBox(labelText, area);
        box.setPreferredSize(new Dimension(200, height + 26));
        return box;
    }

    private static JLabel sectionLabel(String text) {
        JLabel label = new JLabel(text);
        label.putClientProperty("FlatLaf.style", "font: semibold, size: 13");
        return label;
    }

    // Categorías en negrita con su cuadro de color; tipos con clave y nombre
    private class CatalogTreeRenderer extends DefaultTreeCellRenderer {
        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded,
                                                      boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus);
            Object userObject = ((DefaultMutableTreeNode) value).getUserObject();
            if (userObject instanceof Categoria) {
                Categoria category = (Categoria) userObject;
                setText(category.getNombreCategoria());
                setIcon(new ColorSquareIcon(Ui.categoryColor(Math.max(0, categories.indexOf(category)))));
                putClientProperty("FlatLaf.style", "font: semibold");
            } else if (userObject instanceof TipoEvidencia) {
                TipoEvidencia type = (TipoEvidencia) userObject;
                setText(type.getClaveTipoEvidencia() + "  " + type.getNombreTipoEvidencia());
                setIcon(null);
                putClientProperty("FlatLaf.style", null);
            }
            setToolTipText(getText());
            return this;
        }
    }

    // Cuadro de color de la categoría en el árbol
    private static class ColorSquareIcon implements Icon {
        private final Color color;

        ColorSquareIcon(Color color) {
            this.color = color;
        }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g2 = (Graphics2D) graphics.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color == null ? Color.GRAY : color);
            g2.fillRoundRect(x, y + 1, 10, 10, 3, 3);
            g2.dispose();
        }

        @Override
        public int getIconWidth() {
            return 10;
        }

        @Override
        public int getIconHeight() {
            return 12;
        }
    }
}
