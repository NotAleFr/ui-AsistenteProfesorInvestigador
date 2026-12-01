package mx.unison.assistant.service;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import mx.unison.assistant.data.AlertaDAO;
import mx.unison.assistant.data.CatalogoDAO;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.data.DocumentoDAO;
import mx.unison.assistant.data.EvidenciaDAO;
import mx.unison.assistant.data.PlanAcademicoDAO;
import mx.unison.assistant.model.Acreditacion;
import mx.unison.assistant.model.Categoria;
import mx.unison.assistant.model.Documento;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.Opcion;
import mx.unison.assistant.model.PlanAcademico;
import mx.unison.assistant.model.TipoEvidencia;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Mantenimiento del catálogo (RF-28) y restauración del catálogo oficial (RF-22)
class CatalogoCrudAndRestoreTest {

    private static final int CATEGORIA_INVESTIGACION = 2;
    private static final int CATEGORIA_TUTORIA = 3;
    private static final int CATEGORIA_OTROS = 5;
    private static final int TIPO_PONENCIA = 42;
    private static final int TIPO_JURADO_PREMIO = 81;
    private static final int TIPO_OTRAS_EVIDENCIAS = 82;
    private static final int OPCION_PONENCIA_INTERNACIONAL = 100;
    private static final int ACREDITACION_PENDIENTE = 1;
    private static final int ACREDITACION_EN_REVISION = 2;
    private static final int ACREDITACION_ACEPTADO = 3;
    private static final int ACREDITACION_PUBLICADO = 4;

    @TempDir
    Path tempDir;

    private CatalogoService catalogoService;
    private PlanService planService;
    private EvidenciaService evidenciaService;
    private AjustesService ajustesService;
    private int planCount = 0;

    @BeforeEach
    void setUp() {
        DatabaseConnection.setDbFilePath(tempDir.resolve("catalogo.db").toString());
        DocumentoService documentoService = new DocumentoService(
                new DocumentoDAO(), tempDir.resolve("archivos_adjuntos").toString());
        EvidenciaDAO evidenciaDAO = new EvidenciaDAO();
        AlertaService alertaService = new AlertaService(evidenciaDAO, new AlertaDAO());
        catalogoService = new CatalogoService(new CatalogoDAO());
        planService = new PlanService(new PlanAcademicoDAO(), evidenciaDAO, new CatalogoDAO(), documentoService, alertaService);
        evidenciaService = new EvidenciaService(evidenciaDAO, new CatalogoDAO(), documentoService, alertaService);
        ajustesService = new AjustesService(documentoService);
    }

    @AfterEach
    void tearDown() {
        DatabaseConnection.setDbFilePath(null);
    }

    // ---------- CRUD ----------

    @Test
    void testCategoriaSeAgregaEditaYEliminaConSusTiposYOpciones() throws Exception {
        int idCategoria = catalogoService.saveCategory(new Categoria(0, " X.1 ", "Divulgación", ""));
        Categoria guardada = categoria(idCategoria);
        assertEquals("X.1", guardada.getClaveCategoria());
        assertNull(guardada.getDefinicionCategoria());

        guardada.setNombreCategoria("Divulgación científica");
        catalogoService.saveCategory(guardada);
        assertEquals("Divulgación científica", categoria(idCategoria).getNombreCategoria());

        int idTipo = guardarTipo(idCategoria, "X.1.1", "Charla", List.of(ACREDITACION_PENDIENTE),
                List.of(opcion("Charla nacional", 5)));
        assertEquals(1, catalogoService.getOptions(idTipo).size());

        catalogoService.deleteCategory(idCategoria);

        assertFalse(catalogoService.getCategories().contains(guardada));
        assertTrue(catalogoService.getTypes(idCategoria).isEmpty());
        assertTrue(catalogoService.getOptions(idTipo).isEmpty());
        assertTrue(catalogoService.findAllowedAccreditations(idTipo).isEmpty());
    }

    @Test
    void testClavesRepetidasYDatosInvalidosSeRechazan() throws Exception {
        IllegalArgumentException claveCategoria = assertThrows(IllegalArgumentException.class,
                () -> catalogoService.saveCategory(new Categoria(0, "i.2", "Repetida", null)));
        assertTrue(claveCategoria.getMessage().contains("Ya existe una categoría"));
        assertThrows(IllegalArgumentException.class,
                () -> catalogoService.saveCategory(new Categoria(0, "X.2", "  ", null)));

        TipoEvidencia repetido = tipo(0, CATEGORIA_INVESTIGACION, "I.2.5.2", "Otra ponencia");
        IllegalArgumentException claveTipo = assertThrows(IllegalArgumentException.class,
                () -> catalogoService.saveType(repetido));
        assertTrue(claveTipo.getMessage().contains("Ya existe un tipo de actividad"));

        TipoEvidencia negativo = tipo(0, CATEGORIA_INVESTIGACION, "I.2.99", "Puntaje negativo");
        negativo.setPuntajeMaximo(-1);
        assertThrows(IllegalArgumentException.class, () -> catalogoService.saveType(negativo));

        Opcion opcionNegativa = opcion("Mala", -5);
        opcionNegativa.setIdTipoEvidencia(TIPO_PONENCIA);
        assertThrows(IllegalArgumentException.class, () -> catalogoService.addOption(opcionNegativa));

        // Editar un tipo conservando su propia clave sí se permite
        TipoEvidencia ponencia = tipoPorId(TIPO_PONENCIA);
        ponencia.setNombreTipoEvidencia("Ponencia editada");
        catalogoService.saveType(ponencia);
        assertEquals("Ponencia editada", tipoPorId(TIPO_PONENCIA).getNombreTipoEvidencia());
    }

    @Test
    void testTipoGuardaOpcionesEnOrdenYQuitaLasEliminadas() throws Exception {
        int idTipo = guardarTipo(CATEGORIA_OTROS, "O.1.2", "Estancia",
                List.of(ACREDITACION_PENDIENTE, ACREDITACION_ACEPTADO),
                List.of(opcion("Corta", 5), opcion("Larga", 10)));
        List<Opcion> opciones = catalogoService.getOptions(idTipo);
        assertEquals(List.of("Corta", "Larga"), nombres(opciones));
        assertEquals(List.of(ACREDITACION_PENDIENTE, ACREDITACION_ACEPTADO), idsAcreditacion(idTipo));

        // Se invierte el orden, se quita "Corta" y se agrega "Media" sin chocar con UNIQUE(IdTipoEvidencia, OrdenOpcion)
        Opcion larga = opciones.get(1);
        Opcion media = opcion("Media", 7);
        catalogoService.saveTypeDetails(tipoPorId(idTipo), List.of(),
                List.of(larga, media), List.of(opciones.get(0).getIdOpcion()));

        List<Opcion> finales = catalogoService.getOptions(idTipo);
        assertEquals(List.of("Larga", "Media"), nombres(finales));
        assertEquals(List.of(1, 2), ordenes(finales));
        assertTrue(catalogoService.findAllowedAccreditations(idTipo).isEmpty());

        catalogoService.deleteOption(finales.get(1).getIdOpcion());
        catalogoService.deleteType(idTipo);
        assertNull(tipoPorIdOrNull(idTipo));
    }

    @Test
    void testReordenarOpcionesEnDosPasos() throws Exception {
        List<Integer> idsOriginales = idsOpcion(catalogoService.getOptions(TIPO_PONENCIA));
        List<Integer> invertidos = new ArrayList<>(idsOriginales);
        java.util.Collections.reverse(invertidos);

        catalogoService.reorderOptions(TIPO_PONENCIA, invertidos);

        List<Opcion> reordenadas = catalogoService.getOptions(TIPO_PONENCIA);
        assertEquals(invertidos, idsOpcion(reordenadas));
        List<Integer> esperados = new ArrayList<>();
        for (int orden = 1; orden <= invertidos.size(); orden++) {
            esperados.add(orden);
        }
        assertEquals(esperados, ordenes(reordenadas));

        // Una lista incompleta se rechaza y no cambia nada
        assertThrows(IllegalArgumentException.class,
                () -> catalogoService.reorderOptions(TIPO_PONENCIA, invertidos.subList(0, 2)));
        assertEquals(invertidos, idsOpcion(catalogoService.getOptions(TIPO_PONENCIA)));
    }

    @Test
    void rechazaReordenamientoConDuplicadosNulosUOpcionesDeOtroTipo() throws Exception {
        int typeId = guardarTipo(CATEGORIA_OTROS, "TEST.1", "Tipo", List.of(),
                List.of(opcion("Primera", 1), opcion("Segunda", 2)));
        List<Integer> optionIds = idsOpcion(catalogoService.getOptions(typeId));
        int firstOptionId = optionIds.getFirst();
        int foreignOptionId = catalogoService.getOptions(TIPO_PONENCIA).getFirst().getIdOpcion();

        assertThrows(IllegalArgumentException.class,
                () -> catalogoService.reorderOptions(typeId, List.of(firstOptionId, firstOptionId)));
        assertThrows(IllegalArgumentException.class,
                () -> catalogoService.reorderOptions(typeId, Arrays.asList(firstOptionId, null)));
        assertThrows(IllegalArgumentException.class,
                () -> catalogoService.reorderOptions(typeId, List.of(firstOptionId, foreignOptionId)));
        assertEquals(optionIds, idsOpcion(catalogoService.getOptions(typeId)));
    }

    @Test
    void guardarTipoRechazaBorrarOpcionesAjenasOEnUso() throws Exception {
        TipoEvidencia ponencia = tipoPorId(TIPO_PONENCIA);
        List<Opcion> options = catalogoService.getOptions(TIPO_PONENCIA);
        int foreignTypeId = guardarTipo(CATEGORIA_OTROS, "TEST.2", "Otro tipo", List.of(),
                List.of(opcion("Ajena", 1)));
        List<Integer> foreignOptionIds = idsOpcion(catalogoService.getOptions(foreignTypeId));

        assertThrows(IllegalArgumentException.class,
                () -> catalogoService.saveTypeDetails(ponencia, List.of(), options, foreignOptionIds));
        assertEquals(foreignOptionIds, idsOpcion(catalogoService.getOptions(foreignTypeId)));

        int chosenOptionId = options.getFirst().getIdOpcion();
        registroConOpcion(TIPO_PONENCIA, chosenOptionId);
        assertThrows(IllegalStateException.class, () -> catalogoService.saveTypeDetails(
                ponencia, List.of(), options.subList(1, options.size()), List.of(chosenOptionId)));
        assertEquals(idsOpcion(options), idsOpcion(catalogoService.getOptions(TIPO_PONENCIA)));
    }

    @Test
    void guardarTipoPublicaIdentificadoresYOrdenSoloDespuesDeConfirmar() throws Exception {
        TipoEvidencia customType = tipo(0, CATEGORIA_OTROS, "TEST.3", "Tipo nuevo");
        Opcion option = opcion("Única", 2);
        option.setOrdenOpcion(9);
        assertThrows(SQLException.class, () -> catalogoService.saveTypeDetails(
                customType, List.of(-1), List.of(option), List.of()));
        assertEquals(0, customType.getIdTipoEvidencia());
        assertEquals(0, option.getIdOpcion());
        assertEquals(0, option.getIdTipoEvidencia());
        assertEquals(9, option.getOrdenOpcion());

        int typeId = catalogoService.saveTypeDetails(customType, List.of(), List.of(option), List.of());
        assertEquals(typeId, customType.getIdTipoEvidencia());
        assertEquals(typeId, option.getIdTipoEvidencia());
        assertEquals(catalogoService.getOptions(typeId).getFirst().getIdOpcion(), option.getIdOpcion());
        assertEquals(1, option.getOrdenOpcion());
    }

    @Test
    void testAcreditacionesPermitidasPorTipoYPorCategoria() throws Exception {
        catalogoService.saveAllowedAccreditations(TIPO_PONENCIA, List.of(ACREDITACION_PUBLICADO));
        assertEquals(List.of(ACREDITACION_PUBLICADO), idsAcreditacion(TIPO_PONENCIA));

        List<TipoEvidencia> tiposTutoria = catalogoService.getTypes(CATEGORIA_TUTORIA);
        assertFalse(tiposTutoria.isEmpty());
        catalogoService.applyAccreditationsToCategory(CATEGORIA_TUTORIA,
                List.of(ACREDITACION_PENDIENTE, ACREDITACION_EN_REVISION));
        for (TipoEvidencia tipo : tiposTutoria) {
            assertEquals(List.of(ACREDITACION_PENDIENTE, ACREDITACION_EN_REVISION),
                    idsAcreditacion(tipo.getIdTipoEvidencia()));
        }
        // Los tipos de otras categorías no cambian
        assertEquals(List.of(ACREDITACION_PUBLICADO), idsAcreditacion(TIPO_PONENCIA));

        catalogoService.applyAccreditationsToCategory(CATEGORIA_TUTORIA, List.of());
        assertTrue(idsAcreditacion(tiposTutoria.get(0).getIdTipoEvidencia()).isEmpty());
    }

    @Test
    void testBajaProtegidaCuandoHayEvidencias() throws Exception {
        int idCategoria = catalogoService.saveCategory(new Categoria(0, "X.3", "En uso", null));
        int idTipo = guardarTipo(idCategoria, "X.3.1", "Tipo en uso", List.of(),
                List.of(opcion("Elegida", 3), opcion("Libre", 1)));
        List<Opcion> opciones = catalogoService.getOptions(idTipo);
        registroConOpcion(idTipo, opciones.get(0).getIdOpcion());

        assertEquals(1, catalogoService.countRecordsByCategory(idCategoria));
        assertEquals(1, catalogoService.countRecordsByType(idTipo));
        IllegalStateException opcionEnUso = assertThrows(IllegalStateException.class,
                () -> catalogoService.deleteOption(opciones.get(0).getIdOpcion()));
        assertTrue(opcionEnUso.getMessage().contains("1 registro"));
        assertThrows(IllegalStateException.class, () -> catalogoService.deleteType(idTipo));
        assertThrows(IllegalStateException.class, () -> catalogoService.deleteCategory(idCategoria));

        // Guardar el tipo quitando la opción en uso tampoco cambia nada (una sola transacción)
        TipoEvidencia renombrado = tipoPorId(idTipo);
        renombrado.setNombreTipoEvidencia("Nombre que no debe quedar");
        assertThrows(IllegalStateException.class, () -> catalogoService.saveTypeDetails(renombrado, List.of(),
                List.of(opciones.get(1)), List.of(opciones.get(0).getIdOpcion())));
        assertEquals("Tipo en uso", tipoPorId(idTipo).getNombreTipoEvidencia());
        assertEquals(2, catalogoService.getOptions(idTipo).size());

        // La opción libre sí se puede borrar
        catalogoService.deleteOption(opciones.get(1).getIdOpcion());
        assertEquals(1, catalogoService.getOptions(idTipo).size());
    }

    // ---------- Restaurar catálogo (RF-22) ----------

    @Test
    void testRestaurarCatalogoConservaRubrosEnUsoYRestauraLosOficiales() throws Exception {
        // Rubros oficiales editados o borrados
        Categoria investigacion = categoria(CATEGORIA_INVESTIGACION);
        investigacion.setNombreCategoria("Investigación editada");
        catalogoService.saveCategory(investigacion);
        TipoEvidencia ponencia = tipoPorId(TIPO_PONENCIA);
        ponencia.setNombreTipoEvidencia("Ponencia editada");
        catalogoService.saveType(ponencia);
        Opcion internacional = opcionPorId(TIPO_PONENCIA, OPCION_PONENCIA_INTERNACIONAL);
        internacional.setPuntajeOpcion(99);
        catalogoService.updateOption(internacional);
        List<Integer> invertidas = idsOpcion(catalogoService.getOptions(TIPO_PONENCIA));
        java.util.Collections.reverse(invertidas);
        catalogoService.reorderOptions(TIPO_PONENCIA, invertidas);

        // Opción personalizada en uso y otra sin uso dentro de un tipo oficial
        Opcion opcionEnUso = opcion("Ponencia virtual", 4);
        opcionEnUso.setIdTipoEvidencia(TIPO_PONENCIA);
        catalogoService.addOption(opcionEnUso);
        Opcion opcionSinUso = opcion("Ponencia interna", 1);
        opcionSinUso.setIdTipoEvidencia(TIPO_PONENCIA);
        catalogoService.addOption(opcionSinUso);
        Evidencia registroOpcion = registroConOpcion(TIPO_PONENCIA, opcionEnUso.getIdOpcion());
        catalogoService.saveAllowedAccreditations(TIPO_PONENCIA, List.of(ACREDITACION_PUBLICADO));

        // Choque de claves: la clave oficial "O.1"/"O.1.1" la ocupan rubros personalizados en uso
        Categoria otros = categoria(CATEGORIA_OTROS);
        otros.setClaveCategoria("O.1-anterior");
        catalogoService.saveCategory(otros);
        TipoEvidencia otrasEvidencias = tipoPorId(TIPO_OTRAS_EVIDENCIAS);
        otrasEvidencias.setClaveTipoEvidencia("O.1.1-anterior");
        catalogoService.saveType(otrasEvidencias);
        int categoriaChoque = catalogoService.saveCategory(new Categoria(0, "O.1", "Mis otros", null));
        int tipoChoque = guardarTipo(categoriaChoque, "O.1.1", "Mi otra evidencia", List.of(), List.of());
        Evidencia registroChoque = registroConOpcion(tipoChoque, 0);

        // Choque sin uso: se elimina
        TipoEvidencia jurado = tipoPorId(TIPO_JURADO_PREMIO);
        String claveJurado = jurado.getClaveTipoEvidencia();
        jurado.setClaveTipoEvidencia(claveJurado + "-anterior");
        catalogoService.saveType(jurado);
        int tipoChoqueSinUso = guardarTipo(CATEGORIA_TUTORIA, claveJurado, "Sin uso", List.of(), List.of());

        // Categoría y tipo personalizados sin uso
        int categoriaSinUso = catalogoService.saveCategory(new Categoria(0, "X.8", "Sin uso", null));
        int tipoSinUso = guardarTipo(categoriaSinUso, "X.8.1", "Tipo sin uso", List.of(ACREDITACION_PENDIENTE),
                List.of(opcion("Única", 2)));

        // Rubro oficial borrado por el usuario (sin uso)
        catalogoService.deleteType(TIPO_JURADO_PREMIO);

        List<String> conservados = ajustesService.restoreCatalog();

        // Oficiales restaurados
        assertEquals("Investigación", categoria(CATEGORIA_INVESTIGACION).getNombreCategoria());
        assertEquals("O.1", categoria(CATEGORIA_OTROS).getClaveCategoria());
        TipoEvidencia ponenciaRestaurada = tipoPorId(TIPO_PONENCIA);
        assertTrue(ponenciaRestaurada.getNombreTipoEvidencia().startsWith("Participación con ponencia"));
        assertEquals(List.of(ACREDITACION_PENDIENTE, ACREDITACION_EN_REVISION, ACREDITACION_ACEPTADO, ACREDITACION_PUBLICADO),
                idsAcreditacion(TIPO_PONENCIA));
        assertEquals(15, opcionPorId(TIPO_PONENCIA, OPCION_PONENCIA_INTERNACIONAL).getPuntajeOpcion());
        assertEquals(1, opcionPorId(TIPO_PONENCIA, OPCION_PONENCIA_INTERNACIONAL).getOrdenOpcion());
        assertEquals("O.1.1", tipoPorId(TIPO_OTRAS_EVIDENCIAS).getClaveTipoEvidencia());
        assertEquals(claveJurado, tipoPorId(TIPO_JURADO_PREMIO).getClaveTipoEvidencia());

        // Personalizados en uso: se conservan con clave libre y se reportan
        assertEquals("O.1 (personalizado)", categoria(categoriaChoque).getClaveCategoria());
        assertEquals("O.1.1 (personalizado)", tipoPorId(tipoChoque).getClaveTipoEvidencia());
        Opcion opcionConservada = opcionPorId(TIPO_PONENCIA, opcionEnUso.getIdOpcion());
        assertNotNull(opcionConservada);
        assertEquals(invertidas.size() + 1, opcionConservada.getOrdenOpcion());
        assertEquals(List.of(
                "Categoría O.1 (personalizado) - Mis otros",
                "Tipo de actividad O.1.1 (personalizado) - Mi otra evidencia",
                "Opción \"Ponencia virtual\" de I.2.5.2"), conservados);

        // Personalizados sin uso: se eliminan
        assertNull(opcionPorId(TIPO_PONENCIA, opcionSinUso.getIdOpcion()));
        assertNull(tipoPorIdOrNull(tipoChoqueSinUso));
        assertNull(tipoPorIdOrNull(tipoSinUso));
        assertTrue(catalogoService.findAllowedAccreditations(tipoSinUso).isEmpty());
        assertFalse(catalogoService.getCategories().contains(new Categoria(categoriaSinUso, null, null, null)));

        // Las evidencias siguen apuntando a sus rubros
        assertEquals(opcionEnUso.getIdOpcion(),
                evidenciaService.findById(registroOpcion.getIdEvidencia()).get().getIdOpcion());
        assertEquals(tipoChoque, evidenciaService.findById(registroChoque.getIdEvidencia()).get().getIdTipoEvidencia());
        assertNoBrokenForeignKeys();

        // Una segunda restauración no cambia nada más
        assertEquals(conservados, ajustesService.restoreCatalog());
    }

    @Test
    void restaurarConservaTodasLasOpcionesDeUnTipoPersonalizadoEnUso() throws Exception {
        int typeId = guardarTipo(CATEGORIA_OTROS, "TEST.4", "Tipo en uso", List.of(),
                List.of(opcion("Primera", 1), opcion("Segunda", 2)));
        List<Opcion> originalOptions = catalogoService.getOptions(typeId);
        registroConOpcion(typeId, 0);

        ajustesService.restoreCatalog();

        List<Opcion> restoredOptions = catalogoService.getOptions(typeId);
        assertEquals(idsOpcion(originalOptions), idsOpcion(restoredOptions));
        assertEquals(nombres(originalOptions), nombres(restoredOptions));
        assertEquals(ordenes(originalOptions), ordenes(restoredOptions));
        assertNoBrokenForeignKeys();
    }

    @Test
    void restaurarEvitaClavesTemporalesOcupadasYComparaClavesSinDistinguirMayusculas() throws Exception {
        Categoria oficial = categoria(CATEGORIA_OTROS);
        oficial.setClaveCategoria("O.1-anterior");
        catalogoService.saveCategory(oficial);
        TipoEvidencia tipoOficial = tipoPorId(TIPO_OTRAS_EVIDENCIAS);
        tipoOficial.setClaveTipoEvidencia("O.1.1-anterior");
        catalogoService.saveType(tipoOficial);

        int temporalCategoryId = catalogoService.saveCategory(
                new Categoria(0, "#restaurando-1", "Categoría temporal", null));
        int temporalTypeId = guardarTipo(temporalCategoryId, "#restaurando-1", "Tipo temporal", List.of(), List.of());
        registroConOpcion(temporalTypeId, 0);

        int occupiedSuffixCategoryId = catalogoService.saveCategory(
                new Categoria(0, "O.1 (PERSONALIZADO)", "Sufijo ocupado", null));
        int occupiedSuffixTypeId = guardarTipo(occupiedSuffixCategoryId, "o.1.1 (PERSONALIZADO)", "Sufijo ocupado",
                List.of(), List.of());
        registroConOpcion(occupiedSuffixTypeId, 0);

        int customCategoryId = catalogoService.saveCategory(new Categoria(0, "o.1", "Categoría custom", null));
        int customTypeId = guardarTipo(customCategoryId, "o.1.1", "Tipo custom", List.of(), List.of());
        registroConOpcion(customTypeId, 0);

        ajustesService.restoreCatalog();

        assertEquals("#restaurando-1", categoria(temporalCategoryId).getClaveCategoria());
        assertEquals("#restaurando-1", tipoPorId(temporalTypeId).getClaveTipoEvidencia());
        assertEquals("O.1 (personalizado 2)", categoria(customCategoryId).getClaveCategoria());
        assertEquals("O.1.1 (personalizado 2)", tipoPorId(customTypeId).getClaveTipoEvidencia());
        assertEquals("O.1", categoria(CATEGORIA_OTROS).getClaveCategoria());
        assertEquals("O.1.1", tipoPorId(TIPO_OTRAS_EVIDENCIAS).getClaveTipoEvidencia());
        assertNoBrokenForeignKeys();
    }

    @Test
    void testRestaurarCatalogoSinPersonalizadosNoReportaNada() throws Exception {
        int tiposAntes = catalogoService.getAllTypes().size();
        assertTrue(ajustesService.restoreCatalog().isEmpty());
        assertEquals(tiposAntes, catalogoService.getAllTypes().size());
        assertEquals(5, catalogoService.getCategories().size());
    }

    // ---------- Adjuntos (IS-3.3) ----------

    @Test
    void testAdjuntosDeCategoriaPersonalizadaVanAOtros() throws Exception {
        Categoria investigacion = categoria(CATEGORIA_INVESTIGACION);
        String claveOficial = investigacion.getClaveCategoria();
        investigacion.setClaveCategoria("INVESTIGACION-EDITADA");
        catalogoService.saveCategory(investigacion);
        int idCategoria = catalogoService.saveCategory(
                new Categoria(0, claveOficial, "Investigación aplicada", null));
        int idTipo = guardarTipo(idCategoria, "X.5.1", "Proyecto aplicado", List.of(), List.of());
        Evidencia personalizada = registroConOpcion(idTipo, 0);
        Evidencia oficial = registroConOpcion(TIPO_PONENCIA, 0);

        evidenciaService.updateTracking(personalizada, List.of(crearPdf("personalizada.pdf")), null);
        evidenciaService.updateTracking(oficial, List.of(crearPdf("oficial.pdf")), null);

        assertTrue(rutaDocumento(personalizada).contains("/" + DocumentoService.OTHER_CATEGORIES_FOLDER + "/"));
        assertTrue(rutaDocumento(oficial).contains("/investigacion/"));
    }

    // ---------- Ayudantes ----------

    private int guardarTipo(int idCategoria, String clave, String nombre, List<Integer> acreditaciones,
                            List<Opcion> opciones) throws Exception {
        return catalogoService.saveTypeDetails(tipo(0, idCategoria, clave, nombre), acreditaciones, opciones, List.of());
    }

    private static TipoEvidencia tipo(int id, int idCategoria, String clave, String nombre) {
        TipoEvidencia tipo = new TipoEvidencia();
        tipo.setIdTipoEvidencia(id);
        tipo.setIdCategoria(idCategoria);
        tipo.setClaveTipoEvidencia(clave);
        tipo.setNombreTipoEvidencia(nombre);
        tipo.setPuntajeMaximo(10);
        return tipo;
    }

    private static Opcion opcion(String nombre, double puntaje) {
        Opcion opcion = new Opcion();
        opcion.setNombreOpcion(nombre);
        opcion.setPuntajeOpcion(puntaje);
        return opcion;
    }

    private Evidencia registroConOpcion(int idTipo, int idOpcion) throws Exception {
        planCount++;
        PlanAcademico plan = planService.createPlan("Plan catálogo " + planCount, 2026, "2026-2");
        Evidencia nueva = new Evidencia();
        nueva.setTitulo("Registro " + planCount);
        nueva.setPeriodo(plan.getPeriodoPlan());
        nueva.setIdTipoEvidencia(idTipo);
        nueva.setIdPlanAcademico(plan.getIdPlanAcademico());
        Evidencia registro = planService.addRecord(nueva);
        planService.activatePlan(plan.getIdPlanAcademico());
        if (idOpcion > 0) {
            registro.setIdOpcion(idOpcion);
            evidenciaService.updateTracking(registro, null, null);
        }
        return registro;
    }

    private Categoria categoria(int idCategoria) throws Exception {
        for (Categoria categoria : catalogoService.getCategories()) {
            if (categoria.getIdCategoria() == idCategoria) {
                return categoria;
            }
        }
        fail("No existe la categoría " + idCategoria);
        return null;
    }

    private TipoEvidencia tipoPorId(int idTipo) throws Exception {
        TipoEvidencia tipo = tipoPorIdOrNull(idTipo);
        assertNotNull(tipo, "No existe el tipo " + idTipo);
        return tipo;
    }

    private TipoEvidencia tipoPorIdOrNull(int idTipo) throws Exception {
        for (TipoEvidencia tipo : catalogoService.getAllTypes()) {
            if (tipo.getIdTipoEvidencia() == idTipo) {
                return tipo;
            }
        }
        return null;
    }

    private Opcion opcionPorId(int idTipo, int idOpcion) throws Exception {
        for (Opcion opcion : catalogoService.getOptions(idTipo)) {
            if (opcion.getIdOpcion() == idOpcion) {
                return opcion;
            }
        }
        return null;
    }

    private List<Integer> idsAcreditacion(int idTipo) throws Exception {
        List<Integer> ids = new ArrayList<>();
        for (Acreditacion acreditacion : catalogoService.findAllowedAccreditations(idTipo)) {
            ids.add(acreditacion.getIdAcreditacion());
        }
        return ids;
    }

    private static List<String> nombres(List<Opcion> opciones) {
        List<String> nombres = new ArrayList<>();
        for (Opcion opcion : opciones) {
            nombres.add(opcion.getNombreOpcion());
        }
        return nombres;
    }

    private static List<Integer> idsOpcion(List<Opcion> opciones) {
        List<Integer> ids = new ArrayList<>();
        for (Opcion opcion : opciones) {
            ids.add(opcion.getIdOpcion());
        }
        return ids;
    }

    private static List<Integer> ordenes(List<Opcion> opciones) {
        List<Integer> ordenes = new ArrayList<>();
        for (Opcion opcion : opciones) {
            ordenes.add(opcion.getOrdenOpcion());
        }
        return ordenes;
    }

    private String rutaDocumento(Evidencia registro) throws Exception {
        List<Documento> documentos = evidenciaService.findById(registro.getIdEvidencia()).get().getDocumentos();
        assertEquals(1, documentos.size());
        return documentos.get(0).getRutaAlmacenamiento();
    }

    private File crearPdf(String nombre) throws Exception {
        Path pdf = tempDir.resolve(nombre);
        Files.writeString(pdf, "contenido de prueba");
        return pdf.toFile();
    }

    private void assertNoBrokenForeignKeys() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + DatabaseConnection.getDbFilePath());
             Statement stmt = conn.createStatement();
             ResultSet broken = stmt.executeQuery("PRAGMA foreign_key_check")) {
            assertFalse(broken.next());
        }
    }
}
