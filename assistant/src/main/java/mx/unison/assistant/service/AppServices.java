package mx.unison.assistant.service;

import mx.unison.assistant.data.AlertaDAO;
import mx.unison.assistant.data.CatalogoDAO;
import mx.unison.assistant.data.EvidenciaDAO;
import mx.unison.assistant.data.PlanAcademicoDAO;
import mx.unison.assistant.data.UsuarioDAO;

public class AppServices {

    public final CatalogoService catalogo;
    public final PlanService planes;
    public final EvidenciaService evidencias;
    public final DocumentoService documentos;
    public final AlertaService alertas;
    public final AjustesService ajustes;
    public final ReporteService reportes;
    public final AuthService auth;
    public final BackupService respaldos;

    public AppServices() {
        EvidenciaDAO evidenciaDAO = new EvidenciaDAO();
        documentos = new DocumentoService();
        alertas = new AlertaService(evidenciaDAO, new AlertaDAO());

        CatalogoDAO catalogoDAO = new CatalogoDAO();
        catalogo = new CatalogoService(catalogoDAO);
        PlanAcademicoDAO planAcademicoDAO = new PlanAcademicoDAO();
        planes = new PlanService(planAcademicoDAO, evidenciaDAO, catalogoDAO, documentos, alertas);
        evidencias = new EvidenciaService(evidenciaDAO, catalogoDAO, documentos, alertas);
        ajustes = new AjustesService(documentos);
        UsuarioDAO usuarioDAO = new UsuarioDAO();
        auth = new AuthService(usuarioDAO);
        respaldos = new BackupService(documentos, alertas, usuarioDAO);
        reportes = new ReporteService(evidenciaDAO, planAcademicoDAO, documentos, auth);
    }
}
