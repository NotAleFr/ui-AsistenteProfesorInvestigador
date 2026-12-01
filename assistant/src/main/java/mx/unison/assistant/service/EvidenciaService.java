package mx.unison.assistant.service;

import java.io.File;
import java.io.IOException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import mx.unison.assistant.data.CatalogoDAO;
import mx.unison.assistant.data.EvidenciaDAO;
import mx.unison.assistant.model.Acreditacion;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;

// Los filtros y la búsqueda los hace la pantalla sobre la lista ya cargada (RF-11, RF-13)
public class EvidenciaService {

    /** Indicadores de la parte superior de Seguimiento (RF-12). */
    public record ResumenIndicadores(
            int total,
            int entregadas,
            int pendientes,
            int enProceso,
            double porcentajeAvance
    ) {}

    private final EvidenciaDAO evidenciaDAO;
    private final CatalogoDAO catalogoDAO;
    private final DocumentoService documentoService;
    private final AlertaService alertaService;

    public EvidenciaService(EvidenciaDAO evidenciaDAO, CatalogoDAO catalogoDAO,
                            DocumentoService documentoService, AlertaService alertaService) {
        this.evidenciaDAO = evidenciaDAO;
        this.catalogoDAO = catalogoDAO;
        this.documentoService = documentoService;
        this.alertaService = alertaService;
    }

    public List<Evidencia> findForTracking() throws SQLException {
        return evidenciaDAO.findActive();
    }

    public Optional<Evidencia> findById(int idEvidencia) throws SQLException {
        return evidenciaDAO.findById(idEvidencia);
    }

    public ResumenIndicadores countByStatus(List<Evidencia> evidencias) {
        int total = evidencias.size();
        int entregadas = 0;
        int pendientes = 0;
        int enProceso = 0;

        for (Evidencia ev : evidencias) {
            String est = ev.getNombreEstatus() != null ? ev.getNombreEstatus() : "";
            if ("Entregado".equalsIgnoreCase(est)) {
                entregadas++;
            } else if ("En proceso".equalsIgnoreCase(est)) {
                enProceso++;
            } else {
                pendientes++;
            }
        }

        double avance = (total == 0) ? 0.0 : (entregadas * 100.0) / total;
        return new ResumenIndicadores(total, entregadas, pendientes, enProceso, avance);
    }

    /**
     * Guarda el seguimiento de una evidencia (RF-14): estatus, acreditación, opción, fechas, notas y adjuntos.
     * Título, periodo, año, tipo y plan se toman de lo guardado y no cambian.
     *
     * @param evidencia evidencia con los campos de seguimiento editados.
     * @param newFiles archivos a adjuntar; puede ser null.
     * @param removed adjuntos a quitar; puede ser null.
     * @return nombres de adjuntos que no se pudieron borrar del disco.
     * @throws IllegalArgumentException si falta el estatus, la acreditación no aplica al tipo,
     *                                  las fechas no son válidas o el registro ya no existe.
     * @throws IllegalStateException si el plan del registro ya no está activo.
     */
    public List<String> updateTracking(Evidencia evidencia, List<File> newFiles, List<Documento> removed)
            throws SQLException, IOException {
        if (evidencia == null || evidencia.getIdEvidencia() <= 0) {
            throw new IllegalArgumentException("La evidencia a editar no tiene un ID válido.");
        }
        if (evidencia.getIdEstatus() <= 0) {
            throw new IllegalArgumentException("Selecciona el estatus.");
        }
        validateDates(evidencia);
        validateFiles(newFiles);
        Optional<Evidencia> saved = evidenciaDAO.findById(evidencia.getIdEvidencia());
        if (saved.isEmpty()) {
            throw new IllegalArgumentException(EvidenciaDAO.MISSING_RECORD_MESSAGE);
        }
        Evidencia existing = saved.get();
        keepRegistrationFields(existing, evidencia);
        applyAccreditationRules(existing, evidencia);

        List<Documento> stagedDocuments = stageNewFiles(existing, newFiles);
        try {
            evidenciaDAO.saveTrackingChanges(evidencia, stagedDocuments, removed);
        } catch (SQLException | RuntimeException e) {
            deleteFilesQuietly(stagedDocuments);
            throw e;
        }

        // Los archivos anteriores se borran en disco solo después de confirmar la transacción en BD
        List<String> undeletedFileNames = deleteFilesReturningFailedNames(removed);
        refreshAlertsAfterCommit();
        return undeletedFileNames;
    }

    // Los datos de alta no se editan en Seguimiento (RF-14): se copian de lo guardado
    private void keepRegistrationFields(Evidencia existing, Evidencia evidencia) {
        evidencia.setTitulo(existing.getTitulo());
        evidencia.setAnio(existing.getAnio());
        evidencia.setPeriodo(existing.getPeriodo());
        evidencia.setIdTipoEvidencia(existing.getIdTipoEvidencia());
        evidencia.setIdPlanAcademico(existing.getIdPlanAcademico());
    }

    // Si el tipo no usa acreditación se conserva la guardada; si la usa, debe ser una permitida (RF-27)
    private void applyAccreditationRules(Evidencia existing, Evidencia evidencia) throws SQLException {
        List<Acreditacion> allowedAccreditations =
                catalogoDAO.findAllowedAccreditations(existing.getIdTipoEvidencia());
        if (allowedAccreditations.isEmpty()) {
            evidencia.setIdAcreditacion(existing.getIdAcreditacion());
            return;
        }
        for (Acreditacion allowed : allowedAccreditations) {
            if (allowed.getIdAcreditacion() == evidencia.getIdAcreditacion()) {
                return;
            }
        }
        throw new IllegalArgumentException("Selecciona una acreditación válida para este tipo de actividad.");
    }

    private List<Documento> stageNewFiles(Evidencia existing, List<File> newFiles) throws IOException, SQLException {
        if (newFiles == null || newFiles.isEmpty()) {
            return List.of();
        }
        int categoryId = evidenciaDAO.findCategoryIdByType(existing.getIdTipoEvidencia())
                .orElseThrow(() -> new IllegalArgumentException("El tipo de actividad seleccionado no existe."));
        List<Documento> stagedDocuments = new ArrayList<>();
        try {
            for (File file : newFiles) {
                stagedDocuments.add(documentoService.stageFile(file, existing.getIdEvidencia(), categoryId));
            }
        } catch (IOException e) {
            deleteFilesQuietly(stagedDocuments);
            throw e;
        }
        return stagedDocuments;
    }

    private List<String> deleteFilesReturningFailedNames(List<Documento> documents) {
        if (documents == null || documents.isEmpty()) {
            return List.of();
        }
        List<String> undeletedFileNames = new ArrayList<>();
        for (Documento doc : documents) {
            if (!documentoService.deleteFile(doc)) {
                undeletedFileNames.add(formatUndeletedFileLabel(doc));
            }
        }
        return undeletedFileNames;
    }

    private String formatUndeletedFileLabel(Documento doc) {
        String originalName = doc.getNombreOriginal();
        String storedPath = doc.getRutaAlmacenamiento();
        boolean hasOriginal = originalName != null && !originalName.isBlank();
        boolean hasStored = storedPath != null && !storedPath.isBlank();
        if (hasOriginal && hasStored) {
            return originalName + " (" + storedPath + ")";
        }
        return hasOriginal ? originalName : storedPath;
    }

    private void deleteFilesQuietly(List<Documento> documents) {
        if (documents == null) {
            return;
        }
        for (Documento doc : documents) {
            documentoService.deleteFile(doc);
        }
    }

    private void refreshAlertsAfterCommit() {
        try {
            alertaService.checkAlerts();
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    private void validateDates(Evidencia ev) {
        LocalDate startDate = parseIsoDate(ev.getFechaInicio(), "fecha de inicio");
        LocalDate endDate = parseIsoDate(ev.getFechaFinalizacion(), "fecha de finalización");
        if (startDate != null && endDate != null && endDate.isBefore(startDate)) {
            throw new IllegalArgumentException("La fecha de finalización no puede ser anterior a la fecha de inicio.");
        }
        ev.setFechaInicio(startDate != null ? startDate.toString() : null);
        ev.setFechaFinalizacion(endDate != null ? endDate.toString() : null);
    }

    private LocalDate parseIsoDate(String rawDate, String fieldName) {
        if (rawDate == null || rawDate.isBlank()) {
            return null;
        }
        String trimmed = rawDate.trim();
        if (trimmed.length() != 10) {
            throw new IllegalArgumentException("La " + fieldName + " debe tener el formato AAAA-MM-DD.");
        }
        try {
            return LocalDate.parse(trimmed);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("La " + fieldName + " no es válida. Usa el formato AAAA-MM-DD.");
        }
    }

    private void validateFiles(List<File> files) throws IOException {
        if (files == null) {
            return;
        }
        for (File file : files) {
            documentoService.validate(file);
        }
    }
}
