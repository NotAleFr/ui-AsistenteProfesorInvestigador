package mx.unison.assistant.ui.views;

import java.awt.*;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.swing.*;

import mx.unison.assistant.model.Categoria;
import mx.unison.assistant.model.EstadoPlan;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.Fechas;
import mx.unison.assistant.model.PlanAcademico;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.service.PlanService.DuplicateMode;
import mx.unison.assistant.ui.common.CategorySection;
import mx.unison.assistant.ui.common.PageHeader;
import mx.unison.assistant.ui.common.TableCopySupport;
import mx.unison.assistant.ui.common.Ui;
import mx.unison.assistant.ui.dialogs.DuplicarPlanDialog;
import mx.unison.assistant.ui.dialogs.MoverRegistrosDialog;
import mx.unison.assistant.ui.dialogs.PlanDialog;
import mx.unison.assistant.ui.dialogs.RegistroDialog;

public class PlanAcademicoView extends JPanel {

    private static final String TEMPLATE_LABEL = "Plantilla";
    private static final String NOTICE_TITLE = "Aviso";
    private static final String PLAN_TITLE = "Plan académico";
    static final String LOCKED_EDIT_TOOLTIP =
        "En planes activos o archivados los datos de alta están bloqueados. Edita el seguimiento en Seguimiento.";

    final AppServices services;

    JComboBox<PlanAcademico> planCombo = new JComboBox<>();
    JLabel planComboLabel = new JLabel();
    JLabel periodValue = new JLabel("-");
    JLabel statusValue = new JLabel("-");
    JLabel datesLabel = new JLabel(" ");
    JButton openOriginButton;
    JButton addRecordButton;
    JMenuItem toggleTemplatesItem;
    JLabel selectionLabel = new JLabel();
    JButton editRecordButton;
    JButton moveRecordsButton;
    JButton deleteRecordsButton;
    JButton activatePlanButton;
    JButton deletePlanButton;
    JPanel categoriesList = new JPanel();
    Map<Integer, CategorySection> sections = new LinkedHashMap<>();
    Map<Integer, Categoria> categoriesById = new LinkedHashMap<>();
    Map<Integer, List<Evidencia>> recordsByCategory = new LinkedHashMap<>();
    PlanAcademico currentPlan;
    PlanAcademico originPlan;
    // false = planes regulares, true = plantillas (RF-02)
    boolean showingTemplates = false;
    boolean populatingPlans = false;
    Runnable onDataChanged;

    public PlanAcademicoView(AppServices services) {
        this.services = services;
        setLayout(new BorderLayout());
        Ui.applyViewStyle(this);

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(createHeader(), BorderLayout.NORTH);
        top.add(createPlanInfo(), BorderLayout.CENTER);
        top.add(createSelectionBar(), BorderLayout.SOUTH);

        add(top, BorderLayout.NORTH);
        add(createCategoriesScroll(), BorderLayout.CENTER);
        add(createBottomActions(), BorderLayout.SOUTH);

        loadPlans();
    }

    public void setOnDataChanged(Runnable onDataChanged) {
        this.onDataChanged = onDataChanged;
    }

    public void reload() {
        // Si Ajustes restauró el catálogo, las secciones deben coincidir con las categorías actuales
        refreshCategorySections();
        loadPlans();
    }

    // Selecciona un plan o plantilla; cambia de lista si no está en la que se muestra
    public void selectPlanById(int idPlanAcademico) {
        if (selectInCombo(idPlanAcademico)) {
            return;
        }
        try {
            Optional<PlanAcademico> plan = services.planes.findPlanById(idPlanAcademico);
            if (plan.isPresent() && plan.get().isEsPlantilla() != showingTemplates) {
                setShowingTemplates(plan.get().isEsPlantilla());
                loadPlans();
                selectInCombo(idPlanAcademico);
            }
        } catch (SQLException e) {
            e.printStackTrace();
            showDbError("No se pudo cargar el plan académico.");
        }
    }

    private boolean selectInCombo(int idPlanAcademico) {
        for (int i = 0; i < planCombo.getItemCount(); i++) {
            if (planCombo.getItemAt(i).getIdPlanAcademico() == idPlanAcademico) {
                planCombo.setSelectedIndex(i);
                return true;
            }
        }
        return false;
    }

    // Título + Más acciones, Crear plan y un solo botón primario (Añadir registro)
    private PageHeader createHeader() {
        PageHeader header = new PageHeader(PLAN_TITLE);

        JPopupMenu moreActionsMenu = new JPopupMenu();
        JMenuItem duplicateItem = new JMenuItem("Duplicar o versionar...");
        duplicateItem.addActionListener(e -> onDuplicateOrVersion());
        JMenuItem fromTemplateItem = new JMenuItem("Crear plan desde plantilla...");
        fromTemplateItem.addActionListener(e -> onCreatePlanFromTemplate());
        toggleTemplatesItem = new JMenuItem("Ver plantillas");
        toggleTemplatesItem.addActionListener(e -> onToggleTemplates());
        moreActionsMenu.add(duplicateItem);
        moreActionsMenu.add(fromTemplateItem);
        moreActionsMenu.addSeparator();
        moreActionsMenu.add(toggleTemplatesItem);

        JButton moreActionsButton = Ui.secondaryButton("Más acciones ▾", null);
        moreActionsButton.addActionListener(e ->
            moreActionsMenu.show(moreActionsButton, 0, moreActionsButton.getHeight()));

        addRecordButton = Ui.primaryButton("Añadir registro", () -> onAddRecord());

        header.addAction(moreActionsButton);
        header.addAction(Ui.secondaryButton("Crear plan", () -> onCreatePlan()));
        header.addAction(addRecordButton);
        return header;
    }

    // Selector, periodo, estado, fechas y vínculo al plan de origen (RF-02)
    private JPanel createPlanInfo() {
        planCombo.setPreferredSize(new Dimension(240, 34));
        TableCopySupport.install(planCombo);
        planCombo.addActionListener(e -> {
            if (!populatingPlans) {
                onSelectPlan();
            }
        });
        periodValue.putClientProperty("FlatLaf.style", "font: semibold, size: 14");

        JPanel planField = new JPanel(new BorderLayout(0, 4));
        planField.setOpaque(false);
        planComboLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
        planComboLabel.putClientProperty("FlatLaf.style", "font: size: 12");
        planField.add(planComboLabel, BorderLayout.NORTH);
        planField.add(planCombo, BorderLayout.CENTER);

        JPanel statusHolder = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 4));
        statusHolder.setOpaque(false);
        statusHolder.add(statusValue);

        JPanel fields = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        fields.setOpaque(false);
        fields.add(planField);
        fields.add(Box.createHorizontalStrut(28));
        fields.add(Ui.field("Periodo", periodValue));
        fields.add(Box.createHorizontalStrut(28));
        fields.add(Ui.field("Estado del plan", statusHolder));

        datesLabel.setForeground(UIManager.getColor("Text.tertiaryForeground"));
        datesLabel.putClientProperty("FlatLaf.style", "font: size: 12");
        openOriginButton = Ui.linkButton("Abrir", () -> onOpenOriginPlan());
        openOriginButton.setVisible(false);

        JPanel datesRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        datesRow.setOpaque(false);
        datesRow.add(datesLabel);
        datesRow.add(Box.createHorizontalStrut(6));
        datesRow.add(openOriginButton);

        JPanel info = new JPanel(new BorderLayout(0, 6));
        info.setOpaque(false);
        info.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, UIManager.getColor("Panel.borderColor")),
            BorderFactory.createEmptyBorder(0, 0, 12, 0)
        ));
        info.add(fields, BorderLayout.NORTH);
        info.add(datesRow, BorderLayout.CENTER);
        return info;
    }

    // Barra compartida de acciones sobre los registros seleccionados
    private JPanel createSelectionBar() {
        selectionLabel.setForeground(UIManager.getColor("Text.secondaryForeground"));
        selectionLabel.putClientProperty("FlatLaf.style", "font: size: 12");

        editRecordButton = Ui.secondaryButton("Editar", () -> onEditRecord());
        moveRecordsButton = Ui.secondaryButton("Mover o copiar", () -> onMoveRecords());
        deleteRecordsButton = Ui.dangerOutlineButton("Eliminar", () -> onDeleteRecords());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(editRecordButton);
        buttons.add(moveRecordsButton);
        buttons.add(deleteRecordsButton);

        JPanel bar = new JPanel(new BorderLayout());
        bar.setOpaque(false);
        bar.setBorder(BorderFactory.createEmptyBorder(12, 0, 0, 0));
        bar.add(selectionLabel, BorderLayout.WEST);
        bar.add(buttons, BorderLayout.EAST);
        return bar;
    }

    // Una sección (tabla) por cada categoría del catálogo (RF-02)
    private JScrollPane createCategoriesScroll() {
        categoriesList.setLayout(new BoxLayout(categoriesList, BoxLayout.Y_AXIS));
        categoriesList.setBackground(Color.WHITE);
        categoriesList.setBorder(BorderFactory.createEmptyBorder(12, 0, 16, 8));

        try {
            buildCategorySections(services.catalogo.getCategories());
        } catch (SQLException e) {
            e.printStackTrace();
            showDbError("No se pudieron cargar las categorías.");
        }

        // Se mete en NORTH para que las tablas no se estiren con espacio blanco vacío
        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setBackground(Color.WHITE);
        wrapper.add(categoriesList, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(wrapper);
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    private void buildCategorySections(List<Categoria> categories) {
        categoriesList.removeAll();
        sections.clear();
        categoriesById.clear();
        recordsByCategory.clear();
        for (int i = 0; i < categories.size(); i++) {
            Categoria cat = categories.get(i);
            categoriesById.put(cat.getIdCategoria(), cat);
            recordsByCategory.put(cat.getIdCategoria(), new ArrayList<>());
            addSection(categoriesList, cat, Ui.categoryColor(i));
        }
        categoriesList.revalidate();
        categoriesList.repaint();
    }

    private void refreshCategorySections() {
        try {
            List<Categoria> categories = services.catalogo.getCategories();
            if (!sameCategories(categories)) {
                buildCategorySections(categories);
            }
        } catch (SQLException e) {
            e.printStackTrace();
            showDbError("No se pudieron cargar las categorías.");
        }
    }

    // Compara ID, nombre y orden con las secciones que ya se muestran
    private boolean sameCategories(List<Categoria> categories) {
        if (categories.size() != categoriesById.size()) {
            return false;
        }
        int index = 0;
        for (Categoria shownCategory : categoriesById.values()) {
            Categoria category = categories.get(index);
            boolean sameId = category.getIdCategoria() == shownCategory.getIdCategoria();
            boolean sameName = String.valueOf(category.getNombreCategoria())
                .equals(String.valueOf(shownCategory.getNombreCategoria()));
            if (!sameId || !sameName) {
                return false;
            }
            index++;
        }
        return true;
    }

    private void addSection(JPanel parent, Categoria category, Color color) {
        CategorySection section = new CategorySection(
            category.getNombreCategoria(),
            color,
            () -> updateSelectionUi()
        );
        sections.put(category.getIdCategoria(), section);
        parent.add(section);
        parent.add(Box.createVerticalStrut(14));
    }

    private JPanel createBottomActions() {
        activatePlanButton = Ui.primaryButton("Dar de alta plan", this::onActivatePlan);
        deletePlanButton = Ui.dangerButton("Eliminar Plan", this::onDeletePlan);

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 12));
        footer.setOpaque(false);
        footer.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, UIManager.getColor("Panel.borderColor")));
        footer.add(activatePlanButton);
        footer.add(deletePlanButton);
        return footer;
    }

    private void setShowingTemplates(boolean templates) {
        showingTemplates = templates;
        toggleTemplatesItem.setText(templates ? "Ver planes" : "Ver plantillas");
    }

    // Vuelve a leer la lista para mostrar el estado y las fechas que guardó la BD
    private void loadPlans() {
        planComboLabel.setText(showingTemplates ? "Elige una plantilla" : "Elige un plan");
        PlanAcademico previousSelected = (PlanAcademico) planCombo.getSelectedItem();
        populatingPlans = true;
        try {
            planCombo.removeAllItems();
            try {
                List<PlanAcademico> plans = showingTemplates
                    ? services.planes.listTemplates()
                    : services.planes.listPlans();
                for (PlanAcademico plan : plans) {
                    planCombo.addItem(plan);
                }
                if (previousSelected != null) {
                    selectInCombo(previousSelected.getIdPlanAcademico());
                }
            } catch (SQLException e) {
                e.printStackTrace();
                showDbError("No se pudieron cargar los planes académicos.");
            }
        } finally {
            populatingPlans = false;
        }

        onSelectPlan();
    }

    private void loadRecords(int idPlanAcademico) {
        clearAllTables();
        try {
            List<Evidencia> records = services.planes.getRecords(idPlanAcademico);
            for (Evidencia ev : records) {
                int idCat = ev.getIdCategoria();
                CategorySection section = sections.get(idCat);
                List<Evidencia> catRecords = recordsByCategory.get(idCat);
                if (section != null && catRecords != null) {
                    catRecords.add(ev);
                    String typeName = ev.getNombreTipoEvidencia() != null ? ev.getNombreTipoEvidencia() : "";
                    String desc = ev.getDescripcion() != null ? ev.getDescripcion() : "";
                    section.addRow(ev.getTitulo(), typeName, ev.getPeriodo(), desc);
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
            showDbError("No se pudieron cargar los registros del plan.");
        }
        updateSelectionUi();
    }

    private void clearAllTables() {
        for (List<Evidencia> list : recordsByCategory.values()) {
            list.clear();
        }
        for (CategorySection section : sections.values()) {
            section.getModel().setRowCount(0);
        }
    }

    // Plan recién guardado: se muestra en su lista (planes o plantillas) y se selecciona
    private void showSavedPlan(PlanAcademico savedPlan) {
        setShowingTemplates(savedPlan.isEsPlantilla());
        loadPlans();
        selectInCombo(savedPlan.getIdPlanAcademico());
        notifyDataChanged();
    }

    private void notifyDataChanged() {
        if (onDataChanged != null) {
            onDataChanged.run();
        }
    }

    public void onCreatePlan() {
        PlanDialog dialog = new PlanDialog(SwingUtilities.getWindowAncestor(this));
        dialog.setVisible(true);

        if (dialog.isAccepted()) {
            String[] planData = dialog.getPlan();
            String name = planData[0];
            String period = planData[2];
            int year;
            try {
                year = Integer.parseInt(planData[1].trim());
            } catch (NumberFormatException e) {
                Ui.info(this, NOTICE_TITLE, "El año debe ser un número entero válido.");
                return;
            }

            try {
                showSavedPlan(services.planes.createPlan(name, year, period));
            } catch (IllegalArgumentException e) {
                showWarning(e.getMessage());
            } catch (SQLException e) {
                e.printStackTrace();
                showDbError("No se pudo crear el plan académico.");
            }
        }
    }

    // Nueva versión, copia independiente o plantilla (RF-24, RF-25)
    public void onDuplicateOrVersion() {
        if (currentPlan == null) {
            Ui.info(this, NOTICE_TITLE, "Primero selecciona el plan que deseas duplicar.");
            return;
        }
        if (currentPlan.isEsPlantilla()) {
            onCreatePlanFromTemplate();
            return;
        }
        DuplicarPlanDialog dialog = DuplicarPlanDialog.forPlan(
            SwingUtilities.getWindowAncestor(this), services, currentPlan);
        dialog.setVisible(true);
        if (!dialog.isAccepted()) {
            return;
        }
        try {
            DuplicateMode mode = dialog.getSelectedMode();
            PlanAcademico copy = services.planes.duplicatePlan(currentPlan.getIdPlanAcademico(), mode,
                dialog.getTargetName(), dialog.getTargetYear(), dialog.getTargetPeriod());
            showSavedPlan(copy);
        } catch (IllegalArgumentException e) {
            showWarning(e.getMessage());
        } catch (SQLException e) {
            e.printStackTrace();
            showDbError("No se pudo duplicar el plan académico.");
        }
    }

    public void onCreatePlanFromTemplate() {
        List<PlanAcademico> templates;
        try {
            templates = services.planes.listTemplates();
        } catch (SQLException e) {
            e.printStackTrace();
            showDbError("No se pudieron cargar las plantillas.");
            return;
        }
        if (templates.isEmpty()) {
            Ui.info(this, PLAN_TITLE, "Aún no hay plantillas. Usa \"Duplicar o versionar...\" para guardar "
                + "un plan como plantilla.");
            return;
        }
        PlanAcademico selectedTemplate = currentPlan != null && currentPlan.isEsPlantilla() ? currentPlan : null;
        DuplicarPlanDialog dialog = DuplicarPlanDialog.forTemplates(
            SwingUtilities.getWindowAncestor(this), services, templates, selectedTemplate);
        dialog.setVisible(true);
        if (!dialog.isAccepted()) {
            return;
        }
        try {
            PlanAcademico created = services.planes.createPlanFromTemplate(
                dialog.getSourcePlan().getIdPlanAcademico(), dialog.getTargetName(),
                dialog.getTargetYear(), dialog.getTargetPeriod());
            showSavedPlan(created);
        } catch (IllegalArgumentException e) {
            showWarning(e.getMessage());
        } catch (SQLException e) {
            e.printStackTrace();
            showDbError("No se pudo crear el plan desde la plantilla.");
        }
    }

    public void onToggleTemplates() {
        setShowingTemplates(!showingTemplates);
        loadPlans();
    }

    public void onOpenOriginPlan() {
        if (originPlan != null) {
            selectPlanById(originPlan.getIdPlanAcademico());
        }
    }

    public void onSelectPlan() {
        Object selected = planCombo.getSelectedItem();
        if (selected instanceof PlanAcademico) {
            currentPlan = (PlanAcademico) selected;
            periodValue.setText(currentPlan.getPeriodoPlan());
            loadOriginPlan();
            updatePlanStateUi();
            loadRecords(currentPlan.getIdPlanAcademico());
        } else {
            currentPlan = null;
            originPlan = null;
            periodValue.setText("-");
            updatePlanStateUi();
            clearAllTables();
            updateSelectionUi();
        }
    }

    private void loadOriginPlan() {
        originPlan = null;
        Integer idPlanOrigen = currentPlan.getIdPlanOrigen();
        if (idPlanOrigen == null) {
            return;
        }
        try {
            originPlan = services.planes.findPlanById(idPlanOrigen).orElse(null);
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    private void updatePlanStateUi() {
        boolean hasPlan = currentPlan != null;
        addRecordButton.setEnabled(hasPlan);
        deletePlanButton.setEnabled(hasPlan);
        deletePlanButton.setText(hasPlan && currentPlan.isEsPlantilla() ? "Eliminar plantilla" : "Eliminar Plan");
        // Las plantillas y los planes ya activos no se dan de alta (RF-08, RF-25)
        activatePlanButton.setEnabled(hasPlan && !currentPlan.isEsPlantilla() && !currentPlan.isActivo());

        if (!hasPlan) {
            statusValue.setText("-");
            datesLabel.setText(" ");
            openOriginButton.setVisible(false);
            return;
        }
        statusValue.setText(currentPlan.isEsPlantilla() ? TEMPLATE_LABEL : currentPlan.getEstado().getLabel());
        datesLabel.setText(datesText());
        openOriginButton.setText(originPlan != null ? "Abrir " + originPlan.getNombrePlan() : "Abrir");
        openOriginButton.setVisible(originPlan != null);
    }

    // "Creado: 30/11/2026 · Modificado: 30/11/2026 · Derivada de Plan 2026-2"
    private String datesText() {
        String text = "Creado: " + Fechas.timestampToScreen(currentPlan.getFechaCreacion())
            + "  ·  Modificado: " + Fechas.timestampToScreen(currentPlan.getFechaModificacion());
        if (originPlan != null) {
            text += "  ·  Derivada de " + originPlan.getNombrePlan();
        }
        return text;
    }

    // Registros seleccionados en todas las categorías, en el orden en que se muestran
    List<Evidencia> selectedRecords() {
        List<Evidencia> selected = new ArrayList<>();
        for (Map.Entry<Integer, CategorySection> entry : sections.entrySet()) {
            List<Evidencia> catRecords = recordsByCategory.get(entry.getKey());
            for (int row : entry.getValue().getSelectedRows()) {
                if (catRecords != null && row < catRecords.size()) {
                    selected.add(catRecords.get(row));
                }
            }
        }
        return selected;
    }

    private void updateSelectionUi() {
        int selectedCount = selectedRecords().size();
        if (selectedCount == 0) {
            selectionLabel.setText("Selecciona uno o más registros para editarlos, moverlos o eliminarlos.");
        } else if (selectedCount == 1) {
            selectionLabel.setText("1 registro seleccionado");
        } else {
            selectionLabel.setText(selectedCount + " registros seleccionados");
        }
        boolean regularPlan = currentPlan != null && !currentPlan.isEsPlantilla();
        // En planes activos o archivados los datos de alta ya no se editan; sí se pueden añadir, mover y eliminar
        boolean draftPlan = currentPlan != null && currentPlan.getEstado() == EstadoPlan.BORRADOR;
        editRecordButton.setEnabled(selectedCount == 1 && draftPlan);
        if (currentPlan != null && !draftPlan) {
            editRecordButton.setToolTipText(LOCKED_EDIT_TOOLTIP);
        } else {
            editRecordButton.setToolTipText(null);
        }
        moveRecordsButton.setEnabled(selectedCount > 0 && regularPlan);
        deleteRecordsButton.setEnabled(selectedCount > 0);
    }

    public void onAddRecord() {
        if (currentPlan == null) {
            Ui.info(this, NOTICE_TITLE, "Primero crea o selecciona un plan académico.");
            return;
        }

        RegistroDialog dialog = new RegistroDialog(SwingUtilities.getWindowAncestor(this), services);
        dialog.setDefaultPeriod(currentPlan.getPeriodoPlan());
        dialog.setVisible(true);

        if (dialog.isSaved()) {
            try {
                Evidencia draft = dialog.getEvidence(currentPlan.getIdPlanAcademico());
                services.planes.addRecord(draft);
                loadPlans();
                notifyDataChanged();
            } catch (IllegalArgumentException e) {
                showWarning(e.getMessage());
            } catch (SQLException e) {
                e.printStackTrace();
                showDbError("No se pudo guardar el registro.");
            }
        }
    }

    public void onEditRecord() {
        List<Evidencia> selected = selectedRecords();
        if (selected.size() != 1) {
            Ui.info(this, NOTICE_TITLE, "Selecciona un solo registro para editarlo.");
            return;
        }
        if (currentPlan == null || currentPlan.getEstado() != EstadoPlan.BORRADOR) {
            Ui.info(this, NOTICE_TITLE, LOCKED_EDIT_TOOLTIP);
            return;
        }

        // Se lee de nuevo de la BD porque Seguimiento pudo cambiar el registro
        Evidencia selectedRecord = loadFreshRecord(selected.get(0).getIdEvidencia());
        if (selectedRecord == null) {
            return;
        }
        RegistroDialog dialog = new RegistroDialog(SwingUtilities.getWindowAncestor(this), services);
        dialog.fill(selectedRecord);
        dialog.setVisible(true);

        if (dialog.isSaved()) {
            try {
                Evidencia updated = dialog.getEvidence(selectedRecord.getIdPlanAcademico());
                updated.setIdEvidencia(selectedRecord.getIdEvidencia());
                services.planes.updateRecord(updated);
                loadPlans();
                notifyDataChanged();
            } catch (IllegalArgumentException | IllegalStateException e) {
                showWarning(e.getMessage());
            } catch (SQLException e) {
                e.printStackTrace();
                showDbError("No se pudo actualizar el registro.");
            }
        }
    }

    // Regresa null (y avisa) si el registro ya no existe o no se pudo leer
    Evidencia loadFreshRecord(int idEvidencia) {
        try {
            Optional<Evidencia> savedRecord = services.evidencias.findById(idEvidencia);
            if (savedRecord.isPresent()) {
                return savedRecord.get();
            }
            Ui.info(this, NOTICE_TITLE, "El registro ya no existe. Se actualizará la lista.");
            if (currentPlan != null) {
                loadRecords(currentPlan.getIdPlanAcademico());
            }
        } catch (SQLException e) {
            e.printStackTrace();
            showDbError("No se pudo cargar el registro.");
        }
        return null;
    }

    public void onMoveRecords() {
        List<Evidencia> selected = selectedRecords();
        if (selected.isEmpty() || currentPlan == null || currentPlan.isEsPlantilla()) {
            Ui.info(this, NOTICE_TITLE, "Selecciona los registros que deseas mover o copiar.");
            return;
        }
        List<PlanAcademico> targetPlans = new ArrayList<>();
        try {
            for (PlanAcademico plan : services.planes.listPlans()) {
                if (plan.getIdPlanAcademico() != currentPlan.getIdPlanAcademico()) {
                    targetPlans.add(plan);
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
            showDbError("No se pudieron cargar los planes académicos.");
            return;
        }
        if (targetPlans.isEmpty()) {
            Ui.info(this, NOTICE_TITLE, "No hay otro plan académico disponible como destino.");
            return;
        }

        MoverRegistrosDialog dialog = new MoverRegistrosDialog(
            SwingUtilities.getWindowAncestor(this), targetPlans, selected);
        dialog.setVisible(true);
        if (!dialog.isAccepted()) {
            return;
        }
        try {
            List<Integer> selectedIds = recordIds(selected);
            int sourcePlanId = currentPlan.getIdPlanAcademico();
            int targetPlanId = dialog.getTargetPlan().getIdPlanAcademico();
            if (dialog.isCopySelected()) {
                services.planes.copyRecords(selectedIds, sourcePlanId, targetPlanId);
            } else {
                services.planes.moveRecords(selectedIds, sourcePlanId, targetPlanId);
            }
            loadPlans();
            notifyDataChanged();
        } catch (IllegalArgumentException e) {
            showWarning(e.getMessage());
        } catch (SQLException e) {
            e.printStackTrace();
            showDbError(dialog.isCopySelected() ? "No se pudieron copiar los registros." : "No se pudieron mover los registros.");
        }
    }

    public void onDeleteRecords() {
        List<Evidencia> selected = selectedRecords();
        if (selected.isEmpty()) {
            Ui.info(this, NOTICE_TITLE, "Selecciona el registro que deseas eliminar.");
            return;
        }
        String question = selected.size() == 1
            ? "¿Deseas eliminar el registro seleccionado?"
            : "¿Deseas eliminar los " + selected.size() + " registros seleccionados?";
        if (!Ui.confirm(this, question)) {
            return;
        }
        int undeletedFileCount = 0;
        try {
            undeletedFileCount = services.planes.deleteRecords(recordIds(selected));
        } catch (IllegalArgumentException e) {
            showWarning(e.getMessage());
        } catch (SQLException e) {
            e.printStackTrace();
            showDbError("No se pudieron eliminar los registros. No se borró ninguno.");
        }
        loadPlans();
        notifyDataChanged();
        warnUndeletedFiles(undeletedFileCount);
    }

    private List<Integer> recordIds(List<Evidencia> records) {
        List<Integer> ids = new ArrayList<>();
        for (Evidencia record : records) {
            ids.add(record.getIdEvidencia());
        }
        return ids;
    }

    public void onActivatePlan() {
        if (currentPlan == null) {
            Ui.info(this, NOTICE_TITLE, "No hay ningún plan seleccionado.");
            return;
        }
        if (currentPlan.isEsPlantilla()) {
            Ui.info(this, PLAN_TITLE, "Una plantilla no puede darse de alta. Crea un plan desde ella.");
            return;
        }
        if (currentPlan.isActivo()) {
            Ui.info(this, PLAN_TITLE, "Este plan ya está activo en Seguimiento.");
            return;
        }
        String question = "¿Deseas dar de alta \"" + currentPlan.getNombrePlan() + "\" y pasar sus registros a Seguimiento?";
        if (Ui.confirm(this, question)) {
            try {
                services.planes.activatePlan(currentPlan.getIdPlanAcademico());
                loadPlans();
                Ui.info(this, PLAN_TITLE, "Plan dado de alta correctamente.");
                notifyDataChanged();
            } catch (IllegalArgumentException e) {
                showWarning(e.getMessage());
            } catch (SQLException e) {
                e.printStackTrace();
                showDbError("No se pudo dar de alta el plan.");
            }
        }
    }

    public void onDeletePlan() {
        if (currentPlan == null) {
            Ui.info(this, NOTICE_TITLE, "No hay ningún plan para eliminar.");
            return;
        }
        String kind = currentPlan.isEsPlantilla() ? "la plantilla" : "el plan";
        String question = "¿Deseas eliminar " + kind + " \"" + currentPlan.getNombrePlan()
            + "\" junto con todos sus registros y archivos adjuntos? Las versiones derivadas se conservarán.";
        if (Ui.confirm(this, question)) {
            try {
                int undeletedFileCount = services.planes.deletePlan(currentPlan.getIdPlanAcademico());
                loadPlans();
                notifyDataChanged();
                warnUndeletedFiles(undeletedFileCount);
            } catch (SQLException e) {
                e.printStackTrace();
                showDbError("No se pudo eliminar el plan.");
            }
        }
    }

    private void warnUndeletedFiles(int undeletedFileCount) {
        if (undeletedFileCount > 0) {
            Ui.info(this, "Archivos adjuntos", undeletedFileMessage(undeletedFileCount));
        }
    }

    static String undeletedFileMessage(int undeletedFileCount) {
        return "Se eliminó la información, pero " + undeletedFileCount + " archivo(s) adjunto(s) no se pudieron "
            + "borrar del disco (pueden estar abiertos en otro programa o sin permisos). Ciérralos y bórralos de "
            + "la carpeta de adjuntos si ya no los necesitas.";
    }

    private void showWarning(String message) {
        JOptionPane.showMessageDialog(this, message, NOTICE_TITLE, JOptionPane.WARNING_MESSAGE);
    }

    private void showDbError(String message) {
        JOptionPane.showMessageDialog(this, message, "Error", JOptionPane.ERROR_MESSAGE);
    }
}
