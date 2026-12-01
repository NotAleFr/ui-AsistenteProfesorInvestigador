package mx.unison.assistant.ui.dialogs;

import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;

import mx.unison.assistant.model.*;
import mx.unison.assistant.service.AppServices;
import mx.unison.assistant.ui.common.DialogBar;
import mx.unison.assistant.ui.common.TableCopySupport;
import mx.unison.assistant.ui.common.Ui;

// Edición del seguimiento de una evidencia (RF-13).
public class SeguimientoDialog extends JDialog {

    private static final int NONE_OPTION_ID = 0;
    private static final String EMPTY_VALUE = "—";

    final AppServices services;

    // Datos de alta: se pueden seleccionar y copiar, pero no editar
    JTextField titleField = readOnlyField();
    JTextField periodField = readOnlyField();
    JTextField categoryField = readOnlyField();
    JTextField typeField = readOnlyField();
    JTextField startDateField = new JTextField();
    JTextField dueDateField = new JTextField();

    // Campos editables
    JComboBox<Estatus> statusCombo = new JComboBox<>();
    JComboBox<Acreditacion> accreditationCombo = new JComboBox<>();
    // Se oculta si el tipo de actividad no usa acreditación
    JPanel accreditationField;
    JComboBox<Opcion> optionCombo = new JComboBox<>();

    JPanel documentsPanel = new JPanel();
    JTextArea notesArea = new JTextArea(4, 24);
    JTextArea definitionArea = infoTextArea();
    JTextArea accreditationInfoArea = infoTextArea();

    Evidencia sourceEvidence;
    List<Documento> existingDocuments = new ArrayList<>();
    List<File> newFiles = new ArrayList<>();
    List<Documento> removedDocuments = new ArrayList<>();
    boolean saved = false;

    public SeguimientoDialog(Window owner, AppServices services) {
        super(owner, "Seguimiento de evidencia", ModalityType.APPLICATION_MODAL);

        this.services = services;
        try {
            for (Estatus st : services.catalogo.getStatuses()) {
                statusCombo.addItem(st);
            }
        } catch (SQLException e) {
            e.printStackTrace();
            JOptionPane.showMessageDialog(this, "No se pudieron cargar los catálogos.", "Error", JOptionPane.ERROR_MESSAGE);
        }

        setLayout(new BorderLayout());
        setSize(980, 640);
        setMinimumSize(new Dimension(880, 560));
        setLocationRelativeTo(owner);

        installCopySupport();

        add(DialogBar.header("Seguimiento de evidencia", () -> dispose()), BorderLayout.NORTH);
        add(createBody(), BorderLayout.CENTER);
        add(createFooter(), BorderLayout.SOUTH);

        refreshDocumentsList();
    }

    private void installCopySupport() {
        TableCopySupport.makeCopyable(titleField);
        TableCopySupport.makeCopyable(periodField);
        TableCopySupport.makeCopyable(categoryField);
        TableCopySupport.makeCopyable(typeField);
        TableCopySupport.makeCopyable(definitionArea);
        TableCopySupport.makeCopyable(accreditationInfoArea);
        TableCopySupport.install(statusCombo);
        TableCopySupport.install(accreditationCombo);
        TableCopySupport.install(optionCombo);
    }

    private static JTextField readOnlyField() {
        JTextField field = new JTextField();
        field.setEditable(false);
        field.setOpaque(false);
        field.setBorder(BorderFactory.createEmptyBorder());
        return field;
    }

    private static JTextArea infoTextArea() {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setOpaque(false);
        area.setBorder(BorderFactory.createEmptyBorder());
        return area;
    }

    private JPanel createBody() {
        JPanel body = new JPanel(new BorderLayout(0, 14));
        body.setBackground(Color.WHITE);
        body.setBorder(BorderFactory.createEmptyBorder(4, 24, 16, 24));

        // Fila de arriba: título y periodo (solo lectura) y las dos fechas editables
        JPanel topRow = new JPanel(new GridBagLayout());
        topRow.setOpaque(false);
        addCell(topRow, Ui.field("Título", titleField), 0, 2.0);
        addCell(topRow, Ui.field("Periodo", periodField), 1, 1.0);
        addCell(topRow, Ui.field("Fecha de inicio", startDateField), 2, 1.0);
        addCell(topRow, Ui.field("Fecha límite", dueDateField), 3, 1.0);

        JPanel content = new JPanel(new BorderLayout(16, 0));
        content.setOpaque(false);
        content.add(createLeftArea(), BorderLayout.CENTER);
        content.add(createTypeInfoPanel(), BorderLayout.EAST);

        body.add(topRow, BorderLayout.NORTH);
        body.add(content, BorderLayout.CENTER);
        return body;
    }

    // Columnas en una fila; weight indica qué tanto crece cada una
    private static void addCell(JPanel row, JComponent component, int column, double weight) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = column;
        constraints.gridy = 0;
        constraints.weightx = weight;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.anchor = GridBagConstraints.NORTHWEST;
        if (column > 0) {
            constraints.insets = new Insets(0, 12, 0, 0);
        }
        row.add(component, constraints);
    }

    private JPanel createLeftArea() {
        JPanel registrationRow = new JPanel(new GridLayout(1, 2, 12, 0));
        registrationRow.setOpaque(false);
        registrationRow.add(Ui.field("Categoría", categoryField));
        registrationRow.add(Ui.field("Tipo de actividad", typeField));

        JLabel editableTitle = new JLabel("Campos editables");
        editableTitle.putClientProperty("FlatLaf.style", "font: semibold +1");

        accreditationField = Ui.field("Acreditación", accreditationCombo);
        JPanel editableRow = new JPanel(new GridBagLayout());
        editableRow.setOpaque(false);
        addCell(editableRow, Ui.field("Estatus", statusCombo), 0, 1.0);
        addCell(editableRow, accreditationField, 1, 1.0);
        addCell(editableRow, Ui.field("Opción", optionCombo), 2, 2.0);

        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.setOpaque(false);
        addStacked(north, registrationRow);
        north.add(Box.createVerticalStrut(12));
        addStacked(north, new JSeparator());
        north.add(Box.createVerticalStrut(12));
        addStacked(north, editableTitle);
        north.add(Box.createVerticalStrut(8));
        addStacked(north, editableRow);

        JPanel bottom = new JPanel(new GridLayout(1, 2, 16, 0));
        bottom.setOpaque(false);
        bottom.add(createDocumentsBox());
        bottom.add(Ui.noteBox("Notas adicionales de la evidencia", notesArea));

        JPanel leftArea = new JPanel(new BorderLayout(0, 14));
        leftArea.setOpaque(false);
        leftArea.add(north, BorderLayout.NORTH);
        leftArea.add(bottom, BorderLayout.CENTER);
        return leftArea;
    }

    private static void addStacked(JPanel stack, JComponent component) {
        component.setAlignmentX(Component.LEFT_ALIGNMENT);
        component.setMaximumSize(new Dimension(Integer.MAX_VALUE, component.getPreferredSize().height));
        stack.add(component);
    }

    // Cuadro gris de la derecha con la definición y la acreditación del catálogo PEDPD
    private JPanel createTypeInfoPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBackground(UIManager.getColor("Panel.subtleBackground"));
        panel.setBorder(BorderFactory.createCompoundBorder(
            Ui.lineBorder(),
            BorderFactory.createEmptyBorder(12, 14, 12, 14)
        ));

        JLabel definitionTitle = new JLabel("Definición");
        definitionTitle.putClientProperty("FlatLaf.style", "font: semibold +1");
        JLabel accreditationTitle = new JLabel("Acreditación");
        accreditationTitle.putClientProperty("FlatLaf.style", "font: semibold +1");

        definitionTitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        definitionArea.setAlignmentX(Component.LEFT_ALIGNMENT);
        accreditationTitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        accreditationInfoArea.setAlignmentX(Component.LEFT_ALIGNMENT);

        panel.add(definitionTitle);
        panel.add(Box.createVerticalStrut(6));
        panel.add(definitionArea);
        panel.add(Box.createVerticalStrut(12));
        panel.add(accreditationTitle);
        panel.add(Box.createVerticalStrut(6));
        panel.add(accreditationInfoArea);

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setBackground(UIManager.getColor("Panel.subtleBackground"));
        wrapper.add(panel, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(wrapper);
        scroll.setBorder(null);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setPreferredSize(new Dimension(320, 0));

        JPanel box = new JPanel(new BorderLayout());
        box.setOpaque(false);
        box.add(scroll, BorderLayout.CENTER);
        return box;
    }

    private JPanel createFooter() {
        return DialogBar.footer(
            FlowLayout.LEFT,
            Ui.primaryButton("+ Guardar seguimiento", () -> onSave())
        );
    }

    private JPanel createDocumentsBox() {
        JPanel box = new JPanel(new BorderLayout(0, 8));
        box.setOpaque(false);

        JButton attachButton = Ui.secondaryButton("Adjuntar documentos", () -> onAttachDocuments());

        documentsPanel.setLayout(new BoxLayout(documentsPanel, BoxLayout.Y_AXIS));
        documentsPanel.setBackground(Color.WHITE);

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setBackground(Color.WHITE);
        wrapper.add(documentsPanel, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(wrapper);
        scroll.setBorder(null);

        box.add(attachButton, BorderLayout.NORTH);
        box.add(scroll, BorderLayout.CENTER);
        return box;
    }

    private void refreshDocumentsList() {
        documentsPanel.removeAll();
        int totalItems = existingDocuments.size() + newFiles.size();
        if (totalItems == 0) {
            JLabel empty = new JLabel("Sin archivos adjuntos");
            empty.setForeground(UIManager.getColor("Text.tertiaryForeground"));
            documentsPanel.add(empty);
        } else {
            for (int i = 0; i < existingDocuments.size(); i++) {
                int idx = i;
                Documento existingDocument = existingDocuments.get(i);
                String name = existingDocument.getNombreOriginal();
                documentsPanel.add(createDocumentPill(
                    name,
                    () -> openFile(services.documentos.resolveFile(existingDocument)),
                    () -> onRemoveExistingDocument(idx)
                ));
                documentsPanel.add(Box.createVerticalStrut(8));
            }
            for (int i = 0; i < newFiles.size(); i++) {
                int idx = i;
                File pendingFile = newFiles.get(i);
                String name = pendingFile.getName();
                documentsPanel.add(createDocumentPill(
                    name,
                    () -> openFile(pendingFile.toPath()),
                    () -> onRemoveNewFile(idx)
                ));
                documentsPanel.add(Box.createVerticalStrut(8));
            }
        }
        documentsPanel.revalidate();
        documentsPanel.repaint();
    }

    private JPanel createDocumentPill(String docName, Runnable onOpen, Runnable onRemove) {
        JPanel pill = new JPanel(new BorderLayout(8, 0));
        pill.setBackground(UIManager.getColor("Note.background"));
        pill.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 6));
        pill.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        pill.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel nameLabel = new JLabel(docName);
        nameLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        nameLabel.setToolTipText("Abrir archivo");
        nameLabel.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                onOpen.run();
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                nameLabel.setText("<html><u>" + escapeHtml(docName) + "</u></html>");
            }

            @Override
            public void mouseExited(MouseEvent e) {
                nameLabel.setText(docName);
            }
        });

        JButton removeButton = Ui.button("×", "pillClose", onRemove);
        removeButton.setToolTipText("Quitar archivo");

        pill.add(nameLabel, BorderLayout.CENTER);
        pill.add(removeButton, BorderLayout.EAST);
        return pill;
    }

    private void openFile(Path filePath) {
        if (filePath == null || !Files.exists(filePath)) {
            JOptionPane.showMessageDialog(this, "El archivo ya no existe en el equipo.", "Archivo no encontrado", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            JOptionPane.showMessageDialog(this, "Este sistema no permite abrir archivos directamente desde la aplicación.", "Aviso", JOptionPane.WARNING_MESSAGE);
            return;
        }
        try {
            Desktop.getDesktop().open(filePath.toFile());
        } catch (IOException | UnsupportedOperationException e) {
            JOptionPane.showMessageDialog(this, "No se pudo abrir el archivo seleccionado.", "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void onSave() {
        if (statusCombo.getSelectedItem() == null) {
            Ui.info(this, "Aviso", "Selecciona el estatus.");
            return;
        }
        // La opción solo es obligatoria si el tipo tiene opciones (Apéndice B)
        if (optionCombo.getItemCount() > 0 && optionCombo.getSelectedItem() == null) {
            Ui.info(this, "Aviso", "Selecciona una opción para este tipo de actividad.");
            return;
        }
        if (accreditationField.isVisible() && accreditationCombo.getSelectedItem() == null) {
            Ui.info(this, "Aviso", "Selecciona una acreditación válida para este tipo de actividad.");
            return;
        }
        String startDateIso;
        String dueDateIso;
        try {
            startDateIso = Fechas.toIso(startDateField.getText());
            dueDateIso = Fechas.toIso(dueDateField.getText());
            if (startDateIso != null && dueDateIso != null && dueDateIso.compareTo(startDateIso) < 0) {
                Ui.info(this, "Aviso", "La fecha límite no puede ser anterior a la fecha de inicio.");
                return;
            }
        } catch (IllegalArgumentException e) {
            Ui.info(this, "Aviso", e.getMessage());
            return;
        }
        if (!removedDocuments.isEmpty() && !Ui.confirm(this, removeDocumentsConfirmMessage(removedDocuments))) {
            return;
        }
        Evidencia updatedEvidence = buildEvidence(startDateIso, dueDateIso);
        List<String> undeletedFileNames;
        try {
            undeletedFileNames = services.evidencias.updateTracking(updatedEvidence, newFiles, removedDocuments);
        } catch (IllegalArgumentException | IllegalStateException e) {
            JOptionPane.showMessageDialog(this, e.getMessage(), "Aviso", JOptionPane.WARNING_MESSAGE);
            return;
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, e.getMessage(), "Error de archivo", JOptionPane.ERROR_MESSAGE);
            return;
        } catch (SQLException e) {
            e.printStackTrace();
            JOptionPane.showMessageDialog(this, "No se pudo guardar el seguimiento.", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }
        saved = true;
        if (!undeletedFileNames.isEmpty()) {
            Ui.info(this, "Archivos adjuntos", undeletedFilesMessage(undeletedFileNames));
        }
        dispose();
    }

    static String removeDocumentsConfirmMessage(List<Documento> removedDocuments) {
        if (removedDocuments.size() == 1) {
            String fileName = removedDocuments.get(0).getNombreOriginal();
            return "¿Deseas eliminar el archivo adjunto \"" + fileName + "\" de forma permanente al guardar?";
        }
        return "¿Deseas eliminar " + removedDocuments.size() + " archivos adjuntos de forma permanente al guardar?";
    }

    static String undeletedFilesMessage(List<String> undeletedFileNames) {
        return "Se guardó el seguimiento. Adjuntos pendientes de borrar: "
                + String.join(", ", undeletedFileNames)
                + ". Ciérralos si están abiertos en otro programa y bórralos de la carpeta de adjuntos si ya no los necesitas.";
    }

    // Formatos permitidos por RF-14. El filtro por defecto es .pdf y .jpg, según el Artículo 24 del Reglamento PDEPD
    public void onAttachDocuments() {
        FileNameExtensionFilter preferred = new FileNameExtensionFilter("PDF o JPG (.pdf, .jpg, .jpeg)", "pdf", "jpg", "jpeg");
        FileNameExtensionFilter allowed = new FileNameExtensionFilter(
            "Formatos permitidos (.pdf, .jpg, .jpeg, .png, .docx, .xlsx)",
            "pdf", "jpg", "jpeg", "png", "docx", "xlsx"
        );

        JFileChooser chooser = new JFileChooser();
        chooser.setMultiSelectionEnabled(true);
        chooser.setAcceptAllFileFilterUsed(false);
        chooser.addChoosableFileFilter(preferred);
        chooser.addChoosableFileFilter(allowed);
        chooser.setFileFilter(preferred);

        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            if (addUniqueStagedFiles(newFiles, chooser.getSelectedFiles())) {
                refreshDocumentsList();
            }
        }
    }

    static boolean addUniqueStagedFiles(List<File> stagedFiles, File[] selectedFiles) {
        if (selectedFiles == null || selectedFiles.length == 0) {
            return false;
        }
        boolean addedAny = false;
        for (File candidateFile : selectedFiles) {
            if (candidateFile == null || isFileAlreadyStaged(stagedFiles, candidateFile)) {
                continue;
            }
            stagedFiles.add(candidateFile);
            addedAny = true;
        }
        return addedAny;
    }

    private static boolean isFileAlreadyStaged(List<File> stagedFiles, File candidateFile) {
        Path candidatePath = candidateFile.toPath().toAbsolutePath().normalize();
        for (File stagedFile : stagedFiles) {
            if (stagedFile != null && stagedFile.toPath().toAbsolutePath().normalize().equals(candidatePath)) {
                return true;
            }
        }
        return false;
    }

    private void onRemoveExistingDocument(int index) {
        if (index >= 0 && index < existingDocuments.size()) {
            Documento removed = existingDocuments.remove(index);
            removedDocuments.add(removed);
            refreshDocumentsList();
        }
    }

    private void onRemoveNewFile(int index) {
        if (index >= 0 && index < newFiles.size()) {
            newFiles.remove(index);
            refreshDocumentsList();
        }
    }

    // Carga las opciones, acreditaciones y definición del tipo guardado.
    private void loadTypeDetails(Evidencia ev) {
        optionCombo.removeAllItems();
        accreditationCombo.removeAllItems();
        definitionArea.setText("");
        accreditationInfoArea.setText("");
        typeField.setText(textOrEmpty(ev.getNombreTipoEvidencia()));

        try {
            for (Opcion opt : services.catalogo.getOptions(ev.getIdTipoEvidencia())) {
                optionCombo.addItem(opt);
            }
            for (Acreditacion acc : services.catalogo.findAllowedAccreditations(ev.getIdTipoEvidencia())) {
                accreditationCombo.addItem(acc);
            }
            for (TipoEvidencia type : services.catalogo.getAllTypes()) {
                if (type.getIdTipoEvidencia() == ev.getIdTipoEvidencia()) {
                    typeField.setText(type.getClaveTipoEvidencia() + " " + type.getNombreTipoEvidencia());
                    definitionArea.setText(textOrDash(type.getDefinicionTipoEvidencia()));
                    accreditationInfoArea.setText(textOrDash(type.getContenidoAcreditacion()));
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
            JOptionPane.showMessageDialog(this, "No se pudo cargar el catálogo del tipo de actividad.", "Error", JOptionPane.ERROR_MESSAGE);
        }

        optionCombo.setEnabled(optionCombo.getItemCount() > 0);
        // Si el tipo no tiene acreditaciones válidas, el campo no aplica y se oculta
        accreditationField.setVisible(accreditationCombo.getItemCount() > 0);
        typeField.setToolTipText(typeField.getText());
        typeField.setCaretPosition(0);
    }

    private static String textOrEmpty(String text) {
        if (text == null) {
            return "";
        }
        return text;
    }

    private static String textOrDash(String text) {
        if (text == null || text.isBlank()) {
            return EMPTY_VALUE;
        }
        return text.trim();
    }

    // Pone el texto en un campo de solo lectura y deja ver el inicio aunque sea largo
    private static void showReadOnly(JTextField field, String text) {
        field.setText(textOrEmpty(text));
        field.setToolTipText(field.getText());
        field.setCaretPosition(0);
    }

    public void fill(Evidencia ev) {
        this.sourceEvidence = ev;

        showReadOnly(titleField, ev.getTitulo());
        showReadOnly(periodField, ev.getPeriodo());
        showReadOnly(categoryField, ev.getNombreCategoria());

        for (int i = 0; i < statusCombo.getItemCount(); i++) {
            if (statusCombo.getItemAt(i).getIdEstatus() == ev.getIdEstatus()) {
                statusCombo.setSelectedIndex(i);
                break;
            }
        }

        loadTypeDetails(ev);
        if (ev.getIdOpcion() > 0 && optionCombo.getItemCount() > 0) {
            for (int i = 0; i < optionCombo.getItemCount(); i++) {
                if (optionCombo.getItemAt(i).getIdOpcion() == ev.getIdOpcion()) {
                    optionCombo.setSelectedIndex(i);
                    break;
                }
            }
        } else if (optionCombo.getItemCount() > 0) {
            optionCombo.setSelectedIndex(0);
        }

        // Si la acreditación guardada no es válida para el tipo, no se elige otra por el usuario:
        // el combo queda vacío y al guardar se pide elegir una
        accreditationCombo.setSelectedIndex(-1);
        for (int i = 0; i < accreditationCombo.getItemCount(); i++) {
            if (accreditationCombo.getItemAt(i).getIdAcreditacion() == ev.getIdAcreditacion()) {
                accreditationCombo.setSelectedIndex(i);
                break;
            }
        }

        // Valores por defecto de la Tabla 3 (RF-14): el inicio es hoy y
        // el fin es el último día del periodo escolar actual. Si ya había un fin pasado sin inicio,
        // el inicio queda vacío para no bloquear el guardado.
        startDateField.setText(defaultStartDateText(ev.getFechaInicio(), ev.getFechaFinalizacion(), LocalDate.now()));

        String dueScreen;
        if (ev.getFechaFinalizacion() != null && !ev.getFechaFinalizacion().isBlank()) {
            dueScreen = Fechas.toScreen(ev.getFechaFinalizacion());
        } else {
            dueScreen = Fechas.toScreen(Periodo.endOf(Periodo.current()));
        }
        dueDateField.setText(dueScreen);
        notesArea.setText(textOrEmpty(ev.getDescripcion()));

        existingDocuments.clear();
        newFiles.clear();
        removedDocuments.clear();
        if (ev.getDocumentos() != null) {
            existingDocuments.addAll(ev.getDocumentos());
        }
        refreshDocumentsList();
    }

    static String defaultStartDateText(String startIso, String dueIso, LocalDate today) {
        if (startIso != null && !startIso.isBlank()) {
            return Fechas.toScreen(startIso);
        }
        if (dueIso != null && !dueIso.isBlank()) {
            try {
                if (LocalDate.parse(dueIso.trim()).isBefore(today)) {
                    return "";
                }
            } catch (java.time.format.DateTimeParseException ignored) {
                // Si la fecha guardada no está en ISO, se deja el valor por defecto
            }
        }
        return Fechas.toScreen(today);
    }

    public boolean isSaved() {
        return saved;
    }

    // Solo se mandan los campos de seguimiento; el servicio conserva los datos de alta guardados
    Evidencia buildEvidence(String startDateIso, String dueDateIso) {
        Evidencia ev = new Evidencia();
        if (sourceEvidence != null) {
            ev.setIdEvidencia(sourceEvidence.getIdEvidencia());
            ev.setIdPlanAcademico(sourceEvidence.getIdPlanAcademico());
            ev.setIdTipoEvidencia(sourceEvidence.getIdTipoEvidencia());
            ev.setIdAcreditacion(sourceEvidence.getIdAcreditacion());
            ev.setDocumentos(sourceEvidence.getDocumentos());
        }

        String notes = notesArea.getText();
        if (notes.isBlank()) {
            ev.setDescripcion(null);
        } else {
            ev.setDescripcion(notes);
        }

        Estatus selectedStatus = (Estatus) statusCombo.getSelectedItem();
        if (selectedStatus != null) {
            ev.setIdEstatus(selectedStatus.getIdEstatus());
            ev.setNombreEstatus(selectedStatus.getNombreEstatus());
        }

        Opcion selectedOption = (Opcion) optionCombo.getSelectedItem();
        if (optionCombo.isEnabled() && selectedOption != null) {
            ev.setIdOpcion(selectedOption.getIdOpcion());
            ev.setNombreOpcion(selectedOption.getNombreOpcion());
            ev.setPuntajeOpcion(selectedOption.getPuntajeOpcion());
        } else {
            ev.setIdOpcion(NONE_OPTION_ID);
        }

        Acreditacion selectedAcc = (Acreditacion) accreditationCombo.getSelectedItem();
        if (accreditationField.isVisible() && selectedAcc != null) {
            ev.setIdAcreditacion(selectedAcc.getIdAcreditacion());
            ev.setNombreAcreditacion(selectedAcc.getNombreAcreditacion());
        }

        ev.setFechaInicio(startDateIso);
        ev.setFechaFinalizacion(dueDateIso);
        return ev;
    }
}
