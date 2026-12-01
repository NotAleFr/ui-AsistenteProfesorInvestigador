package mx.unison.assistant.data;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.Periodo;

/**
 * Objeto de Acceso a Datos (DAO) para la tabla {@code Evidencia} (RF-02, RF-04, RF-05, RF-06, RF-10, RF-18).
 * Resuelve mediante JOIN los catálogos asociados ({@code Categoria}, {@code TipoEvidencia},
 * {@code Opcion}, {@code Estatus} y {@code Acreditacion}) y adjunta sus documentos.
 */
public class EvidenciaDAO {

    // Solo los planes regulares activos aparecen en Seguimiento, Alertas y Reportes (RF-08, RF-24)
    private static final String ACTIVE_PLAN_FILTER = "p.Estado = 'ACTIVO' AND p.EsPlantilla = 0";
    private static final String ACTIVE_PLAN_IDS =
            "SELECT IdPlanAcademico FROM PlanAcademico WHERE Estado = 'ACTIVO' AND EsPlantilla = 0";
    private static final String DRAFT_PLAN_IDS =
            "SELECT IdPlanAcademico FROM PlanAcademico WHERE Estado = 'BORRADOR'";

    public static final String MISSING_RECORD_MESSAGE = "El registro ya no existe.";
    public static final String LOCKED_RECORD_MESSAGE = "El plan ya está dado de alta o archivado: el título, "
            + "la categoría, el tipo de actividad y el periodo de sus registros ya no se pueden editar.";
    public static final String INACTIVE_PLAN_TRACKING_MESSAGE = "El plan de este registro ya no está activo. "
            + "Actualiza la vista e intenta de nuevo.";

    private static final String BASE_SELECT =
            "SELECT e.IdEvidencia, e.Titulo, e.Descripcion, e.Anio, e.Periodo, "
          + "e.FechaInicio, e.FechaFinalizacion, e.FechaModificacion, "
          + "e.IdTipoEvidencia, e.IdOpcion, e.IdEstatus, e.IdAcreditacion, e.IdPlanAcademico, "
          + "c.IdCategoria, c.NombreCategoria, c.ClaveCategoria, "
          + "t.NombreTipoEvidencia, "
          + "o.NombreOpcion, o.PuntajeOpcion, "
          + "est.NombreEstatus, "
          + "acr.NombreAcreditacion, "
          + "(" + ACTIVE_PLAN_FILTER + ") AS PlanActivo, "
          + "p.NombrePlan, "
          + "EXISTS (SELECT 1 FROM TipoAcreditacionPermitida tap "
          + "WHERE tap.IdTipoEvidencia = e.IdTipoEvidencia) AS AplicaAcreditacion "
          + "FROM Evidencia e "
          + "INNER JOIN PlanAcademico p ON e.IdPlanAcademico = p.IdPlanAcademico "
          + "INNER JOIN TipoEvidencia t ON e.IdTipoEvidencia = t.IdTipoEvidencia "
          + "LEFT JOIN Opcion o ON e.IdOpcion = o.IdOpcion "
          + "INNER JOIN Categoria c ON t.IdCategoria = c.IdCategoria "
          + "INNER JOIN Estatus est ON e.IdEstatus = est.IdEstatus "
          + "INNER JOIN Acreditacion acr ON e.IdAcreditacion = acr.IdAcreditacion ";

    // Primera acreditación permitida del tipo; 1 (Pendiente) si el tipo no usa acreditación (RF-04)
    private static final String DEFAULT_ACCREDITATION_OF_TYPE = "COALESCE((SELECT MIN(tap.IdAcreditacion) "
            + "FROM TipoAcreditacionPermitida tap WHERE tap.IdTipoEvidencia = e.IdTipoEvidencia), 1)";

    private final DocumentoDAO documentoDAO = new DocumentoDAO();

    /**
     * Obtiene todas las evidencias registradas junto con sus catálogos y documentos adjuntos.
     *
     * @return lista completa de {@link Evidencia}.
     * @throws SQLException si ocurre un error SQL.
     */
    public List<Evidencia> findAll() throws SQLException {
        String sql = BASE_SELECT + "ORDER BY e.Anio DESC, e.Periodo DESC, e.IdEvidencia DESC";
        List<Evidencia> list = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Evidencia ev = mapRow(rs);
                ev.setDocumentos(documentoDAO.findByEvidencia(conn, ev.getIdEvidencia()));
                list.add(ev);
            }
        }
        return list;
    }

    public List<Evidencia> findActive() throws SQLException {
        String sql = BASE_SELECT
                + "WHERE " + ACTIVE_PLAN_FILTER + " ORDER BY e.Anio DESC, e.Periodo DESC, e.IdEvidencia DESC";
        List<Evidencia> list = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Evidencia ev = mapRow(rs);
                ev.setDocumentos(documentoDAO.findByEvidencia(conn, ev.getIdEvidencia()));
                list.add(ev);
            }
        }
        return list;
    }

    /**
     * Obtiene todas las evidencias pertenecientes a un plan académico específico (RF-02).
     *
     * @param idPlanAcademico identificador del plan académico.
     * @return lista de evidencias del plan ordenadas por categoría.
     * @throws SQLException si ocurre un error SQL.
     */
    public List<Evidencia> findByPlan(int idPlanAcademico) throws SQLException {
        String sql = BASE_SELECT + "WHERE e.IdPlanAcademico = ? ORDER BY c.IdCategoria ASC, e.IdEvidencia ASC";
        List<Evidencia> list = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idPlanAcademico);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Evidencia ev = mapRow(rs);
                    ev.setDocumentos(documentoDAO.findByEvidencia(conn, ev.getIdEvidencia()));
                    list.add(ev);
                }
            }
        }
        return list;
    }

    /**
     * Obtiene todas las evidencias de un periodo escolar (ej. "2026-1").
     *
     * @param periodo identificador de semestre en formato {@code YYYY-1} o {@code YYYY-2}.
     * @return lista de evidencias del periodo.
     * @throws SQLException si ocurre un error SQL.
     */
    public List<Evidencia> findByPeriodo(String periodo) throws SQLException {
        String sql = BASE_SELECT + "WHERE e.Periodo = ? ORDER BY c.IdCategoria ASC, e.IdEvidencia DESC";
        List<Evidencia> list = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, periodo);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Evidencia ev = mapRow(rs);
                    ev.setDocumentos(documentoDAO.findByEvidencia(conn, ev.getIdEvidencia()));
                    list.add(ev);
                }
            }
        }
        return list;
    }

    /**
     * Obtiene las evidencias de un año calendario determinado (ambos semestres, RF-18).
     *
     * @param anio año académico (ej. 2026).
     * @return lista de evidencias del año indicado.
     * @throws SQLException si ocurre un error SQL.
     */
    public List<Evidencia> findByAnio(int anio) throws SQLException {
        String sql = BASE_SELECT + "WHERE e.Anio = ? ORDER BY c.IdCategoria ASC, e.Periodo ASC, e.IdEvidencia DESC";
        List<Evidencia> list = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, anio);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Evidencia ev = mapRow(rs);
                    ev.setDocumentos(documentoDAO.findByEvidencia(conn, ev.getIdEvidencia()));
                    list.add(ev);
                }
            }
        }
        return list;
    }

    public List<Evidencia> findByYearAndStatuses(int year, Set<String> statuses) throws SQLException {
        return findActiveByStatuses(year, null, null, statuses);
    }

    public List<Evidencia> findByPlanAndStatuses(String period, Integer planId, Set<String> statuses)
            throws SQLException {
        return findActiveByStatuses(null, period, planId, statuses);
    }

    private List<Evidencia> findActiveByStatuses(Integer year, String period, Integer planId, Set<String> statuses)
            throws SQLException {
        if (statuses.isEmpty()) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder(BASE_SELECT).append("WHERE ").append(ACTIVE_PLAN_FILTER);
        if (year != null) {
            sql.append(" AND e.Anio = ?");
        }
        if (period != null) {
            sql.append(" AND e.Periodo = ?");
        }
        if (planId != null) {
            sql.append(" AND e.IdPlanAcademico = ?");
        }
        sql.append(" AND est.NombreEstatus IN (")
                .append(String.join(", ", Collections.nCopies(statuses.size(), "?")))
                .append(") ORDER BY c.IdCategoria ASC, ");
        if (year != null) {
            sql.append("e.Periodo ASC, ");
        }
        sql.append("e.IdEvidencia ASC");
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement statement = conn.prepareStatement(sql.toString())) {
            int parameterIndex = 1;
            if (year != null) {
                statement.setInt(parameterIndex++, year);
            }
            if (period != null) {
                statement.setString(parameterIndex++, period);
            }
            if (planId != null) {
                statement.setInt(parameterIndex++, planId);
            }
            for (String status : statuses) {
                statement.setString(parameterIndex++, status);
            }
            return readEvidencesWithDocuments(conn, statement);
        }
    }

    private List<Evidencia> readEvidencesWithDocuments(Connection conn, PreparedStatement ps) throws SQLException {
        List<Evidencia> evidences = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Evidencia evidence = mapRow(rs);
                evidence.setDocumentos(documentoDAO.findByEvidencia(conn, evidence.getIdEvidencia()));
                evidences.add(evidence);
            }
        }
        return evidences;
    }

    /**
     * Busca una evidencia específica por su identificador único.
     *
     * @param idEvidencia ID de la evidencia.
     * @return {@link Optional} con la evidencia y sus documentos adjuntos.
     * @throws SQLException si ocurre un error SQL.
     */
    public Optional<Evidencia> findById(int idEvidencia) throws SQLException {
        String sql = BASE_SELECT + "WHERE e.IdEvidencia = ?";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idEvidencia);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    Evidencia ev = mapRow(rs);
                    ev.setDocumentos(documentoDAO.findByEvidencia(conn, ev.getIdEvidencia()));
                    return Optional.of(ev);
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Inserta un nuevo registro de evidencia institucional en SQLite (RF-04).
     *
     * @param ev objeto {@link Evidencia} a persistir.
     * @return identificador autogenerado de la evidencia.
     * @throws SQLException si ocurre un error SQL o restricción CHECK/FK.
     */
    public int insert(Evidencia ev) throws SQLException {
        String sql = "INSERT INTO Evidencia (Titulo, Descripcion, Anio, Periodo, FechaInicio, "
                   + "FechaFinalizacion, IdTipoEvidencia, IdOpcion, IdEstatus, IdAcreditacion, IdPlanAcademico) "
                   + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, ev.getTitulo());
            ps.setString(2, ev.getDescripcion());
            ps.setInt(3, ev.getAnio());
            ps.setString(4, ev.getPeriodo());
            ps.setString(5, ev.getFechaInicio());
            ps.setString(6, ev.getFechaFinalizacion());
            ps.setInt(7, ev.getIdTipoEvidencia());
            setOpcion(ps, 8, ev.getIdOpcion());
            ps.setInt(9, ev.getIdEstatus() > 0 ? ev.getIdEstatus() : 1);
            ps.setInt(10, ev.getIdAcreditacion() > 0 ? ev.getIdAcreditacion() : 1);
            ps.setInt(11, ev.getIdPlanAcademico());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    int id = keys.getInt(1);
                    ev.setIdEvidencia(id);
                    return id;
                }
            }
        }
        return -1;
    }

    /**
     * Guarda los datos de alta de un registro (RF-05). El {@code UPDATE} solo aplica si el plan dueño sigue
     * en Borrador, así la revisión y el cambio ocurren en la misma sentencia.
     *
     * @throws IllegalArgumentException si el registro ya no existe.
     * @throws IllegalStateException si su plan ya está activo o archivado.
     */
    public void updatePlanFields(Evidencia ev) throws SQLException {
        String sql = "UPDATE Evidencia SET Titulo = ?, Descripcion = ?, Anio = ?, Periodo = ?, "
                   + "IdTipoEvidencia = ?, IdOpcion = ?, IdAcreditacion = ? "
                   + "WHERE IdEvidencia = ? AND IdPlanAcademico IN (" + DRAFT_PLAN_IDS + ")";
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, ev.getTitulo());
                ps.setString(2, ev.getDescripcion());
                ps.setInt(3, ev.getAnio());
                ps.setString(4, ev.getPeriodo());
                ps.setInt(5, ev.getIdTipoEvidencia());
                setOpcion(ps, 6, ev.getIdOpcion());
                ps.setInt(7, ev.getIdAcreditacion() > 0 ? ev.getIdAcreditacion() : 1);
                ps.setInt(8, ev.getIdEvidencia());
                if (ps.executeUpdate() != 1) {
                    throwRejectedUpdate(conn, ev.getIdEvidencia(), LOCKED_RECORD_MESSAGE);
                }
                conn.commit();
            } catch (SQLException | RuntimeException e) {
                rollbackQuietly(conn, e);
                throw e;
            }
        }
    }

    public OptionalInt findCategoryIdByType(int idTipoEvidencia) throws SQLException {
        String sql = "SELECT IdCategoria FROM TipoEvidencia WHERE IdTipoEvidencia = ?";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idTipoEvidencia);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return OptionalInt.of(rs.getInt("IdCategoria"));
                }
            }
        }
        return OptionalInt.empty();
    }

    /**
     * Persiste el seguimiento de una evidencia junto con altas y bajas de metadatos de documentos
     * en una sola transacción SQLite.
     */
    public void saveTrackingChanges(
            Evidencia ev,
            List<Documento> documentsToInsert,
            List<Documento> documentsToDelete) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                updateTrackingOnly(conn, ev);
                if (documentsToInsert != null) {
                    for (Documento doc : documentsToInsert) {
                        documentoDAO.insert(conn, doc);
                    }
                }
                if (documentsToDelete != null) {
                    for (Documento doc : documentsToDelete) {
                        if (doc != null) {
                            documentoDAO.delete(conn, doc.getIdDocumento());
                        }
                    }
                }
                conn.commit();
            } catch (SQLException | RuntimeException e) {
                rollbackQuietly(conn, e);
                throw e;
            }
        }
    }

    private void rollbackQuietly(Connection conn, Exception cause) {
        try {
            conn.rollback();
        } catch (SQLException rollbackError) {
            cause.addSuppressed(rollbackError);
        }
    }

    // El UPDATE no tocó ninguna fila: distingue un registro borrado de uno cuyo plan cambió de estado
    private void throwRejectedUpdate(Connection conn, int idEvidencia, String lockedMessage) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM Evidencia WHERE IdEvidencia = ?")) {
            ps.setInt(1, idEvidencia);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException(MISSING_RECORD_MESSAGE);
                }
            }
        }
        throw new IllegalStateException(lockedMessage);
    }

    /**
     * Guarda solo los campos de seguimiento (Tabla 3, RF-14): fechas, notas, opción, estatus y
     * acreditación. Título, año, periodo, tipo y plan no cambian. El trigger de SQLite actualiza
     * {@code FechaModificacion}.
     *
     * Solo aplica si el plan dueño sigue activo y no es plantilla.
     *
     * @param conn conexión de quien llama.
     * @param ev evidencia con los cambios aplicados.
     * @throws IllegalArgumentException si el registro ya no existe.
     * @throws IllegalStateException si su plan ya no está activo.
     * @throws SQLException si ocurre un error SQL.
     */
    public void updateTrackingOnly(Connection conn, Evidencia ev) throws SQLException {
        String sql = "UPDATE Evidencia SET FechaInicio = ?, FechaFinalizacion = ?, Descripcion = ?, "
                   + "IdOpcion = ?, IdEstatus = ?, IdAcreditacion = ? "
                   + "WHERE IdEvidencia = ? AND IdPlanAcademico IN (" + ACTIVE_PLAN_IDS + ")";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ev.getFechaInicio());
            ps.setString(2, ev.getFechaFinalizacion());
            ps.setString(3, ev.getDescripcion());
            setOpcion(ps, 4, ev.getIdOpcion());
            ps.setInt(5, ev.getIdEstatus());
            ps.setInt(6, ev.getIdAcreditacion());
            ps.setInt(7, ev.getIdEvidencia());
            if (ps.executeUpdate() != 1) {
                throwRejectedUpdate(conn, ev.getIdEvidencia(), INACTIVE_PLAN_TRACKING_MESSAGE);
            }
        }
    }

    /**
     * Elimina varias evidencias en una sola transacción (RF-06). Sus {@code Documento} se borran
     * por {@code ON DELETE CASCADE}.
     *
     * @param evidenciaIds registros a borrar; los que ya no existen se ignoran.
     * @return documentos que tenían los registros borrados; sus archivos se borran después del COMMIT.
     * @throws SQLException si falla SQLite; en ese caso no se borra ninguno.
     */
    public List<Documento> deleteBatch(List<Integer> evidenciaIds) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                List<Documento> deletedDocuments = delete(conn, evidenciaIds);
                conn.commit();
                return deletedDocuments;
            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                throw e;
            }
        }
    }

    // Lee los documentos y borra las evidencias en la transacción de quien llama
    List<Documento> delete(Connection conn, List<Integer> evidenciaIds) throws SQLException {
        List<Documento> deletedDocuments = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM Evidencia WHERE IdEvidencia = ?")) {
            for (Integer idEvidencia : evidenciaIds) {
                List<Documento> documents = documentoDAO.findByEvidencia(conn, idEvidencia);
                ps.setInt(1, idEvidencia);
                if (ps.executeUpdate() == 1) {
                    deletedDocuments.addAll(documents);
                }
            }
        }
        return deletedDocuments;
    }

    List<Integer> findIdsByPlan(Connection conn, int idPlanAcademico) throws SQLException {
        List<Integer> ids = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT IdEvidencia FROM Evidencia WHERE IdPlanAcademico = ? ORDER BY IdEvidencia")) {
            ps.setInt(1, idPlanAcademico);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getInt(1));
                }
            }
        }
        return ids;
    }

    /**
     * Mueve registros a otro plan en una sola transacción (RF-26). Sus documentos y su seguimiento
     * no cambian porque solo se actualiza {@code IdPlanAcademico}. Las validaciones se hacen dentro
     * de la transacción para que nadie cambie los planes mientras tanto.
     *
     * @param evidenciaIds registros a mover, sin repetir.
     * @param targetPlanId plan destino.
     * @param expectedSourcePlanId plan donde deben estar todos los registros; {@code null} acepta cualquiera.
     * @throws IllegalArgumentException si el destino no existe o es plantilla, o si algún registro ya no existe,
     *                                  está en una plantilla, ya está en el destino o salió del plan esperado.
     * @throws SQLException si falla SQLite; en ese caso no se mueve ninguno.
     */
    public void moveToPlan(List<Integer> evidenciaIds, int targetPlanId, Integer expectedSourcePlanId)
            throws SQLException {
        transferRecords(evidenciaIds, targetPlanId, expectedSourcePlanId,
                "UPDATE Evidencia SET IdPlanAcademico = ? WHERE IdEvidencia = ?");
    }

    public void copyToPlan(List<Integer> evidenciaIds, int targetPlanId, Integer expectedSourcePlanId)
            throws SQLException {
        transferRecords(evidenciaIds, targetPlanId, expectedSourcePlanId,
                copyBaseRecordsSql("Anio", "Periodo") + " WHERE IdEvidencia = ?");
    }

    private void transferRecords(List<Integer> evidenciaIds, int targetPlanId, Integer expectedSourcePlanId,
                                 String sql) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement transfer = conn.prepareStatement(sql)) {
                requireRegularTargetPlan(conn, targetPlanId);
                for (Integer idEvidencia : evidenciaIds) {
                    requireTransferableRecord(conn, idEvidencia, targetPlanId, expectedSourcePlanId);
                    transfer.setInt(1, targetPlanId);
                    transfer.setInt(2, idEvidencia);
                    transfer.executeUpdate();
                }
                conn.commit();
            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                throw e;
            }
        }
    }

    private void requireRegularTargetPlan(Connection conn, int targetPlanId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT EsPlantilla FROM PlanAcademico WHERE IdPlanAcademico = ?")) {
            ps.setInt(1, targetPlanId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("El plan destino ya no existe.");
                }
                if (rs.getInt("EsPlantilla") == 1) {
                    throw new IllegalArgumentException("No se pueden mover ni copiar registros hacia una plantilla.");
                }
            }
        }
    }

    private void requireTransferableRecord(Connection conn, int idEvidencia, int targetPlanId,
                                      Integer expectedSourcePlanId) throws SQLException {
        String sql = "SELECT e.IdPlanAcademico, p.EsPlantilla FROM Evidencia e "
                   + "INNER JOIN PlanAcademico p ON e.IdPlanAcademico = p.IdPlanAcademico WHERE e.IdEvidencia = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idEvidencia);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("Uno de los registros ya no existe.");
                }
                int currentPlanId = rs.getInt("IdPlanAcademico");
                if (rs.getInt("EsPlantilla") == 1) {
                    throw new IllegalArgumentException("No se pueden mover ni copiar registros desde una plantilla.");
                }
                if (currentPlanId == targetPlanId) {
                    throw new IllegalArgumentException("Uno de los registros ya está en el plan destino.");
                }
                if (expectedSourcePlanId != null && currentPlanId != expectedSourcePlanId) {
                    throw new IllegalArgumentException("Uno de los registros ya no está en este plan. "
                            + "Vuelve a abrir el plan e intenta de nuevo.");
                }
            }
        }
    }

    /**
     * Copia los registros base de un plan a otro (RF-24, RF-25): título, descripción, periodo y tipo.
     * Las copias quedan en Pendiente, con la primera acreditación permitida de su tipo (RF-04),
     * sin opción, sin fechas y sin documentos, para no repetir
     * {@code Documento.RutaAlmacenamiento}. Se ejecuta en la transacción de quien llama.
     *
     * @param conn conexión con la transacción abierta.
     * @param sourcePlanId plan de origen.
     * @param targetPlanId plan destino.
     * @param targetPeriod periodo para todas las copias; {@code null} conserva el de cada registro.
     * @return número de registros copiados.
     * @throws SQLException si ocurre un error SQL.
     */
    public int copyBaseRecords(Connection conn, int sourcePlanId, int targetPlanId, String targetPeriod)
            throws SQLException {
        String sql = copyBaseRecordsSql("COALESCE(?, Anio)", "COALESCE(?, Periodo)")
                + " WHERE IdPlanAcademico = ? ORDER BY IdEvidencia";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (targetPeriod != null) {
                ps.setInt(1, Periodo.yearOf(targetPeriod));
                ps.setString(2, targetPeriod);
            } else {
                ps.setNull(1, Types.INTEGER);
                ps.setNull(2, Types.VARCHAR);
            }
            ps.setInt(3, targetPlanId);
            ps.setInt(4, sourcePlanId);
            return ps.executeUpdate();
        }
    }

    private static String copyBaseRecordsSql(String yearColumn, String periodColumn) {
        return "INSERT INTO Evidencia (Titulo, Descripcion, Anio, Periodo, IdTipoEvidencia, IdOpcion, "
                + "IdEstatus, IdAcreditacion, FechaInicio, FechaFinalizacion, IdPlanAcademico) "
                + "SELECT Titulo, Descripcion, " + yearColumn + ", " + periodColumn + ", IdTipoEvidencia, NULL, "
                + "1, " + DEFAULT_ACCREDITATION_OF_TYPE + ", NULL, NULL, ? FROM Evidencia e";
    }

    /** Cuenta los registros de un plan sin leer sus documentos. */
    public int countByPlan(int idPlanAcademico) throws SQLException {
        String sql = "SELECT COUNT(*) FROM Evidencia WHERE IdPlanAcademico = ?";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idPlanAcademico);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    // Sin opción elegida (id 0) se guarda NULL
    private void setOpcion(PreparedStatement ps, int index, int idOpcion) throws SQLException {
        if (idOpcion > 0) {
            ps.setInt(index, idOpcion);
        } else {
            ps.setNull(index, Types.INTEGER);
        }
    }

    private Evidencia mapRow(ResultSet rs) throws SQLException {
        Evidencia ev = new Evidencia();
        ev.setIdEvidencia(rs.getInt("IdEvidencia"));
        ev.setTitulo(rs.getString("Titulo"));
        ev.setDescripcion(rs.getString("Descripcion"));
        ev.setAnio(rs.getInt("Anio"));
        ev.setPeriodo(rs.getString("Periodo"));
        ev.setFechaInicio(rs.getString("FechaInicio"));
        ev.setFechaFinalizacion(rs.getString("FechaFinalizacion"));
        ev.setFechaModificacion(rs.getString("FechaModificacion"));
        ev.setIdTipoEvidencia(rs.getInt("IdTipoEvidencia"));
        ev.setIdOpcion(rs.getInt("IdOpcion")); // NULL se lee como 0
        ev.setIdEstatus(rs.getInt("IdEstatus"));
        ev.setIdAcreditacion(rs.getInt("IdAcreditacion"));
        ev.setIdPlanAcademico(rs.getInt("IdPlanAcademico"));
        ev.setIdCategoria(rs.getInt("IdCategoria"));
        ev.setNombreCategoria(rs.getString("NombreCategoria"));
        ev.setClaveCategoria(rs.getString("ClaveCategoria"));
        ev.setNombreTipoEvidencia(rs.getString("NombreTipoEvidencia"));
        ev.setNombreOpcion(rs.getString("NombreOpcion"));
        ev.setPuntajeOpcion(rs.getDouble("PuntajeOpcion"));
        ev.setNombreEstatus(rs.getString("NombreEstatus"));
        ev.setNombreAcreditacion(rs.getString("NombreAcreditacion"));
        ev.setPlanActivo(rs.getInt("PlanActivo") == 1);
        ev.setNombrePlan(rs.getString("NombrePlan"));
        ev.setAplicaAcreditacion(rs.getInt("AplicaAcreditacion") == 1);
        return ev;
    }
}
