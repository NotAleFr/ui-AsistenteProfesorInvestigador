package mx.unison.assistant.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipFile;
import mx.unison.assistant.data.AlertaDAO;
import mx.unison.assistant.data.CatalogoDAO;
import mx.unison.assistant.data.DatabaseConnection;
import mx.unison.assistant.data.DocumentoDAO;
import mx.unison.assistant.data.EvidenciaDAO;
import mx.unison.assistant.data.PlanAcademicoDAO;
import mx.unison.assistant.model.ArchivosConcentrado;
import mx.unison.assistant.model.ConcentradoOptions;
import mx.unison.assistant.model.EstadoPlan;
import mx.unison.assistant.model.Evidencia;
import mx.unison.assistant.model.PlanAcademico;
import mx.unison.assistant.service.PlanService.DuplicateMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Versionado, duplicación, plantillas y movimiento de registros entre planes (RF-08, RF-09, RF-24 a RF-26).
 */
class PlanVersioningAndTemplatesTest {

    private static final int TIPO_DISENO_PLANES = 1;
    private static final int OPCION_COORDINADOR = 1;
    private static final int ESTATUS_PENDIENTE = 1;
    private static final int ESTATUS_ENTREGADO = 3;
    private static final int ACREDITACION_PENDIENTE = 1;
    private static final int ANIO = 2026;
    private static final String PERIODO = "2026-2";

    @TempDir
    Path tempDir;

    private PlanService planService;
    private EvidenciaService evidenciaService;
    private AlertaService alertaService;
    private ReporteService reporteService;
    private EvidenciaDAO evidenciaDAO;
    private DocumentoService documentoService;

    @BeforeEach
    void setUp() {
        DatabaseConnection.setDbFilePath(tempDir.resolve("versiones.db").toString());
        documentoService = new DocumentoService(
                new DocumentoDAO(), tempDir.resolve("archivos_adjuntos").toString());
        evidenciaDAO = new EvidenciaDAO();
        alertaService = new AlertaService(evidenciaDAO, new AlertaDAO());
        PlanAcademicoDAO planAcademicoDAO = new PlanAcademicoDAO();
        planService = new PlanService(planAcademicoDAO, evidenciaDAO, new CatalogoDAO(), documentoService, alertaService);
        evidenciaService = new EvidenciaService(evidenciaDAO, new CatalogoDAO(), documentoService, alertaService);
        reporteService = new ReporteService(evidenciaDAO, planAcademicoDAO, documentoService);
    }

    @AfterEach
    void tearDown() {
        DatabaseConnection.setDbFilePath(null);
    }

    @Test
    void testPlanNuevoEsBorradorConFechas() throws Exception {
        PlanAcademico plan = planService.createPlan("Plan 2026-2", ANIO, PERIODO);

        assertEquals(EstadoPlan.BORRADOR, plan.getEstado());
        assertFalse(plan.isEsPlantilla());
        assertNull(plan.getIdPlanOrigen());
        assertFalse(plan.getFechaCreacion().isBlank());
        assertFalse(plan.getFechaModificacion().isBlank());
    }

    @Test
    void testActivarNuevaVersionConservaLaAnteriorActiva() throws Exception {
        PlanAcademico v1 = planService.createPlan("Plan 2026-2", ANIO, PERIODO);
        Evidencia registroV1 = agregarRegistro(v1, "Comisión de plan de estudios");
        planService.activatePlan(v1.getIdPlanAcademico());
        entregarConAdjunto(registroV1, "constancia-v1.pdf");

        PlanAcademico v2 = planService.duplicatePlan(v1.getIdPlanAcademico(), DuplicateMode.NEW_VERSION,
                "Plan 2026-2 (v2)", ANIO, PERIODO);
        assertEquals(v1.getIdPlanAcademico(), v2.getIdPlanOrigen());
        assertEquals(EstadoPlan.BORRADOR, v2.getEstado());

        Evidencia registroV2 = planService.getRecords(v2.getIdPlanAcademico()).get(0);
        planService.activatePlan(v2.getIdPlanAcademico());
        entregarConAdjunto(registroV2, "constancia-v2.pdf");

        assertEquals(EstadoPlan.ACTIVO, planService.findPlanById(v1.getIdPlanAcademico()).get().getEstado());
        assertEquals(EstadoPlan.ACTIVO, planService.findPlanById(v2.getIdPlanAcademico()).get().getEstado());

        List<Evidencia> activos = evidenciaDAO.findActive();
        assertEquals(Set.of(registroV1.getIdEvidencia(), registroV2.getIdEvidencia()),
                activos.stream().map(Evidencia::getIdEvidencia).collect(java.util.stream.Collectors.toSet()));
        assertEquals(2, reporteService.getAnnualReport(ANIO).size());
        ConcentradoOptions options = new ConcentradoOptions(PERIODO, null, Set.of("Entregado"), true);
        ArchivosConcentrado summary = reporteService.exportPeriodSummaryXlsx(options, tempDir.resolve("concentrado"));
        try (ZipFile zipFile = new ZipFile(summary.getArchivoZip().toFile())) {
            assertEquals(2, zipFile.size());
        }
    }

    @Test
    void testCopiarSeleccionDeRegistrosReiniciaSeguimientoYConservaElOrigen() throws Exception {
        PlanAcademico origen = planService.createPlan("Origen de la copia", ANIO, PERIODO);
        PlanAcademico destino = planService.createPlan("Destino de la copia", ANIO, ANIO + "-1");
        Evidencia registro = agregarRegistro(origen, "Registro con adjunto");
        agregarRegistro(origen, "Registro no seleccionado");
        planService.activatePlan(origen.getIdPlanAcademico());
        entregarConAdjunto(registro, "original.pdf");

        int registroId = registro.getIdEvidencia();
        int origenId = origen.getIdPlanAcademico();
        int destinoId = destino.getIdPlanAcademico();
        assertThrows(IllegalArgumentException.class,
                () -> planService.copyRecords(List.of(registroId, 9999), origenId, destinoId));
        assertTrue(planService.getRecords(destinoId).isEmpty());

        planService.copyRecords(List.of(registroId, registroId), origenId, destinoId);
        List<Evidencia> copias = planService.getRecords(destinoId);
        assertEquals(1, copias.size());
        Evidencia copia = copias.getFirst();
        assertNotEquals(registroId, copia.getIdEvidencia());
        assertEquals(registro.getTitulo(), copia.getTitulo());
        assertEquals(registro.getDescripcion(), copia.getDescripcion());
        assertEquals(PERIODO, copia.getPeriodo());
        assertEquals("Pendiente", copia.getNombreEstatus());
        assertTrue(copia.getDocumentos().isEmpty());
        assertEquals(2, planService.getRecords(origenId).size());
        Evidencia original = evidenciaDAO.findById(registroId).orElseThrow();
        assertEquals("Entregado", original.getNombreEstatus());
        assertEquals(1, original.getDocumentos().size());
    }

    @Test
    void testActivarUnaVersionSoloCambiaElPlanElegido() throws Exception {
        PlanAcademico v1 = planService.createPlan("Plan base", ANIO, PERIODO);
        PlanAcademico v2 = planService.duplicatePlan(v1.getIdPlanAcademico(), DuplicateMode.NEW_VERSION,
                "Plan base (v2)", ANIO, PERIODO);
        PlanAcademico v3 = planService.duplicatePlan(v2.getIdPlanAcademico(), DuplicateMode.NEW_VERSION,
                "Plan base (v3)", ANIO, PERIODO);
        PlanAcademico independiente = planService.duplicatePlan(v1.getIdPlanAcademico(),
                DuplicateMode.INDEPENDENT_COPY, "Plan paralelo", ANIO, PERIODO);
        planService.activatePlan(v1.getIdPlanAcademico());
        planService.activatePlan(independiente.getIdPlanAcademico());

        // Desde la v3 se llega a la raíz v1 aunque no sea su origen directo
        assertEquals(v1.getIdPlanAcademico(), new PlanAcademicoDAO().findLineageRootId(v3.getIdPlanAcademico()));
        planService.activatePlan(v3.getIdPlanAcademico());

        assertEquals(EstadoPlan.ACTIVO, planService.findPlanById(v1.getIdPlanAcademico()).get().getEstado());
        assertEquals(EstadoPlan.BORRADOR, planService.findPlanById(v2.getIdPlanAcademico()).get().getEstado());
        assertEquals(EstadoPlan.ACTIVO, planService.findPlanById(v3.getIdPlanAcademico()).get().getEstado());
        // La copia independiente es otro linaje y sigue activa
        assertNull(independiente.getIdPlanOrigen());
        assertEquals(EstadoPlan.ACTIVO,
                planService.findPlanById(independiente.getIdPlanAcademico()).get().getEstado());
    }

    @Test
    void testPlantillaNoSePuedeActivar() throws Exception {
        PlanAcademico plan = planService.createPlan("Plan origen", ANIO, PERIODO);
        PlanAcademico plantilla = planService.duplicatePlan(plan.getIdPlanAcademico(), DuplicateMode.TEMPLATE,
                "Plantilla semestral", ANIO, PERIODO);

        assertTrue(plantilla.isEsPlantilla());
        assertEquals(List.of("Plan origen"), nombres(planService.listPlans()));
        assertEquals(List.of("Plantilla semestral"), nombres(planService.listTemplates()));
        assertThrows(IllegalArgumentException.class, () -> planService.activatePlan(plantilla.getIdPlanAcademico()));
        assertThrows(IllegalArgumentException.class,
                () -> new PlanAcademicoDAO().activate(plantilla.getIdPlanAcademico()));

        // El CHECK de la tabla también lo impide
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + DatabaseConnection.getDbFilePath());
             Statement stmt = conn.createStatement()) {
            assertThrows(SQLException.class, () -> stmt.executeUpdate(
                    "UPDATE PlanAcademico SET Estado = 'ACTIVO' WHERE IdPlanAcademico = "
                            + plantilla.getIdPlanAcademico()));
        }
        assertEquals(EstadoPlan.BORRADOR,
                planService.findPlanById(plantilla.getIdPlanAcademico()).get().getEstado());
    }

    @Test
    void testNombreUnicoPorAmbito() throws Exception {
        PlanAcademico plan = planService.createPlan("Plan común", ANIO, PERIODO);

        // Una plantilla puede llamarse igual que un plan, pero no igual que otra plantilla
        PlanAcademico plantilla = planService.duplicatePlan(plan.getIdPlanAcademico(), DuplicateMode.TEMPLATE,
                "Plan común", ANIO, PERIODO);
        assertTrue(plantilla.isEsPlantilla());
        assertThrows(IllegalArgumentException.class, () -> planService.duplicatePlan(plan.getIdPlanAcademico(),
                DuplicateMode.TEMPLATE, "PLAN COMÚN", ANIO, PERIODO));
        assertThrows(IllegalArgumentException.class, () -> planService.duplicatePlan(plan.getIdPlanAcademico(),
                DuplicateMode.INDEPENDENT_COPY, "plan común", ANIO, PERIODO));
        assertThrows(IllegalArgumentException.class, () -> planService.duplicatePlan(plan.getIdPlanAcademico(),
                DuplicateMode.INDEPENDENT_COPY, "Copia", 2026, "2027-1"));
        assertThrows(IllegalArgumentException.class, () -> planService.duplicatePlan(plantilla.getIdPlanAcademico(),
                DuplicateMode.NEW_VERSION, "Versión de plantilla", ANIO, PERIODO));
    }

    @Test
    void testDuplicarYCrearDesdePlantillaNoCopiaAdjuntos() throws Exception {
        PlanAcademico origen = planService.createPlan("Plan con adjuntos", ANIO, PERIODO);
        Evidencia registro = agregarRegistro(origen, "Registro con adjunto");
        registro.setDescripcion("Descripción base");
        planService.activatePlan(origen.getIdPlanAcademico());
        entregarConAdjunto(registro, "evidencia.pdf");

        PlanAcademico copia = planService.duplicatePlan(origen.getIdPlanAcademico(),
                DuplicateMode.INDEPENDENT_COPY, "Plan 2027-1", 2027, "2027-1");
        PlanAcademico plantilla = planService.duplicatePlan(origen.getIdPlanAcademico(),
                DuplicateMode.TEMPLATE, "Plantilla con adjuntos", ANIO, PERIODO);
        PlanAcademico desdePlantilla = planService.createPlanFromTemplate(plantilla.getIdPlanAcademico(),
                "Plan 2027-2", 2027, "2027-2");

        assertRegistroBase(copia, "2027-1");
        assertRegistroBase(plantilla, PERIODO);
        assertRegistroBase(desdePlantilla, "2027-2");
        assertNull(desdePlantilla.getIdPlanOrigen());
        assertFalse(desdePlantilla.isEsPlantilla());
        assertEquals(1, planService.countRecords(desdePlantilla.getIdPlanAcademico()));
        // El origen conserva su adjunto y su seguimiento
        Evidencia original = evidenciaDAO.findById(registro.getIdEvidencia()).get();
        assertEquals(1, original.getDocumentos().size());
        assertEquals(ESTATUS_ENTREGADO, original.getIdEstatus());

        assertThrows(IllegalArgumentException.class, () -> planService.createPlanFromTemplate(
                origen.getIdPlanAcademico(), "No es plantilla", ANIO, PERIODO));
    }

    @Test
    void testMoverRegistrosConservaAdjuntosYSeguimiento() throws Exception {
        PlanAcademico origen = planService.createPlan("Plan origen", ANIO, PERIODO);
        PlanAcademico destino = planService.createPlan("Plan destino", ANIO, "2026-1");
        Evidencia conAdjunto = agregarRegistro(origen, "Registro con adjunto");
        planService.activatePlan(origen.getIdPlanAcademico());
        entregarConAdjunto(conAdjunto, "movido.pdf");
        Evidencia sinAdjunto = agregarRegistro(origen, "Registro sin adjunto");

        planService.moveRecords(List.of(conAdjunto.getIdEvidencia(), sinAdjunto.getIdEvidencia()),
                origen.getIdPlanAcademico(), destino.getIdPlanAcademico());

        assertTrue(planService.getRecords(origen.getIdPlanAcademico()).isEmpty());
        assertEquals(2, planService.getRecords(destino.getIdPlanAcademico()).size());
        Evidencia movido = evidenciaDAO.findById(conAdjunto.getIdEvidencia()).get();
        assertEquals(destino.getIdPlanAcademico(), movido.getIdPlanAcademico());
        assertEquals(ESTATUS_ENTREGADO, movido.getIdEstatus());
        assertEquals(OPCION_COORDINADOR, movido.getIdOpcion());
        assertEquals(1, movido.getDocumentos().size());
        assertEquals(PERIODO, movido.getPeriodo());
    }

    @Test
    void testMoverDesdeOHaciaPlantillaFalla() throws Exception {
        PlanAcademico plan = planService.createPlan("Plan regular", ANIO, PERIODO);
        Evidencia registro = agregarRegistro(plan, "Registro regular");
        PlanAcademico plantilla = planService.duplicatePlan(plan.getIdPlanAcademico(), DuplicateMode.TEMPLATE,
                "Plantilla", ANIO, PERIODO);
        Evidencia registroPlantilla = planService.getRecords(plantilla.getIdPlanAcademico()).get(0);

        assertThrows(IllegalArgumentException.class,
                () -> planService.moveRecords(List.of(registro.getIdEvidencia()), null, plantilla.getIdPlanAcademico()));
        assertThrows(IllegalArgumentException.class, () -> planService.moveRecords(
                List.of(registroPlantilla.getIdEvidencia()), null, plan.getIdPlanAcademico()));
        assertThrows(IllegalArgumentException.class,
                () -> planService.moveRecords(List.of(), null, plan.getIdPlanAcademico()));
        assertEquals(plan.getIdPlanAcademico(),
                evidenciaDAO.findById(registro.getIdEvidencia()).get().getIdPlanAcademico());
    }

    @Test
    void testMoverEsAtomicoSiUnRegistroYaNoExiste() throws Exception {
        PlanAcademico origen = planService.createPlan("Plan origen", ANIO, PERIODO);
        PlanAcademico destino = planService.createPlan("Plan destino", ANIO, PERIODO);
        Evidencia registro = agregarRegistro(origen, "Registro");

        assertThrows(IllegalArgumentException.class, () -> evidenciaDAO.moveToPlan(
                List.of(registro.getIdEvidencia(), 9999), destino.getIdPlanAcademico(), null));
        assertEquals(origen.getIdPlanAcademico(),
                evidenciaDAO.findById(registro.getIdEvidencia()).get().getIdPlanAcademico());
    }

    @Test
    void testEliminarPlanOrigenConservaVersionesDerivadas() throws Exception {
        PlanAcademico v1 = planService.createPlan("Plan original", ANIO, PERIODO);
        agregarRegistro(v1, "Registro original");
        PlanAcademico v2 = planService.duplicatePlan(v1.getIdPlanAcademico(), DuplicateMode.NEW_VERSION,
                "Plan original (v2)", ANIO, PERIODO);

        planService.deletePlan(v1.getIdPlanAcademico());

        assertTrue(planService.findPlanById(v1.getIdPlanAcademico()).isEmpty());
        PlanAcademico conservada = planService.findPlanById(v2.getIdPlanAcademico()).get();
        assertNull(conservada.getIdPlanOrigen());
        assertEquals(1, planService.getRecords(v2.getIdPlanAcademico()).size());
    }

    @Test
    void testMoverValidaIdsYPlanDeOrigen() throws Exception {
        PlanAcademico origen = planService.createPlan("Plan origen", ANIO, PERIODO);
        PlanAcademico destino = planService.createPlan("Plan destino", ANIO, PERIODO);
        PlanAcademico otro = planService.createPlan("Plan otro", ANIO, PERIODO);
        Evidencia registro = agregarRegistro(origen, "Registro");
        Evidencia registroOtro = agregarRegistro(otro, "Registro de otro plan");
        int origenId = origen.getIdPlanAcademico();
        int destinoId = destino.getIdPlanAcademico();

        List<Integer> conNulo = new ArrayList<>();
        conNulo.add(registro.getIdEvidencia());
        conNulo.add(null);
        assertThrows(IllegalArgumentException.class, () -> planService.moveRecords(conNulo, origenId, destinoId));
        assertThrows(IllegalArgumentException.class, () -> planService.moveRecords(List.of(0), origenId, destinoId));
        assertThrows(IllegalArgumentException.class, () -> planService.moveRecords(null, origenId, destinoId));
        // Un registro que ya no está en el plan de origen cancela todo el movimiento
        assertThrows(IllegalArgumentException.class, () -> planService.moveRecords(
                List.of(registro.getIdEvidencia(), registroOtro.getIdEvidencia()), origenId, destinoId));
        assertThrows(IllegalArgumentException.class, () -> planService.moveRecords(
                List.of(registro.getIdEvidencia()), origenId, 9999));
        assertEquals(origenId, evidenciaDAO.findById(registro.getIdEvidencia()).get().getIdPlanAcademico());

        // Los repetidos se mueven una vez
        planService.moveRecords(List.of(registro.getIdEvidencia(), registro.getIdEvidencia()), origenId, destinoId);
        assertEquals(destinoId, evidenciaDAO.findById(registro.getIdEvidencia()).get().getIdPlanAcademico());
        // Ya está en el destino
        assertThrows(IllegalArgumentException.class, () -> planService.moveRecords(
                List.of(registro.getIdEvidencia()), null, destinoId));
    }

    @Test
    void testEliminarVariosRegistrosBorraSusAdjuntos() throws Exception {
        PlanAcademico plan = planService.createPlan("Plan con registros", ANIO, PERIODO);
        Evidencia conAdjunto = agregarRegistro(plan, "Registro con adjunto");
        planService.activatePlan(plan.getIdPlanAcademico());
        entregarConAdjunto(conAdjunto, "borrado.pdf");
        Evidencia sinAdjunto = agregarRegistro(plan, "Registro sin adjunto");
        Evidencia conservado = agregarRegistro(plan, "Registro conservado");
        Path archivo = archivoGuardado(conAdjunto);

        assertThrows(IllegalArgumentException.class, () -> planService.deleteRecords(List.of()));
        assertThrows(IllegalArgumentException.class, () -> planService.deleteRecords(List.of(-1)));

        int noBorrados = planService.deleteRecords(List.of(conAdjunto.getIdEvidencia(),
                sinAdjunto.getIdEvidencia(), conAdjunto.getIdEvidencia()));

        assertEquals(0, noBorrados);
        assertFalse(Files.exists(archivo));
        List<Evidencia> restantes = planService.getRecords(plan.getIdPlanAcademico());
        assertEquals(1, restantes.size());
        assertEquals(conservado.getIdEvidencia(), restantes.get(0).getIdEvidencia());
    }

    @Test
    void testEliminarVersionIntermediaConservaElLinaje() throws Exception {
        PlanAcademico v1 = planService.createPlan("Plan linaje", ANIO, PERIODO);
        PlanAcademico v2 = planService.duplicatePlan(v1.getIdPlanAcademico(), DuplicateMode.NEW_VERSION,
                "Plan linaje (v2)", ANIO, PERIODO);
        PlanAcademico v3 = planService.duplicatePlan(v2.getIdPlanAcademico(), DuplicateMode.NEW_VERSION,
                "Plan linaje (v3)", ANIO, PERIODO);
        planService.activatePlan(v1.getIdPlanAcademico());

        planService.deletePlan(v2.getIdPlanAcademico());

        assertEquals(v1.getIdPlanAcademico(),
                planService.findPlanById(v3.getIdPlanAcademico()).get().getIdPlanOrigen());
        planService.activatePlan(v3.getIdPlanAcademico());
        assertEquals(EstadoPlan.ACTIVO, planService.findPlanById(v1.getIdPlanAcademico()).get().getEstado());
        assertEquals(EstadoPlan.ACTIVO, planService.findPlanById(v3.getIdPlanAcademico()).get().getEstado());
    }

    @Test
    void testEliminarRaizConVariosHijosConservaElLinaje() throws Exception {
        PlanAcademico v1 = planService.createPlan("Plan raíz", ANIO, PERIODO);
        PlanAcademico v2 = planService.duplicatePlan(v1.getIdPlanAcademico(), DuplicateMode.NEW_VERSION,
                "Plan raíz (v2)", ANIO, PERIODO);
        PlanAcademico v2b = planService.duplicatePlan(v1.getIdPlanAcademico(), DuplicateMode.NEW_VERSION,
                "Plan raíz (v2b)", ANIO, PERIODO);

        planService.deletePlan(v1.getIdPlanAcademico());

        // El hijo más antiguo queda como raíz nueva
        assertNull(planService.findPlanById(v2.getIdPlanAcademico()).get().getIdPlanOrigen());
        assertEquals(v2.getIdPlanAcademico(),
                planService.findPlanById(v2b.getIdPlanAcademico()).get().getIdPlanOrigen());
        planService.activatePlan(v2.getIdPlanAcademico());
        planService.activatePlan(v2b.getIdPlanAcademico());
        assertEquals(EstadoPlan.ACTIVO, planService.findPlanById(v2.getIdPlanAcademico()).get().getEstado());
        assertEquals(EstadoPlan.ACTIVO, planService.findPlanById(v2b.getIdPlanAcademico()).get().getEstado());
    }

    @Test
    void testCopiarDesdeOrigenDeOtroTipoNoCreaPlan() throws Exception {
        PlanAcademico plan = planService.createPlan("Plan regular", ANIO, PERIODO);
        agregarRegistro(plan, "Registro");
        PlanAcademico copia = new PlanAcademico(0, "Copia fallida", ANIO, PERIODO);
        PlanAcademicoDAO planDAO = new PlanAcademicoDAO();

        assertThrows(IllegalArgumentException.class,
                () -> planDAO.insertWithBaseRecords(copia, plan.getIdPlanAcademico(), true, PERIODO));
        assertThrows(IllegalArgumentException.class,
                () -> planDAO.insertWithBaseRecords(copia, 9999, false, PERIODO));
        assertEquals(0, copia.getIdPlanAcademico());
        assertEquals(List.of("Plan regular"), nombres(planService.listPlans()));
    }

    @Test
    void testActualizarPlanConTriggersRecursivos() throws Exception {
        PlanAcademico plan = planService.createPlan("Plan recursivo", ANIO, PERIODO);
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + DatabaseConnection.getDbFilePath());
             Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA recursive_triggers = ON");
            stmt.executeUpdate("UPDATE PlanAcademico SET FechaModificacion = '2000-01-01 00:00:00' "
                    + "WHERE IdPlanAcademico = " + plan.getIdPlanAcademico());
            stmt.executeUpdate("UPDATE PlanAcademico SET NombrePlan = 'Plan renombrado' "
                    + "WHERE IdPlanAcademico = " + plan.getIdPlanAcademico());
        }

        PlanAcademico actualizado = planService.findPlanById(plan.getIdPlanAcademico()).get();
        assertEquals("Plan renombrado", actualizado.getNombrePlan());
        assertFalse(actualizado.getFechaModificacion().startsWith("2000-"));
    }

    @Test
    void testAgregarRegistroActualizaFechaModificacionDelPlan() throws Exception {
        PlanAcademico plan = planService.createPlan("Plan fechas", ANIO, PERIODO);
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + DatabaseConnection.getDbFilePath());
             Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("UPDATE PlanAcademico SET FechaModificacion = '2000-01-01 00:00:00' "
                    + "WHERE IdPlanAcademico = " + plan.getIdPlanAcademico());
        }

        agregarRegistro(plan, "Registro nuevo");

        PlanAcademico actualizado = planService.findPlanById(plan.getIdPlanAcademico()).get();
        assertFalse(actualizado.getFechaModificacion().startsWith("2000-"));
        assertEquals(plan.getFechaCreacion(), actualizado.getFechaCreacion());
    }

    private void assertRegistroBase(PlanAcademico plan, String periodoEsperado) throws Exception {
        List<Evidencia> registros = planService.getRecords(plan.getIdPlanAcademico());
        assertEquals(1, registros.size());
        Evidencia copia = registros.get(0);
        assertEquals("Registro con adjunto", copia.getTitulo());
        assertEquals(periodoEsperado, copia.getPeriodo());
        assertEquals(Integer.parseInt(periodoEsperado.substring(0, 4)), copia.getAnio());
        assertEquals(TIPO_DISENO_PLANES, copia.getIdTipoEvidencia());
        assertEquals(ESTATUS_PENDIENTE, copia.getIdEstatus());
        assertEquals(ACREDITACION_PENDIENTE, copia.getIdAcreditacion());
        assertEquals(0, copia.getIdOpcion());
        assertNull(copia.getFechaInicio());
        assertNull(copia.getFechaFinalizacion());
        assertTrue(copia.getDocumentos().isEmpty());
        assertEquals(EstadoPlan.BORRADOR, plan.getEstado());
    }

    private Evidencia agregarRegistro(PlanAcademico plan, String titulo) throws Exception {
        Evidencia ev = new Evidencia();
        ev.setTitulo(titulo);
        ev.setPeriodo(plan.getPeriodoPlan());
        ev.setIdTipoEvidencia(TIPO_DISENO_PLANES);
        ev.setIdPlanAcademico(plan.getIdPlanAcademico());
        return planService.addRecord(ev);
    }

    // Marca el registro como Entregado con una opción y un PDF adjunto; su plan debe estar activo
    private void entregarConAdjunto(Evidencia registro, String nombreArchivo) throws Exception {
        Path archivo = tempDir.resolve(nombreArchivo);
        Files.writeString(archivo, "contenido " + nombreArchivo);
        Evidencia seguimiento = evidenciaDAO.findById(registro.getIdEvidencia()).get();
        seguimiento.setDescripcion(registro.getDescripcion());
        seguimiento.setIdEstatus(ESTATUS_ENTREGADO);
        seguimiento.setIdOpcion(OPCION_COORDINADOR);
        seguimiento.setFechaInicio("2026-08-15");
        seguimiento.setFechaFinalizacion("2026-12-15");
        List<File> archivos = new ArrayList<>();
        archivos.add(archivo.toFile());
        evidenciaService.updateTracking(seguimiento, archivos, null);
    }

    private Path archivoGuardado(Evidencia registro) throws Exception {
        Evidencia guardado = evidenciaDAO.findById(registro.getIdEvidencia()).get();
        Path archivo = documentoService.resolveFile(guardado.getDocumentos().get(0));
        assertTrue(Files.exists(archivo));
        return archivo;
    }

    private List<String> nombres(List<PlanAcademico> planes) {
        List<String> nombres = new ArrayList<>();
        for (PlanAcademico plan : planes) {
            nombres.add(plan.getNombrePlan());
        }
        return nombres;
    }
}
