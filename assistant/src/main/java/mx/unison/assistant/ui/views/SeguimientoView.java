package mx.unison.assistant.ui.views;

import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.nio.file.Path;
import java.sql.SQLException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

import mx.unison.assistant.model.ConcentradoOptions;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.Fechas;
import mx.unison.assistant.model.Periodo;
import mx.unison.assistant.model.PlanAcademico;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.service.EvidenciaService.ResumenIndicadores;
import mx.unison.assistant.ui.common.ConcentradoExport;
import mx.unison.assistant.ui.common.PageHeader;
import mx.unison.assistant.ui.common.StatsBar;
import mx.unison.assistant.ui.common.StatusBadge;
import mx.unison.assistant.ui.common.TableCopySupport;
import mx.unison.assistant.ui.common.Ui;
import mx.unison.assistant.ui.dialogs.ExportarConcentradoDialog;
import mx.unison.assistant.ui.dialogs.SeguimientoDialog;

// Seguimiento en dos niveles: primero los planes activos y luego las evidencias del plan elegido
public class SeguimientoView extends JPanel {

    static final String PLANS_OVERVIEW = "PLANS_OVERVIEW";
    static final String PLAN_TRACKING = "PLAN_TRACKING";
    static final String ALL_PLANS_TITLE = "Todos los planes activos";
    private static final String TABLE_CARD = "TABLE";
    private static final String EMPTY_CARD = "EMPTY";
    private static final String NO_SCORE = "—";
    private static final int SCORE_COLUMN = 5;
    private static final int TABLE_MIN_FIT_WIDTH = 820;
    static final String INACTIVE_PLAN_NOTICE = "La evidencia seleccionada ya no pertenece a un plan activo. "
            + "Se actualizará la vista.";

    final AppServices services;

    JTextField searchField = new JTextField();
    JComboBox<String> yearCombo = new JComboBox<>();
    StatsBar statsBar = new StatsBar();
    JPanel tabsPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 16, 4));
    CardLayout tableCards = new CardLayout();
    JPanel tableArea = new JPanel(tableCards);
    JLabel emptyStateLabel = new JLabel("", SwingConstants.CENTER);

    DefaultTableModel tableModel;
    JTable table;
    FiltrosPanel filtrosPanel;
    List<Evidencia> allRows = new ArrayList<>();
    List<Evidencia> visibleRows = new ArrayList<>();
    String selectedSemesterKey = null;
    boolean updatingYears = false;
    // true cuando el usuario ya eligió un año o semestre; antes de eso la vista sigue a los datos
    boolean periodChosenByUser = false;
    Runnable onDataChanged;
    JButton generateSummaryButton;

    CardLayout levelCards = new CardLayout();
    String currentLevel = PLANS_OVERVIEW;
    List<PlanAcademico> activePlans = new ArrayList<>();
    // Versión de cada plan dentro de su linaje (RF-10)
    Map<Integer, Integer> planVersions = new HashMap<>();
    // Plan cuyas evidencias se muestran; null es "Todos". Sirve para saber si Filtros cambió de plan
    Integer shownPlanId = null;
    JComboBox<String> overviewYearCombo = new JComboBox<>();
    boolean updatingOverviewYears = false;
    // true cuando el usuario ya eligió un año en la vista de planes
    boolean overviewYearChosenByUser = false;
    private static final int CARD_GAP = 16;
    private static final int MIN_CARD_WIDTH = 320;
    JPanel planCardsPanel = new JPanel(new GridLayout(0, 2, CARD_GAP, CARD_GAP));
    JLabel trackingTitleLabel = new JLabel(ALL_PLANS_TITLE);
    JButton overviewSummaryButton;

    public SeguimientoView(AppServices services) {
        this.services = services;

        setLayout(levelCards);
        setBackground(Color.WHITE);

        JPanel mainArea = new JPanel(new BorderLayout());
        Ui.applyViewStyle(mainArea);

        JPanel header = createTrackingHeader();

        // Toolbar, StatsBar y pestañas en filas separadas para que no se encimen al abrir Filtros a 1024 px
        JPanel controls = new JPanel();
        controls.setLayout(new BoxLayout(controls, BoxLayout.Y_AXIS));
        controls.setOpaque(false);
        controls.add(createToolbar());
        controls.add(createStatsRow());
        controls.add(createTabsRow());

        JPanel north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(header, BorderLayout.NORTH);
        north.add(controls, BorderLayout.CENTER);

        tableArea.setOpaque(false);
        tableArea.add(createTableScroll(), TABLE_CARD);
        tableArea.add(createEmptyStatePanel(), EMPTY_CARD);

        mainArea.add(north, BorderLayout.NORTH);
        mainArea.add(tableArea, BorderLayout.CENTER);

        filtrosPanel = new FiltrosPanel(services, () -> onSideFiltersChanged(), () -> onSideFiltersChanged());
        filtrosPanel.setVisible(false);

        JPanel trackingPanel = new JPanel(new BorderLayout());
        trackingPanel.add(mainArea, BorderLayout.CENTER);
        trackingPanel.add(filtrosPanel, BorderLayout.EAST);

        add(createPlansOverview(), PLANS_OVERVIEW);
        add(trackingPanel, PLAN_TRACKING);
        showLevel(PLANS_OVERVIEW);

        reload();
    }

    // Encabezado del segundo nivel: regreso a los planes, nombre del plan y exportación
    private JPanel createTrackingHeader() {
        JPanel header = new JPanel(new BorderLayout(0, 6));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(0, 0, UIManager.getInt("PageHeader.bottomGap"), 0));

        JPanel backRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        backRow.setOpaque(false);
        backRow.add(Ui.linkButton("← Planes activos", () -> showPlansOverview()));

        trackingTitleLabel.putClientProperty("FlatLaf.styleClass", "h1");
        generateSummaryButton = Ui.primaryButton("Exportar concentrado", () -> onGenerateSummary());
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        actions.setOpaque(false);
        actions.add(generateSummaryButton);

        JPanel titleRow = new JPanel(new BorderLayout(12, 0));
        titleRow.setOpaque(false);
        titleRow.add(trackingTitleLabel, BorderLayout.CENTER);
        titleRow.add(actions, BorderLayout.EAST);

        header.add(backRow, BorderLayout.NORTH);
        header.add(titleRow, BorderLayout.CENTER);
        return header;
    }

    // Primer nivel: tarjetas de los planes activos del año elegido
    private JPanel createPlansOverview() {
        JPanel overview = new JPanel(new BorderLayout());
        Ui.applyViewStyle(overview);

        PageHeader header = new PageHeader("Seguimiento de evidencias");
        overviewSummaryButton = Ui.secondaryButton("Exportar concentrado", () -> onGenerateOverviewSummary());
        header.addAction(overviewSummaryButton);

        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        toolbar.setOpaque(false);
        JLabel yearLabel = new JLabel("Año:");
        yearLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
        TableCopySupport.install(overviewYearCombo);
        overviewYearCombo.setPreferredSize(new Dimension(84, 34));
        overviewYearCombo.addActionListener(e -> {
            if (!updatingOverviewYears) {
                overviewYearChosenByUser = true;
                rebuildPlanCards();
            }
        });
        toolbar.add(yearLabel);
        toolbar.add(overviewYearCombo);

        JPanel north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(header, BorderLayout.NORTH);
        north.add(toolbar, BorderLayout.CENTER);

        planCardsPanel.setOpaque(false);
        JPanel cardsWrapper = createWrappingCardsContainer();
        cardsWrapper.add(planCardsPanel, BorderLayout.NORTH);
        JScrollPane cardsScroll = new JScrollPane(cardsWrapper);
        cardsScroll.setBorder(null);
        cardsScroll.setOpaque(false);
        cardsScroll.getViewport().setOpaque(false);
        cardsScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        cardsScroll.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                updatePlanCardsColumns(cardsScroll.getViewport().getWidth());
            }
        });

        overview.add(north, BorderLayout.NORTH);
        overview.add(cardsScroll, BorderLayout.CENTER);
        return overview;
    }

    private JPanel createWrappingCardsContainer() {
        JPanel wrapper = new ScrollableWidthPanel();
        wrapper.setOpaque(false);
        wrapper.setBorder(BorderFactory.createEmptyBorder(12, 0, 12, 0));
        return wrapper;
    }

    private void updatePlanCardsColumns(int viewportWidth) {
        if (viewportWidth <= 0) {
            return;
        }
        int columns = Math.max(1, (viewportWidth + CARD_GAP) / (MIN_CARD_WIDTH + CARD_GAP));
        GridLayout layout = (GridLayout) planCardsPanel.getLayout();
        if (layout.getColumns() != columns) {
            layout.setColumns(columns);
            planCardsPanel.revalidate();
            planCardsPanel.repaint();
        }
    }

    private static final class ScrollableWidthPanel extends JPanel implements Scrollable {
        ScrollableWidthPanel() {
            super(new BorderLayout());
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 24;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(visibleRect.height - 24, 24);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    // Muestra todos los planes activos del año elegido.
    void rebuildPlanCards() {
        planCardsPanel.removeAll();
        String year = getOverviewYear();

        List<Evidencia> yearRows = new ArrayList<>();
        for (Evidencia item : allRows) {
            if (item.getPeriodo() != null && item.getPeriodo().startsWith(year + "-")) {
                yearRows.add(item);
            }
        }
        planCardsPanel.add(createPlanCard(ALL_PLANS_TITLE, "Evidencias de " + year, yearRows, null));

        for (PlanAcademico plan : activePlans) {
            if (String.valueOf(plan.getAnioPlan()).equals(year)) {
                int planId = plan.getIdPlanAcademico();
                String subtitle = planSubtitle(plan, planVersions.get(planId));
                planCardsPanel.add(createPlanCard(plan.getNombrePlan(), subtitle, rowsOfPlan(planId), planId));
            }
        }

        planCardsPanel.revalidate();
        planCardsPanel.repaint();
    }

    // "Periodo 2026-2 · v2": la versión sale del linaje, no del nombre del plan (RF-10)
    static String planSubtitle(PlanAcademico plan, Integer version) {
        String subtitle = "Periodo " + plan.getPeriodoPlan();
        if (version != null) {
            subtitle += " · v" + version;
        }
        return subtitle;
    }

    private JButton createPlanCard(String title, String subtitle, List<Evidencia> rows, Integer planId) {
        ResumenIndicadores resumen = services.evidencias.countByStatus(rows);
        JButton card = Ui.button("", "planCard", () -> showPlanTracking(planId));
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setToolTipText(title);

        JLabel titleLabel = new JLabel(title);
        titleLabel.putClientProperty("FlatLaf.style", "font: bold +2");
        JLabel subtitleLabel = new JLabel(subtitle);
        subtitleLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
        JLabel countsLabel = new JLabel(resumen.total() + " evidencias · " + resumen.entregadas() + " entregadas · "
            + resumen.enProceso() + " en proceso · " + resumen.pendientes() + " pendientes");
        countsLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));

        card.add(titleLabel);
        card.add(Box.createVerticalStrut(4));
        card.add(subtitleLabel);
        card.add(Box.createVerticalStrut(12));
        card.add(countsLabel);
        return card;
    }

    private void showLevel(String level) {
        currentLevel = level;
        levelCards.show(this, level);
    }

    public void showPlansOverview() {
        rebuildPlanCards();
        showLevel(PLANS_OVERVIEW);
    }

    // Abre el segundo nivel con las evidencias de un plan; null muestra todos los planes activos
    public void showPlanTracking(Integer planId) {
        filtrosPanel.setSelectedPlan(planId);
        selectedSemesterKey = null;
        if (filtrosPanel.getAppliedPlanId() == null) {
            // "Todos" se queda en el año que estaba elegido en la vista de planes
            periodChosenByUser = true;
            selectTrackingYear(getOverviewYear());
        } else {
            selectDefaultPeriodOfPlan();
        }
        refreshTrackingPeriod();
        updateTrackingTitle();
        showLevel(PLAN_TRACKING);
    }

    // Un plan abre en el año y semestre donde tiene evidencias; sin evidencias, en el periodo del plan.
    // Se usa igual al abrir su tarjeta y al elegirlo en Filtros
    private void selectDefaultPeriodOfPlan() {
        periodChosenByUser = false;
        selectedSemesterKey = null;
        loadYears(true);
        PlanAcademico plan = findActivePlan(filtrosPanel.getAppliedPlanId());
        if (plan != null && rowsOfSelectedPlan().isEmpty() && Periodo.isValid(plan.getPeriodoPlan())) {
            selectTrackingYear(String.valueOf(plan.getAnioPlan()));
            selectedSemesterKey = plan.getPeriodoPlan();
        }
    }

    private PlanAcademico findActivePlan(Integer planId) {
        if (planId == null) {
            return null;
        }
        for (PlanAcademico plan : activePlans) {
            if (plan.getIdPlanAcademico() == planId) {
                return plan;
            }
        }
        return null;
    }

    // Lleva el segundo nivel al año y semestre de un periodo, por ejemplo al abrir una evidencia desde Alertas
    private void focusPeriod(String period) {
        if (!Periodo.isValid(period)) {
            return;
        }
        periodChosenByUser = true;
        selectTrackingYear(String.valueOf(Periodo.yearOf(period)));
        selectedSemesterKey = period;
        refreshTrackingPeriod();
    }

    private void selectTrackingYear(String year) {
        updatingYears = true;
        try {
            yearCombo.setSelectedItem(year);
        } finally {
            updatingYears = false;
        }
    }

    // Pestañas, periodo de Filtros y tabla según el año del segundo nivel
    private void refreshTrackingPeriod() {
        refreshFilterPeriodsForSelectedYear();
        rebuildSemesterTabs();
        filtrosPanel.setSelectedPeriod(selectedSemesterKey);
        applyFilter();
    }

    private void updateTrackingTitle() {
        String title = ALL_PLANS_TITLE;
        shownPlanId = filtrosPanel.getAppliedPlanId();
        PlanAcademico plan = findActivePlan(shownPlanId);
        if (plan != null) {
            title = plan.getNombrePlan();
        }
        trackingTitleLabel.setText(title);
        trackingTitleLabel.setToolTipText(title);
    }

    // Evidencias del plan elegido en Filtros, o todas si es "Todos"
    List<Evidencia> rowsOfSelectedPlan() {
        Integer planId = filtrosPanel.getAppliedPlanId();
        if (planId == null) {
            return allRows;
        }
        return rowsOfPlan(planId);
    }

    private List<Evidencia> rowsOfPlan(int planId) {
        List<Evidencia> rows = new ArrayList<>();
        for (Evidencia item : allRows) {
            if (item.getIdPlanAcademico() == planId) {
                rows.add(item);
            }
        }
        return rows;
    }

    // Años de los últimos periodos, de las evidencias y de los planes activos
    private Set<Integer> collectYears() {
        Set<Integer> years = new TreeSet<>(Collections.reverseOrder());
        years.addAll(Periodo.recentYears());
        for (Evidencia item : allRows) {
            if (item.getAnio() > 0) {
                years.add(item.getAnio());
            }
        }
        for (PlanAcademico plan : activePlans) {
            if (plan.getAnioPlan() > 0) {
                years.add(plan.getAnioPlan());
            }
        }
        return years;
    }

    private void loadOverviewYears() {
        String previousYear = null;
        if (overviewYearChosenByUser) {
            previousYear = (String) overviewYearCombo.getSelectedItem();
        }
        Set<Integer> years = collectYears();
        String targetYear = resolveSelectedYear(previousYear, allRows, years, Periodo.yearOf(Periodo.current()));
        updatingOverviewYears = true;
        try {
            overviewYearCombo.removeAllItems();
            for (Integer year : years) {
                overviewYearCombo.addItem(String.valueOf(year));
            }
            overviewYearCombo.setSelectedItem(targetYear);
        } finally {
            updatingOverviewYears = false;
        }
    }

    private String getOverviewYear() {
        String selectedYear = (String) overviewYearCombo.getSelectedItem();
        if (selectedYear == null || selectedYear.isBlank()) {
            return String.valueOf(Periodo.yearOf(Periodo.current()));
        }
        return selectedYear;
    }

    private void loadActivePlans() {
        activePlans = new ArrayList<>();
        planVersions = new HashMap<>();
        try {
            List<PlanAcademico> regularPlans = services.planes.listPlans();
            planVersions = PlanAcademico.versionNumbers(regularPlans);
            for (PlanAcademico plan : regularPlans) {
                if (plan.isActivo()) {
                    activePlans.add(plan);
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
            JOptionPane.showMessageDialog(this, "No se pudieron cargar los planes activos.", "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void loadYears(boolean useDefaultSelection) {
        String previousYear = useDefaultSelection ? null : (String) yearCombo.getSelectedItem();
        int currentCalendarYear = Periodo.yearOf(Periodo.current());
        Set<Integer> years = collectYears();

        String targetYear = resolveSelectedYear(previousYear, rowsOfSelectedPlan(), years, currentCalendarYear);
        updatingYears = true;
        try {
            yearCombo.removeAllItems();
            for (Integer year : years) {
                yearCombo.addItem(String.valueOf(year));
            }
            yearCombo.setSelectedItem(targetYear);
        } finally {
            updatingYears = false;
        }
    }

    static String resolveSelectedYear(
            String previousYear,
            List<Evidencia> rows,
            Set<Integer> availableYears,
            int currentCalendarYear) {
        if (previousYear != null) {
            for (Integer year : availableYears) {
                if (previousYear.equals(String.valueOf(year))) {
                    return previousYear;
                }
            }
        }

        // Primero el año actual, luego el pasado más reciente y al final el futuro más cercano con datos
        int latestPastYear = -1;
        int nearestFutureYear = -1;
        if (rows != null) {
            for (Evidencia item : rows) {
                int itemYear = item.getAnio();
                if (itemYear == currentCalendarYear) {
                    return String.valueOf(currentCalendarYear);
                }
                if (itemYear > 0 && itemYear < currentCalendarYear && itemYear > latestPastYear) {
                    latestPastYear = itemYear;
                }
                if (itemYear > currentCalendarYear && (nearestFutureYear < 0 || itemYear < nearestFutureYear)) {
                    nearestFutureYear = itemYear;
                }
            }
        }
        if (latestPastYear > 0) {
            return String.valueOf(latestPastYear);
        }
        if (nearestFutureYear > 0) {
            return String.valueOf(nearestFutureYear);
        }
        return String.valueOf(currentCalendarYear);
    }

    public void setOnDataChanged(Runnable onDataChanged) {
        this.onDataChanged = onDataChanged;
    }

    public void reload() {
        loadRows();
        loadActivePlans();
        filtrosPanel.setAvailablePlans(activePlans);
        updateTrackingTitle();
        loadOverviewYears();
        rebuildPlanCards();
        if (allRows.isEmpty()) {
            periodChosenByUser = false;
        }
        // Mientras el usuario no haya elegido año o semestre, la vista sigue al año/semestre con datos
        boolean useDefaultSelection = !periodChosenByUser && !allRows.isEmpty();
        if (useDefaultSelection) {
            selectedSemesterKey = null;
        }
        loadYears(useDefaultSelection);
        filtrosPanel.reloadCatalog();
        refreshTrackingPeriod();
    }

    private void onSideFiltersChanged() {
        FiltrosPanel.FilterCriteria criteria = filtrosPanel.getAppliedFilter();
        Integer appliedPlanId = filtrosPanel.getAppliedPlanId();
        if (!Objects.equals(criteria.period(), selectedSemesterKey)) {
            periodChosenByUser = true;
            selectedSemesterKey = criteria.period();
        } else if (appliedPlanId != null && !appliedPlanId.equals(shownPlanId)) {
            // Cambió el plan sin elegir periodo: se hace lo mismo que al abrir su tarjeta
            selectDefaultPeriodOfPlan();
            refreshTrackingPeriod();
            updateTrackingTitle();
            return;
        }
        updateTrackingTitle();
        rebuildSemesterTabs();
        applyFilter();
    }

    private void refreshFilterPeriodsForSelectedYear() {
        String selectedYear = getSelectedYear();
        filtrosPanel.setAvailablePeriods(List.of(selectedYear + "-2", selectedYear + "-1"));
    }

    private String getSelectedYear() {
        String selectedYear = (String) yearCombo.getSelectedItem();
        if (selectedYear == null || selectedYear.isBlank()) {
            return String.valueOf(Periodo.yearOf(Periodo.current()));
        }
        return selectedYear;
    }

    private JPanel createToolbar() {
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        toolbar.setOpaque(false);
        toolbar.setAlignmentX(Component.LEFT_ALIGNMENT);

        // Ancho pensado para que el año siga visible a 1024 px con Filtros abierto
        searchField.setPreferredSize(new Dimension(180, 34));
        searchField.putClientProperty("JTextField.placeholderText", "Buscar por título...");
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                onSearch();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                onSearch();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                onSearch();
            }
        });

        JButton filterButton = Ui.secondaryButton("Filtrar", () -> toggleFilters());
        filterButton.setPreferredSize(new Dimension(82, 34));

        JLabel yearLabel = new JLabel("Año:");
        yearLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
        TableCopySupport.install(yearCombo);
        yearCombo.setPreferredSize(new Dimension(84, 34));
        yearCombo.addActionListener(e -> {
            if (!updatingYears) {
                periodChosenByUser = true;
                refreshFilterPeriodsForSelectedYear();
                rebuildSemesterTabs();
                filtrosPanel.setSelectedPeriod(selectedSemesterKey);
                applyFilter();
            }
        });

        toolbar.add(searchField);
        toolbar.add(filterButton);
        toolbar.add(Box.createHorizontalStrut(6));
        toolbar.add(yearLabel);
        toolbar.add(yearCombo);
        return toolbar;
    }

    private JPanel createStatsRow() {
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setBorder(BorderFactory.createEmptyBorder(8, 0, 4, 0));
        row.add(statsBar, BorderLayout.WEST);
        return row;
    }

    private JPanel createTabsRow() {
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, UIManager.getColor("Panel.borderColor")),
            BorderFactory.createEmptyBorder(2, 0, 2, 0)
        ));

        tabsPanel.setOpaque(false);
        row.add(tabsPanel, BorderLayout.WEST);
        return row;
    }

    private void rebuildSemesterTabs() {
        tabsPanel.removeAll();
        String selectedYear = getSelectedYear();

        List<String> tabKeys = buildSemesterTabKeys(selectedYear);
        selectedSemesterKey = resolveSelectedSemesterKey(
            selectedYear, selectedSemesterKey, rowsOfSelectedPlan(), Periodo.current());

        ButtonGroup group = new ButtonGroup();
        for (String tabKey : tabKeys) {
            JToggleButton tab = new JToggleButton(formatSemesterTabLabel(tabKey));
            tab.putClientProperty("FlatLaf.styleClass", "tab");
            if (tabKey.equals(selectedSemesterKey)) {
                tab.setSelected(true);
            }
            tab.addActionListener(e -> {
                periodChosenByUser = true;
                selectedSemesterKey = tabKey;
                filtrosPanel.setSelectedPeriod(tabKey);
                applyFilter();
            });
            group.add(tab);
            tabsPanel.add(tab);
        }

        tabsPanel.revalidate();
        tabsPanel.repaint();
    }

    static List<String> buildSemesterTabKeys(String year) {
        return List.of(year + "-2", year + "-1", FiltrosPanel.ALL);
    }

    static String formatSemesterTabLabel(String semesterKey) {
        return FiltrosPanel.ALL.equals(semesterKey) ? FiltrosPanel.ALL : "Semestre " + semesterKey;
    }

    static String resolveSelectedSemesterKey(
            String year,
            String currentSelectionKey,
            List<Evidencia> rows,
            String currentPeriod) {
        List<String> tabKeys = buildSemesterTabKeys(year);
        if (currentSelectionKey != null && tabKeys.contains(currentSelectionKey)) {
            return currentSelectionKey;
        }

        String secondSemesterPeriod = year + "-2";
        String firstSemesterPeriod = year + "-1";
        boolean hasSecondSemester = false;
        boolean hasFirstSemester = false;
        if (rows != null) {
            for (Evidencia item : rows) {
                String period = item.getPeriodo();
                if (secondSemesterPeriod.equals(period)) {
                    hasSecondSemester = true;
                } else if (firstSemesterPeriod.equals(period)) {
                    hasFirstSemester = true;
                }
            }
        }

        if (hasSecondSemester) {
            return secondSemesterPeriod;
        }
        if (hasFirstSemester) {
            return firstSemesterPeriod;
        }
        if (currentPeriod != null && currentPeriod.startsWith(year + "-")) {
            return currentPeriod;
        }
        return secondSemesterPeriod;
    }

    private JScrollPane createTableScroll() {
        String[] columns = {
            "Título", "Categoría", "Tipo de actividad", "Periodo",
            "Fecha límite", "Puntaje", "Estatus", "Archivo", "Acciones"
        };

        tableModel = new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };

        // Llena el ancho a partir de un tamaño legible (1280x720 sin filtros); en anchos chicos usa scroll horizontal
        table = new JTable(tableModel) {
            @Override
            public boolean getScrollableTracksViewportWidth() {
                Container viewport = getParent();
                return viewport != null && viewport.getWidth() >= TABLE_MIN_FIT_WIDTH;
            }
        };
        table.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
        table.getTableHeader().setReorderingAllowed(false);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setDefaultRenderer(Object.class, Ui.tooltipCellRenderer());
        TableCopySupport.install(table);

        int[] widths = { 190, 95, 180, 70, 90, 65, 105, 105, 130 };
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        // "Dar seguimiento" no se corta aunque la tabla se angoste
        table.getColumnModel().getColumn(8).setMinWidth(widths[8]);

        // El modelo guarda el puntaje como número; solo la celda muestra la raya si no hay opción
        DefaultTableCellRenderer scoreRenderer = Ui.tooltipCellRenderer();
        table.getColumnModel().getColumn(SCORE_COLUMN).setCellRenderer((tbl, value, isSelected, hasFocus, row, column) -> {
            int modelRow = tbl.convertRowIndexToModel(row);
            Object shownValue = modelRow < visibleRows.size() ? formatScore(visibleRows.get(modelRow)) : value;
            return scoreRenderer.getTableCellRendererComponent(tbl, shownValue, isSelected, hasFocus, row, column);
        });

        table.getColumnModel().getColumn(6).setCellRenderer((tbl, value, isSelected, hasFocus, row, column) -> {
            return badgeCell(StatusBadge.forStatus(String.valueOf(value)), tbl, isSelected);
        });

        table.getColumnModel().getColumn(7).setCellRenderer((tbl, value, isSelected, hasFocus, row, column) -> {
            int count = (value instanceof Integer) ? (Integer) value : 0;
            return badgeCell(StatusBadge.forFiles(count), tbl, isSelected);
        });

        table.getColumnModel().getColumn(8).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable tbl, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                JLabel label = (JLabel) super.getTableCellRendererComponent(tbl, "<html><nobr><u>Dar seguimiento</u></nobr></html>", isSelected, hasFocus, row, column);
                label.setHorizontalAlignment(SwingConstants.CENTER);
                return label;
            }
        });

        table.addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int viewCol = table.columnAtPoint(e.getPoint());
                int modelCol = viewCol >= 0 ? table.convertColumnIndexToModel(viewCol) : -1;
                table.setCursor(Cursor.getPredefinedCursor(modelCol == 8 ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
            }
        });

        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                // Abre el seguimiento con doble clic izquierdo.
                if (!SwingUtilities.isLeftMouseButton(e)) {
                    return;
                }
                int row = table.rowAtPoint(e.getPoint());
                int viewCol = table.columnAtPoint(e.getPoint());
                int modelCol = viewCol >= 0 ? table.convertColumnIndexToModel(viewCol) : -1;
                if (row >= 0 && (modelCol == 8 || e.getClickCount() == 2)) {
                    onTrackEvidence(row);
                }
            }
        });

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        scroll.getViewport().setBackground(Color.WHITE);
        return scroll;
    }

    static String formatScore(Evidencia item) {
        return item.getIdOpcion() > 0 ? String.valueOf(item.getPuntajeOpcion()) : NO_SCORE;
    }

    private JPanel createEmptyStatePanel() {
        JPanel emptyPanel = new JPanel(new GridBagLayout());
        emptyPanel.setBackground(Color.WHITE);
        emptyPanel.setBorder(BorderFactory.createEmptyBorder(24, 24, 24, 24));

        emptyStateLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
        emptyStateLabel.putClientProperty("FlatLaf.style", "font: size: 14");
        emptyPanel.add(emptyStateLabel);
        return emptyPanel;
    }

    private JPanel badgeCell(StatusBadge badge, JTable tbl, boolean isSelected) {
        JPanel cell = new JPanel(new GridBagLayout());
        cell.setBackground(isSelected ? tbl.getSelectionBackground() : Color.WHITE);
        cell.add(badge);
        return cell;
    }

    private void loadRows() {
        try {
            allRows = services.evidencias.findForTracking();
        } catch (SQLException e) {
            e.printStackTrace();
            allRows = new ArrayList<>();
            JOptionPane.showMessageDialog(this, "No se pudieron cargar las evidencias en seguimiento.", "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    public void loadTable(List<Evidencia> rows) {
        visibleRows = rows;
        tableModel.setRowCount(0);

        for (Evidencia item : rows) {
            String category = item.getNombreCategoria() != null ? item.getNombreCategoria() : "";
            String type = item.getNombreTipoEvidencia() != null ? item.getNombreTipoEvidencia() : "";
            String period = item.getPeriodo() != null ? item.getPeriodo() : "";
            String dueDate = (item.getFechaFinalizacion() != null && !item.getFechaFinalizacion().isBlank())
                ? Fechas.toScreen(item.getFechaFinalizacion())
                : (Periodo.isValid(period) ? Fechas.toScreen(Periodo.endOf(period)) : "");
            double score = item.getPuntajeOpcion();
            String status = item.getNombreEstatus() != null ? item.getNombreEstatus() : "";
            int docCount = item.getDocumentos() != null ? item.getDocumentos().size() : 0;

            tableModel.addRow(new Object[] {
                item.getTitulo(), category, type, period,
                dueDate, score, status, docCount, "Dar seguimiento"
            });
        }

        ResumenIndicadores resumen = services.evidencias.countByStatus(rows);
        statsBar.setCounts(resumen.total(), resumen.entregadas(), resumen.pendientes(), resumen.enProceso());

        if (rows.isEmpty()) {
            emptyStateLabel.setText(allRows.isEmpty()
                ? "No hay evidencias en seguimiento."
                : "No se encontraron evidencias con los filtros actuales.");
            tableCards.show(tableArea, EMPTY_CARD);
        } else {
            tableCards.show(tableArea, TABLE_CARD);
        }
    }

    public void onSearch() {
        applyFilter();
    }

    public void applyFilter() {
        String query = normalizeForSearch(searchField.getText().trim());
        String toolbarYear = getSelectedYear();
        FiltrosPanel.FilterCriteria criteria = filtrosPanel.getAppliedFilter();

        List<Evidencia> filtered = new ArrayList<>();
        for (Evidencia item : rowsOfSelectedPlan()) {
            if (matchesFilters(item, query, toolbarYear, criteria)) {
                filtered.add(item);
            }
        }
        loadTable(filtered);
    }

    static boolean matchesFilters(
            Evidencia item,
            String normalizedQuery,
            String toolbarYear,
            FiltrosPanel.FilterCriteria criteria) {
        String title = item.getTitulo() != null ? item.getTitulo() : "";
        String period = item.getPeriodo() != null ? item.getPeriodo() : "";
        String category = item.getNombreCategoria() != null ? item.getNombreCategoria() : "";
        String type = item.getNombreTipoEvidencia() != null ? item.getNombreTipoEvidencia() : "";
        String status = item.getNombreEstatus() != null ? item.getNombreEstatus() : "";
        List<Documento> docs = item.getDocumentos() != null ? item.getDocumentos() : List.of();

        if (!normalizedQuery.isEmpty() && !normalizeForSearch(title).contains(normalizedQuery)) {
            return false;
        }
        if (toolbarYear != null && !period.startsWith(toolbarYear + "-")) {
            return false;
        }
        if (!FiltrosPanel.ALL.equals(criteria.period()) && !period.equals(criteria.period())) {
            return false;
        }
        if (!FiltrosPanel.ALL.equals(criteria.category()) && !category.equals(criteria.category())) {
            return false;
        }
        if (!FiltrosPanel.ALL.equals(criteria.type()) && !type.equals(criteria.type())) {
            return false;
        }
        if (!FiltrosPanel.ALL.equals(criteria.status()) && !status.equalsIgnoreCase(criteria.status())) {
            return false;
        }
        if (criteria.maxScore() != null && item.getPuntajeOpcion() > criteria.maxScore()) {
            return false;
        }
        if (!matchesFileCount(docs.size(), criteria.fileCount())) {
            return false;
        }
        if (!FiltrosPanel.ALL.equals(criteria.fileType()) && !hasFileWithExtension(docs, criteria.fileType())) {
            return false;
        }
        return true;
    }

    // Minúsculas y sin acentos, para que "investigacion" encuentre "Investigación"
    static String normalizeForSearch(String text) {
        if (text == null) {
            return "";
        }
        String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
        StringBuilder withoutAccents = new StringBuilder(decomposed.length());
        for (int i = 0; i < decomposed.length(); i++) {
            char character = decomposed.charAt(i);
            if (Character.getType(character) != Character.NON_SPACING_MARK) {
                withoutAccents.append(character);
            }
        }
        return withoutAccents.toString().toLowerCase(Locale.ROOT);
    }

    // "Cualquiera" deja pasar todo; "5 o más" acepta 5 o más; un número pide esa cantidad exacta
    static boolean matchesFileCount(int fileCount, String selectedCount) {
        if (selectedCount == null || FiltrosPanel.ANY_FILE_COUNT.equals(selectedCount)) {
            return true;
        }
        if (FiltrosPanel.FIVE_OR_MORE_FILES.equals(selectedCount)) {
            return fileCount >= 5;
        }
        return fileCount == Integer.parseInt(selectedCount);
    }

    private static boolean hasFileWithExtension(List<Documento> docs, String extension) {
        for (Documento doc : docs) {
            String name = doc.getNombreOriginal();
            if (name != null && name.toLowerCase().endsWith(extension.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    public void toggleFilters() {
        filtrosPanel.setVisible(!filtrosPanel.isVisible());
        revalidate();
        repaint();
    }

    public void onTrackEvidence(int row) {
        if (row < 0 || row >= visibleRows.size()) {
            return;
        }
        openTrackingDialog(visibleRows.get(row));
    }

    public void openEvidenceById(int idEvidencia) {
        try {
            Evidencia targetEvidence = services.evidencias.findById(idEvidencia).orElse(null);
            if (targetEvidence == null) {
                JOptionPane.showMessageDialog(this, "La evidencia seleccionada ya no existe.", "Aviso", JOptionPane.WARNING_MESSAGE);
                reload();
                return;
            }
            // Solo se da seguimiento a evidencias de planes activos (RF-08)
            if (!targetEvidence.isPlanActivo()) {
                showInactivePlanNotice();
                reload();
                return;
            }
            // Se abre dentro de su plan y su semestre, para verla en la tabla al cerrar el diálogo
            showPlanTracking(targetEvidence.getIdPlanAcademico());
            focusPeriod(targetEvidence.getPeriodo());
            openTrackingDialog(targetEvidence);
        } catch (SQLException e) {
            e.printStackTrace();
            JOptionPane.showMessageDialog(this, "No se pudo cargar la evidencia seleccionada.", "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    void showInactivePlanNotice() {
        Ui.info(this, "Aviso", INACTIVE_PLAN_NOTICE);
    }

    void openTrackingDialog(Evidencia item) {
        SeguimientoDialog dialog = new SeguimientoDialog(SwingUtilities.getWindowAncestor(this), services);
        dialog.fill(item);
        dialog.setVisible(true);

        if (dialog.isSaved()) {
            reload();
            if (onDataChanged != null) {
                onDataChanged.run();
            }
        }
    }

    public void onGenerateSummary() {
        String period = Periodo.isValid(selectedSemesterKey) ? selectedSemesterKey
                : resolveSelectedSemesterKey(getSelectedYear(), null, rowsOfSelectedPlan(), Periodo.current());
        exportSummary(period, filtrosPanel.getAppliedPlanId());
    }

    // Desde la vista de planes se exporta el semestre con evidencias del año elegido
    void onGenerateOverviewSummary() {
        String year = getOverviewYear();
        exportSummary(resolveSelectedSemesterKey(year, null, allRows, Periodo.current()), null);
    }

    private void exportSummary(String period, Integer planId) {
        ExportarConcentradoDialog dialog = new ExportarConcentradoDialog(
                SwingUtilities.getWindowAncestor(this), activePlans, allRows, period, planId);
        dialog.setVisible(true);
        ConcentradoOptions options = dialog.getOptions();
        if (options == null) {
            return;
        }

        boolean excel = dialog.isExcelSelected();
        String suggestedFileName = services.reportes.suggestedSummaryFileName(dialog.getSelectedScopeName(), excel);
        Path destination = ConcentradoExport.askDestination(services, this, "Guardar concentrado",
                suggestedFileName, excel, options.includeAttachmentsZip());
        if (destination == null) {
            return;
        }

        setSummaryRunning(true);
        ConcentradoExport.runInBackground(
            this,
            "el concentrado de evidencias",
            () -> excel ? services.reportes.exportPeriodSummaryXlsx(options, destination)
                    : services.reportes.exportPeriodSummary(options, destination),
            () -> setSummaryRunning(false)
        );
    }

    // Mientras se genera el concentrado no se puede iniciar otro
    private void setSummaryRunning(boolean running) {
        generateSummaryButton.setEnabled(!running);
        overviewSummaryButton.setEnabled(!running);
        if (running) {
            setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        } else {
            setCursor(Cursor.getDefaultCursor());
        }
    }
}
