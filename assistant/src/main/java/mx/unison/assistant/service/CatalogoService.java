package mx.unison.assistant.service;

import java.sql.SQLException;
import java.util.List;
import mx.unison.assistant.data.CatalogoDAO;
import mx.unison.assistant.model.Acreditacion;
import mx.unison.assistant.model.Categoria;
import mx.unison.assistant.model.Estatus;
import mx.unison.assistant.model.Opcion;
import mx.unison.assistant.model.TipoEvidencia;

/** Consulta y modifica el catálogo de actividades. */
public class CatalogoService {

    private final CatalogoDAO catalogoDAO;

    public CatalogoService(CatalogoDAO catalogoDAO) {
        this.catalogoDAO = catalogoDAO;
    }

    /** Categorías en el orden del Reglamento PEDPD, incluida "Otros" (RF-04). */
    public List<Categoria> getCategories() throws SQLException {
        return catalogoDAO.findAllCategorias();
    }

    /** Tipos de actividad de una categoría (RF-04). */
    public List<TipoEvidencia> getTypes(int idCategoria) throws SQLException {
        return catalogoDAO.findTiposByCategoria(idCategoria);
    }

    /** Todos los tipos de actividad, para el filtro de Seguimiento (RF-11). */
    public List<TipoEvidencia> getAllTypes() throws SQLException {
        return catalogoDAO.findAllTipos();
    }

    /** Opciones de evaluación de un tipo de actividad (Tabla 3). */
    public List<Opcion> getOptions(int idTipoEvidencia) throws SQLException {
        return catalogoDAO.findOpcionesByTipo(idTipoEvidencia);
    }

    /** Estatus de cumplimiento: Pendiente, En proceso, Entregado (Tabla 3). */
    public List<Estatus> getStatuses() throws SQLException {
        return catalogoDAO.findAllEstatus();
    }

    /** Estados de acreditación: Pendiente, En revisión, Aceptado, Publicado (Tabla 3). */
    public List<Acreditacion> getAccreditations() throws SQLException {
        return catalogoDAO.findAllAcreditaciones();
    }

    /** Acreditaciones válidas para un tipo de actividad; vacía si el tipo no la usa (RF-27). */
    public List<Acreditacion> findAllowedAccreditations(int idTipoEvidencia) throws SQLException {
        return catalogoDAO.findAllowedAccreditations(idTipoEvidencia);
    }

    // ---------- Categorías ----------

    /**
     * Agrega (ID 0) o actualiza una categoría después de validar clave y nombre.
     *
     * @return identificador de la categoría guardada.
     * @throws IllegalArgumentException si falta un dato o la clave ya existe.
     */
    public int saveCategory(Categoria categoria) throws SQLException {
        categoria.setClaveCategoria(requireText(categoria.getClaveCategoria(), "La clave de la categoría es obligatoria."));
        categoria.setNombreCategoria(requireText(categoria.getNombreCategoria(), "El nombre de la categoría es obligatorio."));
        categoria.setDefinicionCategoria(blankToNull(categoria.getDefinicionCategoria()));
        if (categoria.getIdCategoria() > 0) {
            catalogoDAO.updateCategoria(categoria);
            return categoria.getIdCategoria();
        }
        return catalogoDAO.insertCategoria(categoria);
    }

    /**
     * Elimina una categoría con sus tipos y opciones si ninguna evidencia la usa.
     *
     * @throws IllegalStateException si la categoría está en uso.
     */
    public void deleteCategory(int idCategoria) throws SQLException {
        catalogoDAO.deleteCategoria(idCategoria);
    }

    // ---------- Tipos de actividad ----------

    /**
     * Agrega (ID 0) o actualiza un tipo de actividad sin tocar sus opciones ni acreditaciones.
     *
     * @return identificador del tipo guardado.
     */
    public int saveType(TipoEvidencia tipo) throws SQLException {
        validateType(tipo);
        if (tipo.getIdTipoEvidencia() > 0) {
            catalogoDAO.updateTipoEvidencia(tipo);
            return tipo.getIdTipoEvidencia();
        }
        return catalogoDAO.insertTipoEvidencia(tipo);
    }

    /**
     * Guarda en una sola transacción un tipo de actividad, sus acreditaciones permitidas
     * y sus opciones en el orden de la lista (RF-28).
     *
     * @param tipo tipo nuevo (ID 0) o existente.
     * @param accreditationIds acreditaciones permitidas; vacía para ocultar la acreditación.
     * @param orderedOptions todas las opciones que deben quedar, en su orden final.
     * @param removedOptionIds opciones existentes que se eliminan.
     * @return identificador del tipo guardado.
     * @throws IllegalArgumentException si algún dato no es válido.
     * @throws IllegalStateException si una opción a eliminar está en uso.
     */
    public int saveTypeDetails(TipoEvidencia tipo, List<Integer> accreditationIds,
                               List<Opcion> orderedOptions, List<Integer> removedOptionIds) throws SQLException {
        validateType(tipo);
        for (Opcion option : orderedOptions) {
            validateOption(option);
        }
        return catalogoDAO.saveTipoEvidenciaDetails(tipo, accreditationIds, orderedOptions, removedOptionIds);
    }

    /**
     * Elimina un tipo de actividad con sus opciones si ninguna evidencia lo usa.
     *
     * @throws IllegalStateException si el tipo está en uso.
     */
    public void deleteType(int idTipoEvidencia) throws SQLException {
        catalogoDAO.deleteTipoEvidencia(idTipoEvidencia);
    }

    // ---------- Opciones ----------

    /**
     * Agrega una opción al final de la lista de su tipo de actividad.
     *
     * @return identificador generado.
     */
    public int addOption(Opcion opcion) throws SQLException {
        validateOption(opcion);
        int lastOrder = 0;
        for (Opcion existing : catalogoDAO.findOpcionesByTipo(opcion.getIdTipoEvidencia())) {
            lastOrder = Math.max(lastOrder, existing.getOrdenOpcion());
        }
        opcion.setOrdenOpcion(lastOrder + 1);
        return catalogoDAO.insertOpcion(opcion);
    }

    /** Actualiza nombre y puntaje de una opción; el orden se cambia con {@link #reorderOptions}. */
    public void updateOption(Opcion opcion) throws SQLException {
        if (opcion.getIdOpcion() <= 0) {
            throw new IllegalArgumentException("Identificador de opción inválido.");
        }
        validateOption(opcion);
        catalogoDAO.updateOpcion(opcion);
    }

    /**
     * Elimina una opción si ninguna evidencia la tiene elegida.
     *
     * @throws IllegalStateException si la opción está en uso.
     */
    public void deleteOption(int idOpcion) throws SQLException {
        catalogoDAO.deleteOpcion(idOpcion);
    }

    /** Cambia el orden de todas las opciones de un tipo de actividad. */
    public void reorderOptions(int idTipoEvidencia, List<Integer> orderedOptionIds) throws SQLException {
        catalogoDAO.reorderOpciones(idTipoEvidencia, orderedOptionIds);
    }

    // ---------- Acreditaciones permitidas ----------

    /** Reemplaza las acreditaciones permitidas de un tipo; vacía para que no use acreditación (RF-27). */
    public void saveAllowedAccreditations(int idTipoEvidencia, List<Integer> accreditationIds) throws SQLException {
        catalogoDAO.saveAllowedAccreditations(idTipoEvidencia, accreditationIds);
    }

    /** Aplica las mismas acreditaciones permitidas a todos los tipos de una categoría (RF-28). */
    public void applyAccreditationsToCategory(int idCategoria, List<Integer> accreditationIds) throws SQLException {
        catalogoDAO.applyAccreditationsToCategory(idCategoria, accreditationIds);
    }

    // ---------- Uso ----------

    /** Registros de evidencia que usan algún tipo de la categoría. */
    public int countRecordsByCategory(int idCategoria) throws SQLException {
        return catalogoDAO.countEvidenciasByCategoria(idCategoria);
    }

    /** Registros de evidencia que usan el tipo de actividad. */
    public int countRecordsByType(int idTipoEvidencia) throws SQLException {
        return catalogoDAO.countEvidenciasByTipo(idTipoEvidencia);
    }

    // ---------- Validaciones ----------

    private void validateType(TipoEvidencia tipo) throws SQLException {
        tipo.setClaveTipoEvidencia(requireText(tipo.getClaveTipoEvidencia(),
                "La clave del tipo de actividad es obligatoria."));
        tipo.setNombreTipoEvidencia(requireText(tipo.getNombreTipoEvidencia(),
                "El nombre del tipo de actividad es obligatorio."));
        tipo.setDefinicionTipoEvidencia(blankToNull(tipo.getDefinicionTipoEvidencia()));
        tipo.setContenidoAcreditacion(blankToNull(tipo.getContenidoAcreditacion()));
        if (tipo.getPuntajeMaximo() < 0) {
            throw new IllegalArgumentException("El puntaje máximo no puede ser negativo.");
        }
        if (tipo.getIdCategoria() <= 0) {
            throw new IllegalArgumentException("Selecciona la categoría del tipo de actividad.");
        }
    }

    private static void validateOption(Opcion opcion) {
        opcion.setNombreOpcion(requireText(opcion.getNombreOpcion(), "El nombre de la opción es obligatorio."));
        if (opcion.getPuntajeOpcion() < 0) {
            throw new IllegalArgumentException("El puntaje de la opción \"" + opcion.getNombreOpcion()
                    + "\" no puede ser negativo.");
        }
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
