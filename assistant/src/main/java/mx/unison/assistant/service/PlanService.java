package mx.unison.assistant.service;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import mx.unison.assistant.data.CatalogoDAO;
import mx.unison.assistant.data.EvidenciaDAO;
import mx.unison.assistant.data.PlanAcademicoDAO;
import mx.unison.assistant.model.Acreditacion;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.Periodo;
import mx.unison.assistant.model.PlanAcademico;

// No hay savePlan(): cada registro se guarda al agregarlo, así que un plan nuevo ya es un borrador (RF-07)
public class PlanService {

    /** Modalidades del diálogo "Duplicar o versionar" (RF-24, RF-25). */
    public enum DuplicateMode {
        // Mismo linaje: conserva el vínculo con el plan de origen (pueden coexistir activas)
        NEW_VERSION,
        // Linaje nuevo, sin vínculo al plan de origen
        INDEPENDENT_COPY,
        // Plantilla reutilizable que nunca se da de alta
        TEMPLATE
    }

    public static final int MIN_YEAR = 1900;
    public static final int MAX_YEAR = 2200;
    // Valor interno de Evidencia.IdAcreditacion cuando el tipo no usa acreditación (Pendiente)
    private static final int DEFAULT_ACCREDITATION_ID = 1;

    private final PlanAcademicoDAO planDAO;
    private final EvidenciaDAO evidenciaDAO;
    private final CatalogoDAO catalogoDAO;
    private final DocumentoService documentoService;
    private final AlertaService alertaService;

    public PlanService(PlanAcademicoDAO planDAO, EvidenciaDAO evidenciaDAO, CatalogoDAO catalogoDAO,
                       DocumentoService documentoService, AlertaService alertaService) {
        this.planDAO = planDAO;
        this.evidenciaDAO = evidenciaDAO;
        this.catalogoDAO = catalogoDAO;
        this.documentoService = documentoService;
        this.alertaService = alertaService;
    }

    // Planes regulares, sin plantillas (RF-02)
    public List<PlanAcademico> listPlans() throws SQLException {
        return planDAO.findAll();
    }

    public List<PlanAcademico> listTemplates() throws SQLException {
        return planDAO.findTemplates();
    }

    public Optional<PlanAcademico> findPlanById(int idPlanAcademico) throws SQLException {
        return planDAO.findById(idPlanAcademico);
    }

    public PlanAcademico createPlan(String nombre, int anio, String periodo) throws SQLException {
        PlanAcademico plan = newValidatedPlan(nombre, anio, periodo, false);
        planDAO.insert(plan);
        return reload(plan);
    }

    /**
     * Copia un plan o plantilla con sus registros base en estatus Pendiente y sin adjuntos (RF-24, RF-25).
     *
     * @param sourcePlanId plan o plantilla de origen.
     * @param mode nueva versión, copia independiente o plantilla.
     * @param newName nombre de la copia, único entre planes o entre plantillas según el modo.
     * @param anio año de la copia.
     * @param periodo periodo de la copia; si cambia respecto al origen, los registros toman este periodo.
     * @return la copia guardada, en Borrador.
     * @throws IllegalArgumentException si el origen no existe, los datos no son válidos o el modo no aplica.
     * @throws SQLException si falla la base de datos; en ese caso no se guarda nada.
     */
    public PlanAcademico duplicatePlan(int sourcePlanId, DuplicateMode mode, String newName, int anio, String periodo)
            throws SQLException {
        if (mode == null) {
            throw new IllegalArgumentException("Elige cómo quieres duplicar el plan.");
        }
        PlanAcademico source = requirePlan(sourcePlanId);
        if (mode == DuplicateMode.NEW_VERSION && source.isEsPlantilla()) {
            throw new IllegalArgumentException("Una plantilla no tiene versiones. Crea un plan desde la plantilla.");
        }
        PlanAcademico copy = newValidatedPlan(newName, anio, periodo, mode == DuplicateMode.TEMPLATE);
        if (mode == DuplicateMode.NEW_VERSION) {
            copy.setIdPlanOrigen(source.getIdPlanAcademico());
        }
        // Si cambia el periodo del plan, se aplica a todos los registros copiados.
        String targetPeriod = periodo.equals(source.getPeriodoPlan()) ? null : periodo;
        planDAO.insertWithBaseRecords(copy, sourcePlanId, source.isEsPlantilla(), targetPeriod);
        return reload(copy);
    }

    /**
     * Crea un plan regular en Borrador con los registros base de una plantilla (RF-25).
     * Los registros toman el periodo del plan nuevo, quedan en Pendiente y sin adjuntos.
     */
    public PlanAcademico createPlanFromTemplate(int templateId, String newName, int anio, String periodo)
            throws SQLException {
        PlanAcademico template = requirePlan(templateId);
        if (!template.isEsPlantilla()) {
            throw new IllegalArgumentException("El plan de origen no es una plantilla.");
        }
        PlanAcademico plan = newValidatedPlan(newName, anio, periodo, false);
        planDAO.insertWithBaseRecords(plan, templateId, true, periodo);
        return reload(plan);
    }

    // Valida nombre, año y periodo; el nombre es único entre planes o entre plantillas
    private PlanAcademico newValidatedPlan(String nombre, int anio, String periodo, boolean template)
            throws SQLException {
        if (nombre == null || nombre.isBlank()) {
            throw new IllegalArgumentException("El nombre del plan académico es obligatorio.");
        }
        if (anio < MIN_YEAR || anio > MAX_YEAR) {
            throw new IllegalArgumentException("El año del plan debe estar entre " + MIN_YEAR + " y " + MAX_YEAR + ".");
        }
        if (!Periodo.isValid(periodo)) {
            throw new IllegalArgumentException("El periodo debe tener el formato YYYY-1 o YYYY-2.");
        }
        if (Periodo.yearOf(periodo) != anio) {
            throw new IllegalArgumentException("El periodo debe pertenecer al año del plan.");
        }
        String trimmedName = nombre.trim();
        if (planNameExists(trimmedName, template)) {
            if (template) {
                throw new IllegalArgumentException("Ya existe una plantilla con ese nombre.");
            }
            throw new IllegalArgumentException("Ya existe un plan académico con ese nombre.");
        }
        PlanAcademico plan = new PlanAcademico(0, trimmedName, anio, periodo);
        plan.setEsPlantilla(template);
        return plan;
    }

    // Se compara en Java porque lower() de SQLite no reconoce acentos ni la ñ
    private boolean planNameExists(String trimmedName, boolean template) throws SQLException {
        List<PlanAcademico> sameScopePlans = template ? planDAO.findTemplates() : planDAO.findAll();
        for (PlanAcademico existingPlan : sameScopePlans) {
            if (existingPlan.getNombrePlan().trim().equalsIgnoreCase(trimmedName)) {
                return true;
            }
        }
        return false;
    }

    private PlanAcademico requirePlan(int idPlanAcademico) throws SQLException {
        Optional<PlanAcademico> plan = planDAO.findById(idPlanAcademico);
        if (plan.isEmpty()) {
            throw new IllegalArgumentException("El plan académico ya no existe.");
        }
        return plan.get();
    }

    // Se lee de la BD para regresar las fechas que puso SQLite
    private PlanAcademico reload(PlanAcademico savedPlan) throws SQLException {
        return planDAO.findById(savedPlan.getIdPlanAcademico()).orElse(savedPlan);
    }

    public int countRecords(int idPlanAcademico) throws SQLException {
        return evidenciaDAO.countByPlan(idPlanAcademico);
    }

    public List<Evidencia> getRecords(int idPlanAcademico) throws SQLException {
        return evidenciaDAO.findByPlan(idPlanAcademico);
    }

    public Evidencia addRecord(Evidencia record) throws SQLException {
        RegistroValidator.validateRecord(record);
        if (record.getIdPlanAcademico() <= 0) {
            throw new IllegalArgumentException("El registro debe pertenecer a un plan académico.");
        }
        record.setAnio(Periodo.yearOf(record.getPeriodo()));
        record.setIdAcreditacion(defaultAccreditationId(record.getIdTipoEvidencia()));
        int id = evidenciaDAO.insert(record);
        refreshAlertsAfterCommit();
        // Se lee de la BD para regresarlo con su estatus "Pendiente" y el nombre de su categoría
        return evidenciaDAO.findById(id).get();
    }

    /**
     * Edita los datos de alta de un registro (RF-05). Solo se permite en planes en Borrador.
     *
     * @throws IllegalArgumentException si el registro no es válido o ya no existe.
     * @throws IllegalStateException si el plan del registro está activo o archivado.
     */
    public void updateRecord(Evidencia record) throws SQLException {
        if (record == null || record.getIdEvidencia() <= 0) {
            throw new IllegalArgumentException("El registro a editar no tiene un ID válido.");
        }
        RegistroValidator.validateRecord(record);

        Optional<Evidencia> guardado = evidenciaDAO.findById(record.getIdEvidencia());
        if (guardado.isEmpty()) {
            throw new IllegalArgumentException(EvidenciaDAO.MISSING_RECORD_MESSAGE);
        }
        Evidencia anterior = guardado.get();

        // Si cambió el tipo de actividad, la opción y la acreditación anteriores ya no aplican
        if (anterior.getIdTipoEvidencia() == record.getIdTipoEvidencia()) {
            record.setIdOpcion(anterior.getIdOpcion());
            record.setIdAcreditacion(anterior.getIdAcreditacion());
        } else {
            record.setIdOpcion(0);
            record.setIdAcreditacion(defaultAccreditationId(record.getIdTipoEvidencia()));
        }

        record.setAnio(Periodo.yearOf(record.getPeriodo()));
        // El DAO revisa que el plan dueño siga en Borrador en la misma sentencia del UPDATE
        evidenciaDAO.updatePlanFields(record);
        refreshAlertsAfterCommit();
    }

    // Primera acreditación permitida del tipo; si el tipo no usa acreditación, el valor interno (RF-04)
    private int defaultAccreditationId(int idTipoEvidencia) throws SQLException {
        List<Acreditacion> allowedAccreditations = catalogoDAO.findAllowedAccreditations(idTipoEvidencia);
        if (allowedAccreditations.isEmpty()) {
            return DEFAULT_ACCREDITATION_ID;
        }
        return allowedAccreditations.get(0).getIdAcreditacion();
    }

    // Regresa cuántos adjuntos no se pudieron borrar del disco (por ejemplo, si están abiertos)
    public int deleteRecord(int idEvidencia) throws SQLException {
        return deleteRecords(List.of(idEvidencia));
    }

    /**
     * Da de alta un plan regular (RF-08).
     *
     * @throws IllegalArgumentException si el plan no existe o es una plantilla (RF-25).
     */
    public void activatePlan(int idPlanAcademico) throws SQLException {
        PlanAcademico plan = requirePlan(idPlanAcademico);
        if (plan.isEsPlantilla()) {
            throw new IllegalArgumentException("Una plantilla no puede darse de alta en Seguimiento.");
        }
        planDAO.activate(idPlanAcademico);
        refreshAlertsAfterCommit();
    }

    /**
     * Borra varios registros en una sola transacción (RF-06). Los adjuntos se borran del disco al final.
     *
     * @return cuántos adjuntos no se pudieron borrar del disco (por ejemplo, si están abiertos).
     * @throws IllegalArgumentException si la lista está vacía o tiene IDs no válidos.
     */
    public int deleteRecords(List<Integer> evidenciaIds) throws SQLException {
        List<Integer> uniqueIds = validRecordIds(evidenciaIds, "Selecciona al menos un registro para borrar.");
        List<Documento> deletedDocuments = evidenciaDAO.deleteBatch(uniqueIds);
        int undeletedFileCount = deleteFiles(deletedDocuments);
        refreshAlertsAfterCommit();
        return undeletedFileCount;
    }

    /**
     * Mueve registros entre planes regulares conservando su seguimiento y sus adjuntos (RF-26).
     *
     * @param evidenciaIds registros a mover; los repetidos se toman una vez.
     * @param sourcePlanId plan donde deben seguir todos los registros; {@code null} acepta cualquiera.
     * @param targetPlanId plan destino.
     * @throws IllegalArgumentException si no hay registros o algún ID no es válido, si el destino no existe
     *                                  o es plantilla, o si algún registro ya no existe, está en una plantilla,
     *                                  ya está en el destino o ya no está en el plan de origen.
     */
    public void moveRecords(List<Integer> evidenciaIds, Integer sourcePlanId, int targetPlanId) throws SQLException {
        List<Integer> uniqueIds = validRecordIds(evidenciaIds, "Selecciona al menos un registro para mover.");
        evidenciaDAO.moveToPlan(uniqueIds, targetPlanId, sourcePlanId);
        refreshAlertsAfterCommit();
    }

    /** Copia los datos base de los registros seleccionados como Pendiente, sin adjuntos. */
    public void copyRecords(List<Integer> evidenciaIds, Integer sourcePlanId, int targetPlanId) throws SQLException {
        List<Integer> uniqueIds = validRecordIds(evidenciaIds, "Selecciona al menos un registro para copiar.");
        evidenciaDAO.copyToPlan(uniqueIds, targetPlanId, sourcePlanId);
        refreshAlertsAfterCommit();
    }

    // Elimina IDs repetidos y conserva su orden de aparición.
    private List<Integer> validRecordIds(List<Integer> evidenciaIds, String emptySelectionMessage) {
        if (evidenciaIds == null || evidenciaIds.isEmpty()) {
            throw new IllegalArgumentException(emptySelectionMessage);
        }
        Set<Integer> uniqueIds = new LinkedHashSet<>();
        for (Integer idEvidencia : evidenciaIds) {
            if (idEvidencia == null || idEvidencia <= 0) {
                throw new IllegalArgumentException("Uno de los registros seleccionados no tiene un ID válido.");
            }
            uniqueIds.add(idEvidencia);
        }
        return new ArrayList<>(uniqueIds);
    }

    // El cambio ya quedó guardado. Un error en alertas no anula la operación.
    private void refreshAlertsAfterCommit() {
        try {
            alertaService.checkAlerts();
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    // Regresa cuántos adjuntos no se pudieron borrar del disco (por ejemplo, si están abiertos)
    public int deletePlan(int idPlanAcademico) throws SQLException {
        List<Documento> deletedDocuments = planDAO.delete(idPlanAcademico);

        // Los archivos se borran al final: si la BD falla, no se pierde ningún archivo
        int undeletedFileCount = deleteFiles(deletedDocuments);
        refreshAlertsAfterCommit();
        return undeletedFileCount;
    }

    private int deleteFiles(List<Documento> documentos) {
        int undeletedFileCount = 0;
        for (Documento doc : documentos) {
            if (!documentoService.deleteFile(doc)) {
                undeletedFileCount++;
            }
        }
        return undeletedFileCount;
    }
}
