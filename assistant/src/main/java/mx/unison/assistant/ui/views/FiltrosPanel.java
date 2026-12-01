package mx.unison.assistant.ui.views;

import java.awt.*;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javax.swing.*;

import mx.unison.assistant.model.Categoria;
import mx.unison.assistant.model.Estatus;
import mx.unison.assistant.model.PlanAcademico;
import mx.unison.assistant.model.TipoEvidencia;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.ui.common.TableCopySupport;
import mx.unison.assistant.ui.common.Ui;

// Panel lateral de filtros de Seguimiento (RF-11)
public class FiltrosPanel extends JPanel {

    static final String ALL = "Todos";
    static final String ANY_FILE_COUNT = "Cualquiera";
    static final String FIVE_OR_MORE_FILES = "5 o más";

    public record FilterCriteria(
        String period,
        String category,
        String type,
        String status,
        Double maxScore,
        String fileCount,
        String fileType
    ) {
        public static FilterCriteria defaults() {
            return new FilterCriteria(ALL, ALL, ALL, ALL, null, ANY_FILE_COUNT, ALL);
        }

        public FilterCriteria withPeriod(String nextPeriod) {
            return new FilterCriteria(nextPeriod, category, type, status, maxScore, fileCount, fileType);
        }
    }

    /**
     * Opción del combo de planes. {@code planId} es null para "Todos", así un plan que se llame
     * "Todos" no se confunde con la opción global. El combo muestra {@code label}.
     */
    public record PlanOption(Integer planId, String label) {
        static final PlanOption ALL_PLANS = new PlanOption(null, ALL);

        @Override
        public String toString() {
            return label;
        }
    }

    final AppServices services;

    // Plan académico activo; la primera opción es "Todos"
    JComboBox<PlanOption> planCombo = new JComboBox<>();
    // null significa "Todos los planes activos"
    Integer appliedPlanId = null;
    JComboBox<String> periodCombo = new JComboBox<>();
    JComboBox<String> categoryCombo = new JComboBox<>();
    JComboBox<String> typeCombo = new JComboBox<>();
    JComboBox<String> statusCombo = new JComboBox<>();
    JTextField maxScoreField = new JTextField();
    // Cantidad exacta de archivos (RF-11); la última opción junta 5 o más
    JComboBox<String> fileCountCombo = new JComboBox<>(new String[] { ANY_FILE_COUNT, "0", "1", "2", "3", "4", FIVE_OR_MORE_FILES });
    JComboBox<String> fileTypeCombo = new JComboBox<>(new String[] { ALL, ".pdf", ".jpg", ".jpeg", ".png", ".docx", ".xlsx" });

    // Categorías del catálogo, para encontrar el id de la que se elija en categoryCombo
    List<Categoria> categories = new ArrayList<>();
    // Evita recargar los tipos mientras se carga el catálogo.
    boolean loadingCatalog = false;

    FilterCriteria appliedCriteria = FilterCriteria.defaults();
    Runnable onApplyCallback;
    Runnable onClearCallback;

    public FiltrosPanel(AppServices services, Runnable onApplyCallback, Runnable onClearCallback) {
        this.services = services;
        this.onApplyCallback = onApplyCallback;
        this.onClearCallback = onClearCallback;

        // Limita el ancho de los selectores con nombres largos.
        typeCombo.setPrototypeDisplayValue("Tipo seleccionado");
        planCombo.setPrototypeDisplayValue(new PlanOption(null, "Plan seleccionado"));

        // «Todos» permite limpiar los filtros si falla la carga del catálogo.
        planCombo.addItem(PlanOption.ALL_PLANS);
        periodCombo.addItem(ALL);
        categoryCombo.addItem(ALL);
        typeCombo.addItem(ALL);
        statusCombo.addItem(ALL);

        // Al cambiar la categoría, la lista de tipos muestra solo los de esa categoría
        categoryCombo.addActionListener(e -> {
            if (!loadingCatalog) {
                refillTypes();
            }
        });

        for (JComboBox<?> combo : List.of(planCombo, periodCombo, categoryCombo, typeCombo, statusCombo,
                fileCountCombo, fileTypeCombo)) {
            TableCopySupport.install(combo);
        }
        TableCopySupport.makeCopyable(maxScoreField);
        reloadCatalog();

        setLayout(new BorderLayout());
        setPreferredSize(new Dimension(230, 0));
        setBackground(UIManager.getColor("Filtros.background"));
        setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, UIManager.getColor("Panel.borderColor")));

        add(createHeader(), BorderLayout.NORTH);
        add(createBody(), BorderLayout.CENTER);
        add(createFooter(), BorderLayout.SOUTH);
    }

    private JPanel createHeader() {
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, UIManager.getColor("Panel.borderColor")),
            BorderFactory.createEmptyBorder(14, 16, 12, 16)
        ));

        JLabel title = new JLabel("Filtros");
        title.putClientProperty("FlatLaf.style", "font: bold, size: 16");

        header.add(title, BorderLayout.WEST);
        header.add(Ui.primaryButton("Aplicar", () -> onApply()), BorderLayout.EAST);
        return header;
    }

    private JScrollPane createBody() {
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        body.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));

        maxScoreField.putClientProperty("JTextField.placeholderText", "Ej. 50");

        JPanel[] groups = {
            Ui.field("Plan académico", planCombo),
            Ui.field("Periodo", periodCombo),
            Ui.field("Categoría", categoryCombo),
            Ui.field("Tipo de evidencia", typeCombo),
            Ui.field("Estatus", statusCombo),
            Ui.field("Puntaje máx.", maxScoreField),
            Ui.field("Cantidad de archivos", fileCountCombo),
            Ui.field("Tipos de archivos", fileTypeCombo)
        };

        for (JPanel group : groups) {
            group.setMaximumSize(new Dimension(Integer.MAX_VALUE, 58));
            body.add(group);
            body.add(Box.createVerticalStrut(12));
        }

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        wrapper.add(body, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(wrapper);
        scroll.setBorder(null);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        return scroll;
    }

    private JPanel createFooter() {
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 10));
        footer.setOpaque(false);
        footer.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, UIManager.getColor("Panel.borderColor")));
        footer.add(Ui.secondaryButton("Limpiar filtros", () -> onClearAll()));
        return footer;
    }

    // Vuelve a leer categorías, tipos y estatus del catálogo (por ejemplo, después de restaurarlo en Ajustes).
    // Las selecciones que siguen existiendo se conservan; las demás vuelven a "Todos"
    public void reloadCatalog() {
        List<Categoria> loadedCategories;
        List<String> categoryNames = new ArrayList<>();
        List<String> statusNames = new ArrayList<>();
        String appliedCategory;
        List<String> appliedCategoryTypeNames;
        try {
            loadedCategories = services.catalogo.getCategories();
            for (Categoria c : loadedCategories) {
                categoryNames.add(c.getNombreCategoria());
            }
            for (Estatus st : services.catalogo.getStatuses()) {
                statusNames.add(st.getNombreEstatus());
            }
            appliedCategory = categoryNames.contains(appliedCriteria.category()) ? appliedCriteria.category() : ALL;
            // El tipo aplicado debe seguir existiendo dentro de la categoría aplicada, no solo en el catálogo
            appliedCategoryTypeNames = loadTypeNames(loadedCategories, appliedCategory);
        } catch (SQLException e) {
            e.printStackTrace();
            JOptionPane.showMessageDialog(this, "No se pudieron cargar los filtros del catálogo.", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }
        categories = loadedCategories;

        loadingCatalog = true;
        try {
            String selectedCategory = fillComboKeepingSelection(categoryCombo, categoryNames);
            categoryCombo.setSelectedItem(selectedCategory);
            String selectedStatus = fillComboKeepingSelection(statusCombo, statusNames);
            statusCombo.setSelectedItem(selectedStatus);
        } finally {
            loadingCatalog = false;
        }
        // Los tipos se llenan una sola vez, ya con la categoría final elegida
        refillTypes();

        String appliedType = appliedCategoryTypeNames.contains(appliedCriteria.type()) ? appliedCriteria.type() : ALL;
        String appliedStatus = statusNames.contains(appliedCriteria.status()) ? appliedCriteria.status() : ALL;
        appliedCriteria = new FilterCriteria(appliedCriteria.period(), appliedCategory, appliedType, appliedStatus,
            appliedCriteria.maxScore(), appliedCriteria.fileCount(), appliedCriteria.fileType());
    }

    // Llena typeCombo con los tipos de la categoría elegida, o con todos si la categoría es "Todos".
    // Si el tipo elegido no está en la nueva lista, vuelve a "Todos"
    void refillTypes() {
        List<String> typeNames;
        try {
            typeNames = loadTypeNames(categories, selectedOrDefault(categoryCombo, ALL));
        } catch (SQLException e) {
            e.printStackTrace();
            // Sin la lista de la categoría solo queda "Todos", para no aplicar un tipo de otra categoría
            typeCombo.removeAllItems();
            typeCombo.addItem(ALL);
            JOptionPane.showMessageDialog(this, "No se pudieron cargar los tipos de evidencia.", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }
        String selectedType = fillComboKeepingSelection(typeCombo, typeNames);
        typeCombo.setSelectedItem(selectedType);
    }

    // Nombres de los tipos de una categoría, o de todos los tipos si la categoría es "Todos"
    private List<String> loadTypeNames(List<Categoria> categoryList, String categoryName) throws SQLException {
        Categoria category = findCategoryByName(categoryList, categoryName);
        List<TipoEvidencia> types;
        if (category == null) {
            types = services.catalogo.getAllTypes();
        } else {
            types = services.catalogo.getTypes(category.getIdCategoria());
        }
        List<String> typeNames = new ArrayList<>();
        for (TipoEvidencia t : types) {
            typeNames.add(t.getNombreTipoEvidencia());
        }
        return typeNames;
    }

    // Regresa la categoría con ese nombre, o null si es "Todos" o ya no existe
    private static Categoria findCategoryByName(List<Categoria> categoryList, String categoryName) {
        for (Categoria c : categoryList) {
            if (c.getNombreCategoria().equals(categoryName)) {
                return c;
            }
        }
        return null;
    }

    // Regresa la selección que debe quedar: la anterior si sigue en la lista, o "Todos"
    private static String fillComboKeepingSelection(JComboBox<String> combo, List<String> names) {
        String previousSelection = selectedOrDefault(combo, ALL);
        combo.removeAllItems();
        combo.addItem(ALL);
        for (String name : names) {
            combo.addItem(name);
        }
        return names.contains(previousSelection) ? previousSelection : ALL;
    }

    public void setAvailablePeriods(Collection<String> periods) {
        Set<String> sortedPeriods = new TreeSet<>(Collections.reverseOrder());
        if (periods != null) {
            for (String period : periods) {
                if (period != null && !period.isBlank()) {
                    sortedPeriods.add(period.trim());
                }
            }
        }

        String previousPeriod = appliedCriteria.period();
        periodCombo.removeAllItems();
        periodCombo.addItem(ALL);
        for (String period : sortedPeriods) {
            periodCombo.addItem(period);
        }

        if (previousPeriod != null && sortedPeriods.contains(previousPeriod)) {
            periodCombo.setSelectedItem(previousPeriod);
        } else {
            periodCombo.setSelectedItem(ALL);
            appliedCriteria = appliedCriteria.withPeriod(ALL);
        }
    }

    // Llena planCombo con los planes activos. Si el plan aplicado ya no está activo, vuelve a "Todos"
    public void setAvailablePlans(List<PlanAcademico> plans) {
        planCombo.removeAllItems();
        planCombo.addItem(PlanOption.ALL_PLANS);
        for (PlanAcademico plan : plans) {
            planCombo.addItem(new PlanOption(plan.getIdPlanAcademico(), plan.getNombrePlan()));
        }
        setSelectedPlan(appliedPlanId);
    }

    // Selecciona y aplica un plan; null o un plan que no está en la lista dejan "Todos"
    public void setSelectedPlan(Integer planId) {
        int comboIndex = 0;
        if (planId != null) {
            for (int i = 1; i < planCombo.getItemCount(); i++) {
                if (planId.equals(planCombo.getItemAt(i).planId())) {
                    comboIndex = i;
                }
            }
        }
        planCombo.setSelectedIndex(comboIndex);
        appliedPlanId = selectedPlanId();
    }

    public Integer getAppliedPlanId() {
        return appliedPlanId;
    }

    // Id del plan elegido en planCombo, o null para "Todos"
    private Integer selectedPlanId() {
        PlanOption selected = (PlanOption) planCombo.getSelectedItem();
        return selected != null ? selected.planId() : null;
    }

    public void setSelectedPeriod(String period) {
        String targetPeriod = (period != null && containsItem(periodCombo, period)) ? period : ALL;
        periodCombo.setSelectedItem(targetPeriod);
        appliedCriteria = appliedCriteria.withPeriod(targetPeriod);
    }

    public void onApply() {
        Double parsedMaxScore;
        try {
            parsedMaxScore = parseMaxScore(maxScoreField.getText());
        } catch (IllegalArgumentException e) {
            Ui.info(this, "Aviso", e.getMessage());
            maxScoreField.requestFocusInWindow();
            return;
        }
        appliedPlanId = selectedPlanId();
        appliedCriteria = new FilterCriteria(
            selectedOrDefault(periodCombo, ALL),
            selectedOrDefault(categoryCombo, ALL),
            selectedOrDefault(typeCombo, ALL),
            selectedOrDefault(statusCombo, ALL),
            parsedMaxScore,
            selectedOrDefault(fileCountCombo, ANY_FILE_COUNT),
            selectedOrDefault(fileTypeCombo, ALL)
        );
        if (onApplyCallback != null) {
            onApplyCallback.run();
        }
    }

    public void onClearAll() {
        planCombo.setSelectedIndex(0);
        appliedPlanId = null;
        periodCombo.setSelectedIndex(0);
        // Primero la categoría: así la lista de tipos vuelve a mostrar todos antes de elegir "Todos"
        categoryCombo.setSelectedIndex(0);
        typeCombo.setSelectedIndex(0);
        statusCombo.setSelectedIndex(0);
        maxScoreField.setText("");
        fileCountCombo.setSelectedIndex(0);
        fileTypeCombo.setSelectedIndex(0);
        appliedCriteria = FilterCriteria.defaults();
        if (onClearCallback != null) {
            onClearCallback.run();
        }
    }

    public FilterCriteria getAppliedFilter() {
        return appliedCriteria;
    }

    static Double parseMaxScore(String rawText) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return null;
        }
        String trimmed = rawText.trim();
        try {
            double parsed = Double.parseDouble(trimmed);
            if (!Double.isFinite(parsed) || parsed < 0) {
                throw new IllegalArgumentException("El puntaje máximo debe ser un número mayor o igual a 0.");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("El puntaje máximo debe ser un valor numérico (por ejemplo, 50 o 12.5).");
        }
    }

    private static boolean containsItem(JComboBox<String> combo, String value) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (value.equals(combo.getItemAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static String selectedOrDefault(JComboBox<String> combo, String fallback) {
        String selected = (String) combo.getSelectedItem();
        return selected != null ? selected : fallback;
    }
}