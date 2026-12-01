package mx.unison.assistant.data;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import mx.unison.assistant.model.Acreditacion;
import mx.unison.assistant.model.Categoria;
import mx.unison.assistant.model.Estatus;
import mx.unison.assistant.model.Opcion;
import mx.unison.assistant.model.TipoEvidencia;

/** Acceso a los catálogos de actividades, estatus y acreditaciones. */
public class CatalogoDAO {

    private static final String TIPO_COLUMNS = "IdTipoEvidencia, ClaveTipoEvidencia, NombreTipoEvidencia, "
            + "DefinicionTipoEvidencia, ContenidoAcreditacion, PuntajeMaximo, IdCategoria";

    private static final String CATEGORY_KEY_LOOKUP = "SELECT 1 FROM Categoria "
            + "WHERE ClaveCategoria = ? COLLATE NOCASE AND IdCategoria <> ?";
    private static final String TYPE_KEY_LOOKUP = "SELECT 1 FROM TipoEvidencia "
            + "WHERE ClaveTipoEvidencia = ? COLLATE NOCASE AND IdTipoEvidencia <> ?";
    private static final String INVALID_OPTION_LIST = "La lista de opciones no coincide con las opciones del tipo.";

    private static final String COUNT_BY_CATEGORIA = "SELECT COUNT(*) FROM Evidencia e "
            + "INNER JOIN TipoEvidencia t ON e.IdTipoEvidencia = t.IdTipoEvidencia WHERE t.IdCategoria = ?";
    private static final String COUNT_BY_TIPO = "SELECT COUNT(*) FROM Evidencia WHERE IdTipoEvidencia = ?";
    private static final String COUNT_BY_OPCION = "SELECT COUNT(*) FROM Evidencia WHERE IdOpcion = ?";

    private interface TransactionWork<T> {
        T run(Connection conn) throws SQLException;
    }

    private record SavedType(int typeId, List<Integer> optionIds) {}

    // ---------- Categoria ----------

    /** Obtiene todas las categorías ordenadas por su identificador. */
    public List<Categoria> findAllCategorias() throws SQLException {
        String sql = "SELECT IdCategoria, ClaveCategoria, NombreCategoria, DefinicionCategoria "
                   + "FROM Categoria ORDER BY IdCategoria ASC";
        List<Categoria> list = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new Categoria(
                        rs.getInt("IdCategoria"),
                        rs.getString("ClaveCategoria"),
                        rs.getString("NombreCategoria"),
                        rs.getString("DefinicionCategoria")
                ));
            }
        }
        return list;
    }

    /** Inserta una categoría nueva. */
    public int insertCategoria(Categoria categoria) throws SQLException {
        int categoryId = inTransaction(conn -> {
            requireUniqueKey(conn, CATEGORY_KEY_LOOKUP, categoria.getClaveCategoria(), 0, "una categoría");
            String sql = "INSERT INTO Categoria (ClaveCategoria, NombreCategoria, DefinicionCategoria) VALUES (?, ?, ?)";
            try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                fillCategoryParameters(ps, categoria);
                ps.executeUpdate();
                return readGeneratedId(ps);
            }
        });
        categoria.setIdCategoria(categoryId);
        return categoryId;
    }

    /** Actualiza clave, nombre y definición de una categoría. */
    public void updateCategoria(Categoria categoria) throws SQLException {
        inTransaction(conn -> {
            requireUniqueKey(conn, CATEGORY_KEY_LOOKUP, categoria.getClaveCategoria(), categoria.getIdCategoria(),
                    "una categoría");
            String sql = "UPDATE Categoria SET ClaveCategoria = ?, NombreCategoria = ?, DefinicionCategoria = ? "
                       + "WHERE IdCategoria = ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                fillCategoryParameters(ps, categoria);
                ps.setInt(4, categoria.getIdCategoria());
                ps.executeUpdate();
            }
            return null;
        });
    }

    private void fillCategoryParameters(PreparedStatement ps, Categoria categoria) throws SQLException {
        ps.setString(1, categoria.getClaveCategoria());
        ps.setString(2, categoria.getNombreCategoria());
        ps.setString(3, categoria.getDefinicionCategoria());
    }

    /**
     * Elimina una categoría con sus tipos, opciones y acreditaciones permitidas (RF-28).
     *
     * @param idCategoria categoría a eliminar.
     * @throws IllegalStateException si alguna evidencia usa un tipo de la categoría; no se borra nada.
     * @throws SQLException si ocurre un error SQL.
     */
    public void deleteCategoria(int idCategoria) throws SQLException {
        inTransaction(conn -> {
            int recordCount = countWith(conn, COUNT_BY_CATEGORIA, idCategoria);
            if (recordCount > 0) {
                throw new IllegalStateException("No se puede eliminar la categoría: " + recordCount
                        + (recordCount == 1 ? " registro usa uno de sus tipos." : " registros usan sus tipos."));
            }
            String tiposDeCategoria = "SELECT IdTipoEvidencia FROM TipoEvidencia WHERE IdCategoria = ?";
            executeUpdate(conn, "DELETE FROM TipoAcreditacionPermitida WHERE IdTipoEvidencia IN ("
                    + tiposDeCategoria + ")", idCategoria);
            executeUpdate(conn, "DELETE FROM Opcion WHERE IdTipoEvidencia IN (" + tiposDeCategoria + ")", idCategoria);
            executeUpdate(conn, "DELETE FROM TipoEvidencia WHERE IdCategoria = ?", idCategoria);
            executeUpdate(conn, "DELETE FROM Categoria WHERE IdCategoria = ?", idCategoria);
            return null;
        });
    }

    // ---------- TipoEvidencia ----------

    /** Lista todos los tipos de evidencia pertenecientes a una categoría. */
    public List<TipoEvidencia> findTiposByCategoria(int idCategoria) throws SQLException {
        String sql = "SELECT " + TIPO_COLUMNS + " FROM TipoEvidencia WHERE IdCategoria = ? ORDER BY IdTipoEvidencia ASC";
        List<TipoEvidencia> list = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idCategoria);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapTipoEvidencia(rs));
                }
            }
        }
        return list;
    }

    /** Obtiene el catálogo completo de tipos de evidencia sin filtro de categoría. */
    public List<TipoEvidencia> findAllTipos() throws SQLException {
        String sql = "SELECT " + TIPO_COLUMNS + " FROM TipoEvidencia ORDER BY IdTipoEvidencia ASC";
        List<TipoEvidencia> list = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapTipoEvidencia(rs));
            }
        }
        return list;
    }

    /** Inserta un nuevo tipo de evidencia en el catálogo. */
    public int insertTipoEvidencia(TipoEvidencia tipo) throws SQLException {
        int typeId = inTransaction(conn -> insertTipoEvidencia(conn, tipo));
        tipo.setIdTipoEvidencia(typeId);
        return typeId;
    }

    /** Actualiza los campos descriptivos, puntaje máximo y categoría de un tipo de evidencia. */
    public void updateTipoEvidencia(TipoEvidencia tipo) throws SQLException {
        inTransaction(conn -> {
            updateTipoEvidencia(conn, tipo);
            return null;
        });
    }

    /**
     * Guarda en una sola transacción un tipo de actividad con sus acreditaciones permitidas
     * y sus opciones en el orden recibido (RF-28). Las opciones con ID 0 se insertan.
     *
     * @param tipo tipo nuevo (ID 0) o existente.
     * @param accreditationIds acreditaciones permitidas; vacía si el tipo no usa acreditación.
     * @param orderedOptions todas las opciones que deben quedar, en su orden final.
     * @param removedOptionIds opciones a eliminar.
     * @return identificador del tipo guardado.
     * @throws IllegalStateException si una opción a eliminar está en uso; no se guarda nada.
     * @throws SQLException si ocurre un error SQL.
     */
    public int saveTipoEvidenciaDetails(TipoEvidencia tipo, List<Integer> accreditationIds,
                                        List<Opcion> orderedOptions, List<Integer> removedOptionIds)
            throws SQLException {
        SavedType saved = inTransaction(conn -> {
            int typeId = tipo.getIdTipoEvidencia();
            if (typeId > 0) {
                updateTipoEvidencia(conn, tipo);
            } else {
                typeId = insertTipoEvidencia(conn, tipo);
            }
            deleteOptionsFromType(conn, typeId, removedOptionIds);
            List<Integer> optionIds = saveOptionsInOrder(conn, typeId, orderedOptions);
            replaceAllowedAccreditations(conn, typeId, accreditationIds);
            return new SavedType(typeId, optionIds);
        });
        tipo.setIdTipoEvidencia(saved.typeId());
        for (int index = 0; index < orderedOptions.size(); index++) {
            Opcion option = orderedOptions.get(index);
            option.setIdOpcion(saved.optionIds().get(index));
            option.setIdTipoEvidencia(saved.typeId());
            option.setOrdenOpcion(index + 1);
        }
        return saved.typeId();
    }

    /**
     * Elimina un tipo de actividad con sus opciones y acreditaciones permitidas (RF-28).
     *
     * @param idTipoEvidencia tipo a eliminar.
     * @throws IllegalStateException si alguna evidencia usa el tipo; no se borra nada.
     * @throws SQLException si ocurre un error SQL.
     */
    public void deleteTipoEvidencia(int idTipoEvidencia) throws SQLException {
        inTransaction(conn -> {
            int recordCount = countWith(conn, COUNT_BY_TIPO, idTipoEvidencia);
            if (recordCount > 0) {
                throw new IllegalStateException("No se puede eliminar el tipo de actividad: " + recordCount
                        + (recordCount == 1 ? " registro lo usa." : " registros lo usan."));
            }
            executeUpdate(conn, "DELETE FROM TipoAcreditacionPermitida WHERE IdTipoEvidencia = ?", idTipoEvidencia);
            executeUpdate(conn, "DELETE FROM Opcion WHERE IdTipoEvidencia = ?", idTipoEvidencia);
            executeUpdate(conn, "DELETE FROM TipoEvidencia WHERE IdTipoEvidencia = ?", idTipoEvidencia);
            return null;
        });
    }

    // ---------- Opcion ----------

    /** Lista todas las opciones de un tipo de evidencia ordenadas por {@code OrdenOpcion}. */
    public List<Opcion> findOpcionesByTipo(int idTipoEvidencia) throws SQLException {
        String sql = "SELECT IdOpcion, NombreOpcion, PuntajeOpcion, OrdenOpcion, IdTipoEvidencia "
                   + "FROM Opcion WHERE IdTipoEvidencia = ? ORDER BY OrdenOpcion ASC";
        List<Opcion> list = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idTipoEvidencia);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapOpcion(rs));
                }
            }
        }
        return list;
    }

    /** Inserta una nueva opción dentro de un tipo de evidencia. */
    public int insertOpcion(Opcion opcion) throws SQLException {
        int optionId = inTransaction(conn ->
                insertOpcion(conn, opcion, opcion.getIdTipoEvidencia(), opcion.getOrdenOpcion()));
        opcion.setIdOpcion(optionId);
        return optionId;
    }

    /** Actualiza el nombre, puntaje y orden de una opción existente. */
    public void updateOpcion(Opcion opcion) throws SQLException {
        String sql = "UPDATE Opcion SET NombreOpcion = ?, PuntajeOpcion = ?, OrdenOpcion = ? "
                   + "WHERE IdOpcion = ?";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, opcion.getNombreOpcion());
            ps.setDouble(2, opcion.getPuntajeOpcion());
            ps.setInt(3, opcion.getOrdenOpcion());
            ps.setInt(4, opcion.getIdOpcion());
            ps.executeUpdate();
        }
    }

    /**
     * Elimina una opción que ninguna evidencia usa.
     *
     * @param idOpcion opción a eliminar.
     * @throws IllegalStateException si alguna evidencia la usa; no se borra.
     * @throws SQLException si ocurre un error SQL.
     */
    public void deleteOpcion(int idOpcion) throws SQLException {
        inTransaction(conn -> {
            deleteOpcion(conn, idOpcion);
            return null;
        });
    }

    /**
     * Reordena las opciones de un tipo tras validar que la lista contiene cada opción una vez.
     *
     * @param idTipoEvidencia tipo dueño de las opciones.
     * @param orderedOpcionIds todas las opciones del tipo en su nuevo orden.
     * @throws IllegalArgumentException si la lista no tiene exactamente las opciones del tipo.
     * @throws SQLException si ocurre un error SQL.
     */
    public void reorderOpciones(int idTipoEvidencia, List<Integer> orderedOpcionIds) throws SQLException {
        inTransaction(conn -> {
            Set<Integer> requestedIds = new HashSet<>(orderedOpcionIds);
            if (requestedIds.contains(null) || requestedIds.size() != orderedOpcionIds.size()
                    || !requestedIds.equals(findOptionIds(conn, idTipoEvidencia))) {
                throw new IllegalArgumentException(INVALID_OPTION_LIST);
            }
            moveOptionOrdersAside(conn, idTipoEvidencia);
            for (int index = 0; index < orderedOpcionIds.size(); index++) {
                setOptionOrder(conn, idTipoEvidencia, orderedOpcionIds.get(index), index + 1);
            }
            return null;
        });
    }

    // ---------- Estatus y Acreditacion ----------

    /** Obtiene todos los estatus de cumplimiento configurados en la BD. */
    public List<Estatus> findAllEstatus() throws SQLException {
        String sql = "SELECT IdEstatus, NombreEstatus FROM Estatus ORDER BY IdEstatus ASC";
        List<Estatus> list = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new Estatus(rs.getInt("IdEstatus"), rs.getString("NombreEstatus")));
            }
        }
        return list;
    }

    /** Obtiene todos los estados de acreditación configurados en la BD. */
    public List<Acreditacion> findAllAcreditaciones() throws SQLException {
        String sql = "SELECT IdAcreditacion, NombreAcreditacion FROM Acreditacion ORDER BY IdAcreditacion ASC";
        List<Acreditacion> list = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new Acreditacion(rs.getInt("IdAcreditacion"), rs.getString("NombreAcreditacion")));
            }
        }
        return list;
    }

    // ---------- TipoAcreditacionPermitida ----------

    /** Acreditaciones válidas para un tipo de actividad según {@code TipoAcreditacionPermitida} (RF-27). */
    public List<Acreditacion> findAllowedAccreditations(int idTipoEvidencia) throws SQLException {
        String sql = "SELECT a.IdAcreditacion, a.NombreAcreditacion "
                   + "FROM TipoAcreditacionPermitida tap "
                   + "INNER JOIN Acreditacion a ON tap.IdAcreditacion = a.IdAcreditacion "
                   + "WHERE tap.IdTipoEvidencia = ? ORDER BY a.IdAcreditacion ASC";
        List<Acreditacion> list = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idTipoEvidencia);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new Acreditacion(rs.getInt("IdAcreditacion"), rs.getString("NombreAcreditacion")));
                }
            }
        }
        return list;
    }

    /** Reemplaza las acreditaciones permitidas de un tipo de actividad. */
    public void saveAllowedAccreditations(int idTipoEvidencia, List<Integer> accreditationIds) throws SQLException {
        inTransaction(conn -> {
            replaceAllowedAccreditations(conn, idTipoEvidencia, accreditationIds);
            return null;
        });
    }

    /** Aplica las mismas acreditaciones permitidas a todos los tipos de una categoría (RF-28). */
    public void applyAccreditationsToCategory(int idCategoria, List<Integer> accreditationIds) throws SQLException {
        inTransaction(conn -> {
            executeUpdate(conn, "DELETE FROM TipoAcreditacionPermitida WHERE IdTipoEvidencia IN "
                    + "(SELECT IdTipoEvidencia FROM TipoEvidencia WHERE IdCategoria = ?)", idCategoria);
            String sql = "INSERT INTO TipoAcreditacionPermitida (IdTipoEvidencia, IdAcreditacion) "
                       + "SELECT IdTipoEvidencia, ? FROM TipoEvidencia WHERE IdCategoria = ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                for (int accreditationId : accreditationIds) {
                    ps.setInt(1, accreditationId);
                    ps.setInt(2, idCategoria);
                    ps.executeUpdate();
                }
            }
            return null;
        });
    }

    // ---------- Conteo de uso ----------

    /** Registros de evidencia que usan algún tipo de la categoría. */
    public int countEvidenciasByCategoria(int idCategoria) throws SQLException {
        return countWithNewConnection(COUNT_BY_CATEGORIA, idCategoria);
    }

    /** Registros de evidencia que usan el tipo de actividad. */
    public int countEvidenciasByTipo(int idTipoEvidencia) throws SQLException {
        return countWithNewConnection(COUNT_BY_TIPO, idTipoEvidencia);
    }

    // ---------- Pasos dentro de una conexión ----------

    private int insertTipoEvidencia(Connection conn, TipoEvidencia tipo) throws SQLException {
        requireUniqueKey(conn, TYPE_KEY_LOOKUP, tipo.getClaveTipoEvidencia(), 0, "un tipo de actividad");
        String sql = "INSERT INTO TipoEvidencia (ClaveTipoEvidencia, NombreTipoEvidencia, "
                   + "DefinicionTipoEvidencia, ContenidoAcreditacion, PuntajeMaximo, IdCategoria) "
                   + "VALUES (?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            fillTipoParameters(ps, tipo);
            ps.executeUpdate();
            return readGeneratedId(ps);
        }
    }

    private void updateTipoEvidencia(Connection conn, TipoEvidencia tipo) throws SQLException {
        requireUniqueKey(conn, TYPE_KEY_LOOKUP, tipo.getClaveTipoEvidencia(), tipo.getIdTipoEvidencia(),
                "un tipo de actividad");
        String sql = "UPDATE TipoEvidencia SET ClaveTipoEvidencia = ?, NombreTipoEvidencia = ?, "
                   + "DefinicionTipoEvidencia = ?, ContenidoAcreditacion = ?, PuntajeMaximo = ?, "
                   + "IdCategoria = ? WHERE IdTipoEvidencia = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            fillTipoParameters(ps, tipo);
            ps.setInt(7, tipo.getIdTipoEvidencia());
            ps.executeUpdate();
        }
    }

    private void fillTipoParameters(PreparedStatement ps, TipoEvidencia tipo) throws SQLException {
        ps.setString(1, tipo.getClaveTipoEvidencia());
        ps.setString(2, tipo.getNombreTipoEvidencia());
        ps.setString(3, tipo.getDefinicionTipoEvidencia());
        ps.setString(4, tipo.getContenidoAcreditacion());
        ps.setDouble(5, tipo.getPuntajeMaximo());
        ps.setInt(6, tipo.getIdCategoria());
    }

    private int insertOpcion(Connection conn, Opcion opcion, int typeId, int order) throws SQLException {
        String sql = "INSERT INTO Opcion (NombreOpcion, PuntajeOpcion, OrdenOpcion, IdTipoEvidencia) "
                   + "VALUES (?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, opcion.getNombreOpcion());
            ps.setDouble(2, opcion.getPuntajeOpcion());
            ps.setInt(3, order);
            ps.setInt(4, typeId);
            ps.executeUpdate();
            return readGeneratedId(ps);
        }
    }

    private void deleteOpcion(Connection conn, int idOpcion) throws SQLException {
        requireUnusedOption(conn, idOpcion);
        executeUpdate(conn, "DELETE FROM Opcion WHERE IdOpcion = ?", idOpcion);
    }

    private void deleteOptionsFromType(Connection conn, int typeId, List<Integer> removedOptionIds)
            throws SQLException {
        if (removedOptionIds.isEmpty()) {
            return;
        }
        Set<Integer> remainingOptionIds = findOptionIds(conn, typeId);
        String sql = "DELETE FROM Opcion WHERE IdOpcion = ? AND IdTipoEvidencia = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (Integer optionId : removedOptionIds) {
                if (optionId == null || !remainingOptionIds.remove(optionId)) {
                    throw new IllegalArgumentException("La lista de opciones para eliminar no es válida.");
                }
                requireUnusedOption(conn, optionId);
                ps.setInt(1, optionId);
                ps.setInt(2, typeId);
                ps.executeUpdate();
            }
        }
    }

    private void requireUnusedOption(Connection conn, int optionId) throws SQLException {
        int recordCount = countWith(conn, COUNT_BY_OPCION, optionId);
        if (recordCount > 0) {
            String usage = recordCount == 1 ? "1 registro la usa." : recordCount + " registros la usan.";
            throw new IllegalStateException("No se puede eliminar la opción. " + usage);
        }
    }

    private Set<Integer> findOptionIds(Connection conn, int typeId) throws SQLException {
        Set<Integer> optionIds = new HashSet<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT IdOpcion FROM Opcion WHERE IdTipoEvidencia = ?")) {
            ps.setInt(1, typeId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    optionIds.add(rs.getInt(1));
                }
            }
        }
        return optionIds;
    }

    private void moveOptionOrdersAside(Connection conn, int typeId) throws SQLException {
        // Los órdenes negativos liberan las posiciones finales.
        executeUpdate(conn, "UPDATE Opcion SET OrdenOpcion = -IdOpcion WHERE IdTipoEvidencia = ?", typeId);
    }

    private List<Integer> saveOptionsInOrder(Connection conn, int typeId, List<Opcion> orderedOptions)
            throws SQLException {
        moveOptionOrdersAside(conn, typeId);
        List<Integer> optionIds = new ArrayList<>();
        for (int index = 0; index < orderedOptions.size(); index++) {
            Opcion option = orderedOptions.get(index);
            int order = index + 1;
            int optionId = option.getIdOpcion();
            if (optionId > 0) {
                updateOrderedOption(conn, typeId, option, order);
            } else {
                optionId = insertOpcion(conn, option, typeId, order);
            }
            optionIds.add(optionId);
        }
        if (new HashSet<>(optionIds).size() != optionIds.size()
                || countWith(conn, "SELECT COUNT(*) FROM Opcion WHERE IdTipoEvidencia = ? AND OrdenOpcion < 0",
                        typeId) > 0) {
            throw new IllegalArgumentException(INVALID_OPTION_LIST);
        }
        return optionIds;
    }

    private void updateOrderedOption(Connection conn, int typeId, Opcion option, int order) throws SQLException {
        String sql = "UPDATE Opcion SET NombreOpcion = ?, PuntajeOpcion = ?, OrdenOpcion = ? "
                   + "WHERE IdOpcion = ? AND IdTipoEvidencia = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, option.getNombreOpcion());
            ps.setDouble(2, option.getPuntajeOpcion());
            ps.setInt(3, order);
            ps.setInt(4, option.getIdOpcion());
            ps.setInt(5, typeId);
            if (ps.executeUpdate() != 1) {
                throw optionOutsideType(option.getIdOpcion());
            }
        }
    }

    private IllegalArgumentException optionOutsideType(int optionId) {
        return new IllegalArgumentException("La opción " + optionId + " no pertenece a este tipo de actividad.");
    }

    private void setOptionOrder(Connection conn, int idTipoEvidencia, int idOpcion, int order) throws SQLException {
        String sql = "UPDATE Opcion SET OrdenOpcion = ? WHERE IdOpcion = ? AND IdTipoEvidencia = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, order);
            ps.setInt(2, idOpcion);
            ps.setInt(3, idTipoEvidencia);
            if (ps.executeUpdate() != 1) {
                throw optionOutsideType(idOpcion);
            }
        }
    }

    private void replaceAllowedAccreditations(Connection conn, int idTipoEvidencia, List<Integer> accreditationIds)
            throws SQLException {
        executeUpdate(conn, "DELETE FROM TipoAcreditacionPermitida WHERE IdTipoEvidencia = ?", idTipoEvidencia);
        String sql = "INSERT INTO TipoAcreditacionPermitida (IdTipoEvidencia, IdAcreditacion) VALUES (?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int accreditationId : accreditationIds) {
                ps.setInt(1, idTipoEvidencia);
                ps.setInt(2, accreditationId);
                ps.executeUpdate();
            }
        }
    }

    // ---------- Utilidades ----------

    private <T> T inTransaction(TransactionWork<T> work) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false); // DatabaseConnection configura BEGIN IMMEDIATE.
            try {
                T result = work.run(conn);
                conn.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackError) {
                    e.addSuppressed(rollbackError);
                }
                throw e;
            }
        }
    }

    private void requireUniqueKey(Connection conn, String sql, String key, int excludedId, String item)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, key);
            ps.setInt(2, excludedId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    throw new IllegalArgumentException("Ya existe " + item + " con la clave «" + key + "».");
                }
            }
        }
    }

    private int countWithNewConnection(String sql, int id) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            return countWith(conn, sql, id);
        }
    }

    private static int countWith(Connection conn, String sql, int id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private static void executeUpdate(Connection conn, String sql, int id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, id);
            ps.executeUpdate();
        }
    }

    private static int readGeneratedId(PreparedStatement ps) throws SQLException {
        try (ResultSet keys = ps.getGeneratedKeys()) {
            if (keys.next()) {
                return keys.getInt(1);
            }
        }
        throw new SQLException("SQLite no devolvió el identificador del registro nuevo.");
    }

    private TipoEvidencia mapTipoEvidencia(ResultSet rs) throws SQLException {
        TipoEvidencia t = new TipoEvidencia();
        t.setIdTipoEvidencia(rs.getInt("IdTipoEvidencia"));
        t.setClaveTipoEvidencia(rs.getString("ClaveTipoEvidencia"));
        t.setNombreTipoEvidencia(rs.getString("NombreTipoEvidencia"));
        t.setDefinicionTipoEvidencia(rs.getString("DefinicionTipoEvidencia"));
        t.setContenidoAcreditacion(rs.getString("ContenidoAcreditacion"));
        t.setPuntajeMaximo(rs.getDouble("PuntajeMaximo"));
        t.setIdCategoria(rs.getInt("IdCategoria"));
        return t;
    }

    private Opcion mapOpcion(ResultSet rs) throws SQLException {
        Opcion o = new Opcion();
        o.setIdOpcion(rs.getInt("IdOpcion"));
        o.setNombreOpcion(rs.getString("NombreOpcion"));
        o.setPuntajeOpcion(rs.getDouble("PuntajeOpcion"));
        o.setOrdenOpcion(rs.getInt("OrdenOpcion"));
        o.setIdTipoEvidencia(rs.getInt("IdTipoEvidencia"));
        return o;
    }
}
