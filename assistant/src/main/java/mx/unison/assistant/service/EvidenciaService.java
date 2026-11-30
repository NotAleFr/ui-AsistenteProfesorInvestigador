package mx.unison.assistant.service;

import java.io.File;
import java.io.IOException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import mx.unison.assistant.data.EvidenciaDAO;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.Periodo;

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
    private final DocumentoService documentoService;
    private final AlertaService alertaService;

    public EvidenciaService(EvidenciaDAO evidenciaDAO, DocumentoService documentoService, AlertaService alertaService) {
        this.evidenciaDAO = evidenciaDAO;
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

    // newFiles y removed pueden ser null. Regresa los nombres de adjuntos que no se pudieron borrar del disco.
    public List<String> updateTracking(Evidencia evidencia, List<File> newFiles, List<Documento> removed)
            throws SQLException, IOException {
        if (evidencia == null || evidencia.getIdEvidencia() <= 0) {
            throw new IllegalArgumentException("La evidencia a editar no tiene un ID válido.");
        }
        RegistroValidator.validateRecord(evidencia);
        if (evidencia.getIdEstatus() <= 0 || evidencia.getIdAcreditacion() <= 0) {
            throw new IllegalArgumentException("Selecciona el estatus y la acreditación.");
        }
        validateDates(evidencia);
        validateFiles(newFiles);
        if (evidenciaDAO.findById(evidencia.getIdEvidencia()).isEmpty()) {
            throw new IllegalArgumentException("El registro ya no existe.");
        }

        evidencia.setAnio(Periodo.yearOf(evidencia.getPeriodo()));
        List<Documento> stagedDocuments = stageNewFiles(evidencia, newFiles);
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

    private List<Documento> stageNewFiles(Evidencia evidencia, List<File> newFiles) throws IOException, SQLException {
        if (newFiles == null || newFiles.isEmpty()) {
            return List.of();
        }
        String categoryName = evidenciaDAO.findCategoryNameByType(evidencia.getIdTipoEvidencia())
                .orElseThrow(() -> new IllegalArgumentException("El tipo de actividad seleccionado no existe."));
        List<Documento> stagedDocuments = new ArrayList<>();
        try {
            for (File file : newFiles) {
                stagedDocuments.add(documentoService.stageFile(file, evidencia.getIdEvidencia(), categoryName));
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
