package mx.unison.assistant.service;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import mx.unison.assistant.data.DatabaseConnection;

// Opciones de la pantalla de Ajustes (RF-22, RF-23)
public class AjustesService {

    public static final String FILES_IN_USE_MESSAGE = "No se borró nada: hay archivos adjuntos abiertos en otro "
            + "programa o sin permisos de escritura. Ciérralos y vuelve a intentar.";

    private final DocumentoService documentoService;

    public AjustesService(DocumentoService documentoService) {
        this.documentoService = documentoService;
    }

    // Deja el catálogo como viene en el Reglamento PEDPD; las evidencias se conservan (RF-22).
    // Regresa los rubros personalizados que se conservaron porque alguna evidencia los usa.
    public List<String> restoreCatalog() throws SQLException {
        return DatabaseConnection.restoreDefaultCatalog();
    }

    // Borra planes, evidencias, respaldos y adjuntos, y restaura el catálogo (RF-23).
    // Primero aparta los adjuntos: si alguno está abierto, se detiene sin borrar nada (IllegalStateException).
    // Si falla la base o el borrado de respaldos, los adjuntos regresan a su lugar.
    public void deleteAll() throws SQLException, IOException {
        deleteAllData(false);
    }

    // Borra también la cuenta local para volver a configurar la aplicación desde cero.
    public void resetApplication() throws SQLException, IOException {
        deleteAllData(true);
    }

    private void deleteAllData(boolean includeUser) throws SQLException, IOException {
        Path filesMovedAside;
        try {
            filesMovedAside = documentoService.moveAllFilesAside();
        } catch (IOException e) {
            throw new IllegalStateException(FILES_IN_USE_MESSAGE, e);
        }

        try {
            if (includeUser) {
                DatabaseConnection.resetFactoryDatabase();
            } else {
                DatabaseConnection.resetFullDatabase();
            }
        } catch (SQLException e) {
            restoreFiles(filesMovedAside, e);
            throw e;
        }

        try {
            DatabaseConnection.clearBackups();
        } catch (IOException e) {
            restoreFiles(filesMovedAside, e);
            throw e;
        }

        documentoService.deleteFilesMovedAside(filesMovedAside);
    }

    private void restoreFiles(Path filesMovedAside, Exception originalError) {
        try {
            documentoService.restoreFilesMovedAside(filesMovedAside);
        } catch (IOException restoreError) {
            originalError.addSuppressed(restoreError);
        }
    }
}
