package mx.unison.assistant.data;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.EstadoPlan;
import mx.unison.assistant.model.PlanAcademico;

/**
 * Objeto de Acceso a Datos (DAO) para la tabla {@code PlanAcademico}.
 * Permite listar, crear, versionar, activar y eliminar planes y plantillas (RF-01, RF-02, RF-08, RF-09, RF-24, RF-25).
 */
public class PlanAcademicoDAO {

    private static final String SELECT_COLUMNS =
            "SELECT IdPlanAcademico, NombrePlan, AnioPlan, PeriodoPlan, Estado, EsPlantilla, IdPlanOrigen, "
          + "FechaCreacion, FechaModificacion FROM PlanAcademico ";
    private static final String ORDER_BY_PERIOD = "ORDER BY AnioPlan DESC, PeriodoPlan DESC, IdPlanAcademico ASC";

    // UNION descarta IDs repetidos si IdPlanOrigen forma un ciclo.
    private static final String ROOT_OF_LINEAGE =
            "WITH RECURSIVE ancestors(IdPlan, IdOrigen) AS ("
          + "SELECT IdPlanAcademico, IdPlanOrigen FROM PlanAcademico WHERE IdPlanAcademico = ? "
          + "UNION SELECT p.IdPlanAcademico, p.IdPlanOrigen FROM PlanAcademico p "
          + "INNER JOIN ancestors a ON p.IdPlanAcademico = a.IdOrigen) "
          + "SELECT IdPlan FROM ancestors WHERE IdOrigen IS NULL";

    private final EvidenciaDAO evidenciaDAO = new EvidenciaDAO();

    /**
     * Obtiene los planes regulares (sin plantillas) ordenados del más reciente al más antiguo.
     *
     * @return lista de {@link PlanAcademico}.
     * @throws SQLException si ocurre un error SQL.
     */
    public List<PlanAcademico> findAll() throws SQLException {
        return findByTemplateFlag(false);
    }

    /** Obtiene las plantillas reutilizables (RF-25). */
    public List<PlanAcademico> findTemplates() throws SQLException {
        return findByTemplateFlag(true);
    }

    private List<PlanAcademico> findByTemplateFlag(boolean templates) throws SQLException {
        String sql = SELECT_COLUMNS + "WHERE EsPlantilla = ? " + ORDER_BY_PERIOD;
        List<PlanAcademico> plans = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, templates ? 1 : 0);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    plans.add(mapRow(rs));
                }
            }
        }
        return plans;
    }

    /**
     * Busca un plan académico o plantilla por su identificador único.
     *
     * @param idPlanAcademico ID del plan.
     * @return {@link Optional} con el plan encontrado.
     * @throws SQLException si ocurre un error SQL.
     */
    public Optional<PlanAcademico> findById(int idPlanAcademico) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            return findById(conn, idPlanAcademico);
        }
    }

    private Optional<PlanAcademico> findById(Connection conn, int idPlanAcademico) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SELECT_COLUMNS + "WHERE IdPlanAcademico = ?")) {
            ps.setInt(1, idPlanAcademico);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRow(rs));
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Inserta un nuevo plan académico o plantilla con su estado, marca de plantilla y plan de origen.
     * Las fechas de creación y modificación las pone SQLite.
     *
     * @param plan objeto {@link PlanAcademico} a guardar.
     * @return identificador autogenerado del nuevo plan.
     * @throws SQLException si ocurre un error SQL.
     */
    public int insert(PlanAcademico plan) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            return insert(conn, plan);
        }
    }

    /**
     * Inserta un plan nuevo y copia los registros base de otro plan en una sola transacción (RF-24, RF-25).
     * Los registros copiados quedan en Pendiente, sin fechas, sin opción y sin documentos adjuntos.
     *
     * @param plan plan nuevo a guardar.
     * @param sourcePlanId plan o plantilla de donde se copian los registros.
     * @param sourceIsTemplate si el origen debe ser una plantilla ({@code true}) o un plan regular.
     * @param targetPeriod periodo para los registros copiados; {@code null} conserva el de cada registro.
     * @return número de registros copiados.
     * @throws IllegalArgumentException si el origen ya no existe o cambió de tipo.
     * @throws SQLException si ocurre un error SQL; en ese caso no se guarda nada.
     */
    public int insertWithBaseRecords(PlanAcademico plan, int sourcePlanId, boolean sourceIsTemplate,
                                     String targetPeriod) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                Optional<PlanAcademico> source = findById(conn, sourcePlanId);
                if (source.isEmpty()) {
                    throw new IllegalArgumentException("El plan de origen ya no existe.");
                }
                if (source.get().isEsPlantilla() != sourceIsTemplate) {
                    throw new IllegalArgumentException("El plan de origen cambió. Vuelve a abrirlo e intenta de nuevo.");
                }
                int newPlanId = insert(conn, plan);
                int copiedRecordCount = evidenciaDAO.copyBaseRecords(conn, sourcePlanId, newPlanId, targetPeriod);
                conn.commit();
                return copiedRecordCount;
            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                plan.setIdPlanAcademico(0);
                throw e;
            }
        }
    }

    private int insert(Connection conn, PlanAcademico plan) throws SQLException {
        String sql = "INSERT INTO PlanAcademico (NombrePlan, AnioPlan, PeriodoPlan, Estado, EsPlantilla, IdPlanOrigen) "
                   + "VALUES (?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, plan.getNombrePlan());
            ps.setInt(2, plan.getAnioPlan());
            ps.setString(3, plan.getPeriodoPlan());
            ps.setString(4, plan.getEstado().toDb());
            ps.setInt(5, plan.isEsPlantilla() ? 1 : 0);
            setPlanOrigen(ps, 6, plan.getIdPlanOrigen());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    int id = keys.getInt(1);
                    plan.setIdPlanAcademico(id);
                    return id;
                }
            }
        }
        throw new SQLException("No se obtuvo el ID del plan académico nuevo.");
    }

    /**
     * Regresa la raíz del linaje del plan: el primer plan sin {@code IdPlanOrigen} subiendo por sus orígenes.
     *
     * @param idPlanAcademico plan del que se busca la raíz.
     * @return ID de la raíz; el mismo plan si no deriva de otro.
     * @throws SQLException si ocurre un error SQL.
     */
    public int findLineageRootId(int idPlanAcademico) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            return findLineageRootId(conn, idPlanAcademico);
        }
    }

    private int findLineageRootId(Connection conn, int idPlanAcademico) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(ROOT_OF_LINEAGE)) {
            ps.setInt(1, idPlanAcademico);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getInt(1);
                }
            }
        }
        return idPlanAcademico;
    }

    /** Da de alta el plan regular indicado. */
    public void activate(int idPlanAcademico) throws SQLException {
        String sql = "UPDATE PlanAcademico SET Estado = 'ACTIVO' WHERE IdPlanAcademico = ? AND EsPlantilla = 0";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement statement = conn.prepareStatement(sql)) {
            statement.setInt(1, idPlanAcademico);
            if (statement.executeUpdate() == 0) {
                throw new IllegalArgumentException("El plan académico ya no existe o es una plantilla.");
            }
        }
    }

    /**
     * Elimina un plan académico o plantilla y todas sus evidencias en una sola transacción (RF-09).
     * Las versiones derivadas pasan a depender del origen del plan borrado para no romper el linaje.
     *
     * @param idPlanAcademico identificador del plan a borrar.
     * @return documentos que tenían las evidencias borradas; sus archivos se borran después del COMMIT.
     * @throws SQLException si ocurre un error SQL; en ese caso no se borra nada.
     */
    public List<Documento> delete(int idPlanAcademico) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                List<Integer> evidenciaIds = evidenciaDAO.findIdsByPlan(conn, idPlanAcademico);
                // Evidencia.IdPlanAcademico es ON DELETE RESTRICT; sus Documento se borran por ON DELETE CASCADE
                List<Documento> deletedDocuments = evidenciaDAO.delete(conn, evidenciaIds);
                relinkChildVersions(conn, idPlanAcademico);
                try (PreparedStatement deletePlan = conn.prepareStatement(
                        "DELETE FROM PlanAcademico WHERE IdPlanAcademico = ?")) {
                    deletePlan.setInt(1, idPlanAcademico);
                    deletePlan.executeUpdate();
                }
                conn.commit();
                return deletedDocuments;
            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                throw e;
            }
        }
    }

    // Las versiones hijas pasan al origen del plan borrado. Si el plan era raíz, el hijo más antiguo
    // queda como raíz nueva y los demás hijos dependen de él.
    private void relinkChildVersions(Connection conn, int idPlanAcademico) throws SQLException {
        Optional<PlanAcademico> plan = findById(conn, idPlanAcademico);
        if (plan.isEmpty()) {
            return;
        }
        Integer parentId = plan.get().getIdPlanOrigen();
        if (parentId == null) {
            Optional<Integer> newRootId = findOldestChildId(conn, idPlanAcademico);
            if (newRootId.isEmpty()) {
                return;
            }
            setPlanOrigenOf(conn, newRootId.get(), null);
            parentId = newRootId.get();
        }
        String sql = "UPDATE PlanAcademico SET IdPlanOrigen = ? WHERE IdPlanOrigen = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, parentId);
            ps.setInt(2, idPlanAcademico);
            ps.executeUpdate();
        }
    }

    private Optional<Integer> findOldestChildId(Connection conn, int idPlanAcademico) throws SQLException {
        String sql = "SELECT MIN(IdPlanAcademico) FROM PlanAcademico WHERE IdPlanOrigen = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idPlanAcademico);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    int childId = rs.getInt(1);
                    if (!rs.wasNull()) {
                        return Optional.of(childId);
                    }
                }
            }
        }
        return Optional.empty();
    }

    private void setPlanOrigenOf(Connection conn, int idPlanAcademico, Integer idPlanOrigen) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE PlanAcademico SET IdPlanOrigen = ? WHERE IdPlanAcademico = ?")) {
            setPlanOrigen(ps, 1, idPlanOrigen);
            ps.setInt(2, idPlanAcademico);
            ps.executeUpdate();
        }
    }

    private void setPlanOrigen(PreparedStatement ps, int index, Integer idPlanOrigen) throws SQLException {
        if (idPlanOrigen != null) {
            ps.setInt(index, idPlanOrigen);
        } else {
            ps.setNull(index, Types.INTEGER);
        }
    }

    private PlanAcademico mapRow(ResultSet rs) throws SQLException {
        PlanAcademico plan = new PlanAcademico(
                rs.getInt("IdPlanAcademico"),
                rs.getString("NombrePlan"),
                rs.getInt("AnioPlan"),
                rs.getString("PeriodoPlan")
        );
        plan.setEstado(EstadoPlan.fromDb(rs.getString("Estado")));
        plan.setEsPlantilla(rs.getInt("EsPlantilla") == 1);
        int idPlanOrigen = rs.getInt("IdPlanOrigen");
        plan.setIdPlanOrigen(rs.wasNull() ? null : idPlanOrigen);
        plan.setFechaCreacion(rs.getString("FechaCreacion"));
        plan.setFechaModificacion(rs.getString("FechaModificacion"));
        return plan;
    }
}
