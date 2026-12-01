package mx.unison.assistant.ui.common;

import java.awt.Component;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.SwingWorker;
import javax.swing.filechooser.FileNameExtensionFilter;
import mx.unison.assistant.model.ArchivosConcentrado;
import mx.unison.assistant.service.AppServices;

public final class ConcentradoExport {

    private ConcentradoExport() {
    }

    public static Path askPdfDestination(AppServices services, Component parent,
            String dialogTitle, String suggestedFileName) {
        return askDestination(services, parent, dialogTitle, suggestedFileName, false, true);
    }

    public static Path askDestination(AppServices services, Component parent, String dialogTitle, String suggestedFileName,
            boolean excel, boolean includeAttachmentsZip) {
        JFileChooser fileChooser = new JFileChooser();
        fileChooser.setDialogTitle(dialogTitle);
        fileChooser.setFileFilter(excel
                ? new FileNameExtensionFilter("Libro de Excel (*.xlsx)", "xlsx")
                : new FileNameExtensionFilter("Documento PDF (*.pdf)", "pdf"));
        fileChooser.setSelectedFile(new File(suggestedFileName));

        int selection = fileChooser.showSaveDialog(parent);
        if (selection != JFileChooser.APPROVE_OPTION) {
            return null;
        }
        Path selectedFile = fileChooser.getSelectedFile().toPath();
        ArchivosConcentrado destinations = services.reportes.resolveExportPaths(selectedFile, excel, includeAttachmentsZip);
        Path documentPath = destinations.getArchivoPrincipal();
        Path zipPath = destinations.getArchivoZip();
        String message = zipPath != null
                ? "Se guardarán dos archivos:\n" + describeDestination(documentPath) + "\n"
                        + describeDestination(zipPath)
                : "Se guardará un archivo:\n" + describeDestination(documentPath);
        if (!Ui.confirm(parent, message + "\n\n¿Deseas continuar?")) {
            return null;
        }
        return documentPath;
    }

    private static String describeDestination(Path path) {
        // Un enlace roto también cuenta como archivo existente: se reemplazaría
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return "• " + path.toAbsolutePath() + " (ya existe, se reemplazará)";
        }
        return "• " + path.toAbsolutePath();
    }

    // reportName va en los mensajes, por ejemplo "el reporte anual 2026" o "el concentrado del periodo 2026-1".
    // onFinished corre en la interfaz al terminar, haya salido bien o mal (por ejemplo, para reactivar botones).
    public static void runInBackground(
            Component parent,
            String reportName,
            Callable<ArchivosConcentrado> export,
            Runnable onFinished) {
        SwingWorker<ArchivosConcentrado, Void> exportWorker = new SwingWorker<>() {
            @Override
            protected ArchivosConcentrado doInBackground() throws Exception {
                return export.call();
            }

            @Override
            protected void done() {
                onFinished.run();
                try {
                    ArchivosConcentrado savedFiles = get();
                    String savedPaths = savedFiles.getArchivoPrincipal().toString();
                    if (savedFiles.getArchivoZip() != null) {
                        savedPaths += "\n" + savedFiles.getArchivoZip();
                    }
                    Ui.info(
                        parent,
                        "Reporte exportado",
                        "Se guardó " + reportName + " en:\n" + savedPaths
                    );
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    showError(parent, "La exportación de " + reportName + " fue interrumpida. Intenta de nuevo.");
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    showError(parent, "No se pudo exportar " + reportName + ":\n" + cause.getMessage()
                        + "\n\nRevisa el problema e intenta de nuevo.");
                }
            }
        };
        exportWorker.execute();
    }

    private static void showError(Component parent, String message) {
        JOptionPane.showMessageDialog(parent, message, "Error", JOptionPane.ERROR_MESSAGE);
    }
}
