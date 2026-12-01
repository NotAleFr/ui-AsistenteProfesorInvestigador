package mx.unison.assistant.data;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** Restaura el catálogo oficial dentro de la transacción del llamador. */
final class DefaultCatalogRestorer {

    static final String CUSTOM_KEY_SUFFIX = " (personalizado)";
    private static final String TEMPORARY_KEY_PREFIX = "#restaurando-";

    private final List<Object[]> officialStatuses = new ArrayList<>();
    private final List<Object[]> officialAccreditations = new ArrayList<>();
    private final List<Object[]> officialCategories = new ArrayList<>();
    private final List<Object[]> officialTypes = new ArrayList<>();
    private final List<Object[]> officialOptions = new ArrayList<>();
    private final List<Object[]> officialAllowedAccreditations = new ArrayList<>();

    private DefaultCatalogRestorer() {
    }

    static DefaultCatalogRestorer loadOfficialCatalog() throws SQLException {
        DefaultCatalogRestorer restorer = new DefaultCatalogRestorer();
        try (Connection memory = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            DatabaseConnection.executeSqlScript(memory, "/db/db_schema.sql");
            DatabaseConnection.executeSqlScript(memory, "/db/db_data.sql");
            readRows(memory, "SELECT IdEstatus, NombreEstatus FROM Estatus", restorer.officialStatuses);
            readRows(memory, "SELECT IdAcreditacion, NombreAcreditacion FROM Acreditacion",
                    restorer.officialAccreditations);
            readRows(memory, "SELECT IdCategoria, ClaveCategoria, NombreCategoria, DefinicionCategoria "
                    + "FROM Categoria", restorer.officialCategories);
            readRows(memory, "SELECT IdTipoEvidencia, ClaveTipoEvidencia, NombreTipoEvidencia, "
                    + "DefinicionTipoEvidencia, ContenidoAcreditacion, PuntajeMaximo, IdCategoria "
                    + "FROM TipoEvidencia", restorer.officialTypes);
            readRows(memory, "SELECT IdOpcion, NombreOpcion, PuntajeOpcion, OrdenOpcion, IdTipoEvidencia "
                    + "FROM Opcion", restorer.officialOptions);
            readRows(memory, "SELECT IdTipoEvidencia, IdAcreditacion FROM TipoAcreditacionPermitida",
                    restorer.officialAllowedAccreditations);
        }
        return restorer;
    }

    /**
     * Aplica el catálogo oficial sobre {@code conn} (ya dentro de una transacción).
     *
     * @return rubros personalizados conservados porque alguna evidencia los usa.
     */
    List<String> restoreInto(Connection conn) throws SQLException {
        upsertRows(conn, "INSERT INTO Estatus (IdEstatus, NombreEstatus) VALUES (?, ?) "
                + "ON CONFLICT(IdEstatus) DO UPDATE SET NombreEstatus = excluded.NombreEstatus", officialStatuses);
        upsertRows(conn, "INSERT INTO Acreditacion (IdAcreditacion, NombreAcreditacion) VALUES (?, ?) "
                + "ON CONFLICT(IdAcreditacion) DO UPDATE SET NombreAcreditacion = excluded.NombreAcreditacion",
                officialAccreditations);

        restoreCategories(conn);
        restoreTypes(conn);
        restoreOptions(conn);
        restoreAllowedAccreditations(conn);
        deleteUnusedCustomItems(conn);
        renumberPreservedOptions(conn);
        return listPreservedCustomItems(conn);
    }

    private void restoreCategories(Connection conn) throws SQLException {
        String officialIds = idList(officialCategories);
        String keyLookup = "SELECT IdCategoria FROM Categoria WHERE ClaveCategoria = ? COLLATE NOCASE";
        String keyUpdate = "UPDATE Categoria SET ClaveCategoria = ? WHERE IdCategoria = ?";
        String customKeyLookup = keyLookup + " AND IdCategoria NOT IN (" + officialIds + ")";
        moveOfficialKeysAside(conn, officialCategories, keyLookup, keyUpdate);
        for (Object[] category : officialCategories) {
            String officialKey = (String) category[1];
            Integer customId;
            while ((customId = findIdByKey(conn, customKeyLookup, officialKey)) != null) {
                if (countById(conn, "SELECT COUNT(*) FROM Evidencia e INNER JOIN TipoEvidencia t "
                        + "ON e.IdTipoEvidencia = t.IdTipoEvidencia WHERE t.IdCategoria = ?", customId) > 0) {
                    updateKey(conn, keyUpdate, freeCustomKey(conn, keyLookup, officialKey), customId);
                } else {
                    String typesOfCategory = "SELECT IdTipoEvidencia FROM TipoEvidencia WHERE IdCategoria = " + customId;
                    execute(conn, "DELETE FROM TipoAcreditacionPermitida WHERE IdTipoEvidencia IN (" + typesOfCategory + ")");
                    execute(conn, "DELETE FROM Opcion WHERE IdTipoEvidencia IN (" + typesOfCategory + ")");
                    execute(conn, "DELETE FROM TipoEvidencia WHERE IdCategoria = " + customId);
                    execute(conn, "DELETE FROM Categoria WHERE IdCategoria = " + customId);
                }
            }
        }
        upsertRows(conn, "INSERT INTO Categoria (IdCategoria, ClaveCategoria, NombreCategoria, DefinicionCategoria) "
                + "VALUES (?, ?, ?, ?) ON CONFLICT(IdCategoria) DO UPDATE SET "
                + "ClaveCategoria = excluded.ClaveCategoria, NombreCategoria = excluded.NombreCategoria, "
                + "DefinicionCategoria = excluded.DefinicionCategoria", officialCategories);
    }

    private void restoreTypes(Connection conn) throws SQLException {
        String officialIds = idList(officialTypes);
        String keyLookup = "SELECT IdTipoEvidencia FROM TipoEvidencia WHERE ClaveTipoEvidencia = ? COLLATE NOCASE";
        String keyUpdate = "UPDATE TipoEvidencia SET ClaveTipoEvidencia = ? WHERE IdTipoEvidencia = ?";
        String customKeyLookup = keyLookup + " AND IdTipoEvidencia NOT IN (" + officialIds + ")";
        moveOfficialKeysAside(conn, officialTypes, keyLookup, keyUpdate);
        for (Object[] type : officialTypes) {
            String officialKey = (String) type[1];
            Integer customId;
            while ((customId = findIdByKey(conn, customKeyLookup, officialKey)) != null) {
                if (countById(conn, "SELECT COUNT(*) FROM Evidencia WHERE IdTipoEvidencia = ?", customId) > 0) {
                    updateKey(conn, keyUpdate, freeCustomKey(conn, keyLookup, officialKey), customId);
                } else {
                    execute(conn, "DELETE FROM TipoAcreditacionPermitida WHERE IdTipoEvidencia = " + customId);
                    execute(conn, "DELETE FROM Opcion WHERE IdTipoEvidencia = " + customId);
                    execute(conn, "DELETE FROM TipoEvidencia WHERE IdTipoEvidencia = " + customId);
                }
            }
        }
        upsertRows(conn, "INSERT INTO TipoEvidencia (IdTipoEvidencia, ClaveTipoEvidencia, NombreTipoEvidencia, "
                + "DefinicionTipoEvidencia, ContenidoAcreditacion, PuntajeMaximo, IdCategoria) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT(IdTipoEvidencia) DO UPDATE SET "
                + "ClaveTipoEvidencia = excluded.ClaveTipoEvidencia, NombreTipoEvidencia = excluded.NombreTipoEvidencia, "
                + "DefinicionTipoEvidencia = excluded.DefinicionTipoEvidencia, "
                + "ContenidoAcreditacion = excluded.ContenidoAcreditacion, PuntajeMaximo = excluded.PuntajeMaximo, "
                + "IdCategoria = excluded.IdCategoria", officialTypes);
    }

    private void restoreOptions(Connection conn) throws SQLException {
        // Orden temporal negativo para no chocar con UNIQUE(IdTipoEvidencia, OrdenOpcion)
        execute(conn, "UPDATE Opcion SET OrdenOpcion = -IdOpcion WHERE IdTipoEvidencia IN ("
                + idList(officialTypes) + ")");
        upsertRows(conn, "INSERT INTO Opcion (IdOpcion, NombreOpcion, PuntajeOpcion, OrdenOpcion, IdTipoEvidencia) "
                + "VALUES (?, ?, ?, ?, ?) ON CONFLICT(IdOpcion) DO UPDATE SET "
                + "NombreOpcion = excluded.NombreOpcion, PuntajeOpcion = excluded.PuntajeOpcion, "
                + "OrdenOpcion = excluded.OrdenOpcion, IdTipoEvidencia = excluded.IdTipoEvidencia", officialOptions);
    }

    private void restoreAllowedAccreditations(Connection conn) throws SQLException {
        execute(conn, "DELETE FROM TipoAcreditacionPermitida WHERE IdTipoEvidencia IN (" + idList(officialTypes) + ")");
        upsertRows(conn, "INSERT INTO TipoAcreditacionPermitida (IdTipoEvidencia, IdAcreditacion) VALUES (?, ?)",
                officialAllowedAccreditations);
    }

    private void deleteUnusedCustomItems(Connection conn) throws SQLException {
        execute(conn, "DELETE FROM Opcion WHERE IdOpcion NOT IN (" + idList(officialOptions) + ") "
                + "AND IdOpcion NOT IN (SELECT IdOpcion FROM Evidencia WHERE IdOpcion IS NOT NULL) "
                + "AND (IdTipoEvidencia IN (" + idList(officialTypes) + ") "
                + "OR IdTipoEvidencia NOT IN (SELECT IdTipoEvidencia FROM Evidencia))");
        execute(conn, "DELETE FROM TipoEvidencia WHERE IdTipoEvidencia NOT IN (" + idList(officialTypes) + ") "
                + "AND IdTipoEvidencia NOT IN (SELECT IdTipoEvidencia FROM Evidencia)");
        execute(conn, "DELETE FROM TipoAcreditacionPermitida "
                + "WHERE IdTipoEvidencia NOT IN (SELECT IdTipoEvidencia FROM TipoEvidencia)");
        execute(conn, "DELETE FROM Categoria WHERE IdCategoria NOT IN (" + idList(officialCategories) + ") "
                + "AND IdCategoria NOT IN (SELECT IdCategoria FROM TipoEvidencia)");
    }

    // Las opciones en uso se agregan después de las oficiales.
    private void renumberPreservedOptions(Connection conn) throws SQLException {
        List<int[]> pendingOptions = new ArrayList<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT IdOpcion, IdTipoEvidencia FROM Opcion "
                     + "WHERE OrdenOpcion < 0 ORDER BY IdTipoEvidencia, IdOpcion")) {
            while (rs.next()) {
                pendingOptions.add(new int[] { rs.getInt(1), rs.getInt(2) });
            }
        }
        String sql = "UPDATE Opcion SET OrdenOpcion = (SELECT COALESCE(MAX(OrdenOpcion), 0) + 1 "
                   + "FROM Opcion WHERE IdTipoEvidencia = ? AND OrdenOpcion > 0) WHERE IdOpcion = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int[] option : pendingOptions) {
                ps.setInt(1, option[1]);
                ps.setInt(2, option[0]);
                ps.executeUpdate();
            }
        }
    }

    private List<String> listPreservedCustomItems(Connection conn) throws SQLException {
        List<String> preservedItems = new ArrayList<>();
        addDescriptions(conn, "SELECT 'Categoría ' || ClaveCategoria || ' - ' || NombreCategoria FROM Categoria "
                + "WHERE IdCategoria NOT IN (" + idList(officialCategories) + ") ORDER BY IdCategoria", preservedItems);
        addDescriptions(conn, "SELECT 'Tipo de actividad ' || ClaveTipoEvidencia || ' - ' || NombreTipoEvidencia "
                + "FROM TipoEvidencia WHERE IdTipoEvidencia NOT IN (" + idList(officialTypes) + ") "
                + "ORDER BY IdTipoEvidencia", preservedItems);
        addDescriptions(conn, "SELECT 'Opción \"' || o.NombreOpcion || '\" de ' || t.ClaveTipoEvidencia "
                + "FROM Opcion o INNER JOIN TipoEvidencia t ON o.IdTipoEvidencia = t.IdTipoEvidencia "
                + "WHERE o.IdOpcion NOT IN (" + idList(officialOptions) + ") ORDER BY o.IdOpcion", preservedItems);
        return preservedItems;
    }

    private static void moveOfficialKeysAside(Connection conn, List<Object[]> officialRows,
                                              String keyLookup, String keyUpdate) throws SQLException {
        int sequence = 1;
        for (Object[] row : officialRows) {
            String temporaryKey;
            do {
                temporaryKey = TEMPORARY_KEY_PREFIX + sequence++;
            } while (findIdByKey(conn, keyLookup, temporaryKey) != null);
            updateKey(conn, keyUpdate, temporaryKey, ((Number) row[0]).intValue());
        }
    }

    private static String freeCustomKey(Connection conn, String keyLookup, String officialKey) throws SQLException {
        String candidate = officialKey + CUSTOM_KEY_SUFFIX;
        int attempt = 2;
        while (findIdByKey(conn, keyLookup, candidate) != null) {
            candidate = officialKey + " (personalizado " + attempt + ")";
            attempt++;
        }
        return candidate;
    }

    private static void readRows(Connection conn, String sql, List<Object[]> rows) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            int columnCount = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                Object[] row = new Object[columnCount];
                for (int column = 0; column < columnCount; column++) {
                    row[column] = rs.getObject(column + 1);
                }
                rows.add(row);
            }
        }
    }

    private static void upsertRows(Connection conn, String sql, List<Object[]> rows) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (Object[] row : rows) {
                for (int column = 0; column < row.length; column++) {
                    ps.setObject(column + 1, row[column]);
                }
                ps.executeUpdate();
            }
        }
    }

    private static String idList(List<Object[]> rows) {
        if (rows.isEmpty()) {
            return "NULL";
        }
        StringBuilder ids = new StringBuilder();
        for (Object[] row : rows) {
            if (ids.length() > 0) {
                ids.append(", ");
            }
            ids.append(((Number) row[0]).intValue());
        }
        return ids.toString();
    }

    private static Integer findIdByKey(Connection conn, String sql, String key) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : null;
            }
        }
    }

    private static int countById(Connection conn, String sql, int id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private static void updateKey(Connection conn, String sql, String newKey, int id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, newKey);
            ps.setInt(2, id);
            ps.executeUpdate();
        }
    }

    private static void addDescriptions(Connection conn, String sql, List<String> descriptions) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                descriptions.add(rs.getString(1));
            }
        }
    }

    private static void execute(Connection conn, String sql) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute(sql);
        }
    }
}
