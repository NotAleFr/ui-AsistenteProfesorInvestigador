package mx.unison.assistant.model;

import java.nio.file.Path;

// Los dos archivos que deja la exportación del reporte anual (RF-18): el PDF y el ZIP de adjuntos
public class ArchivosReporteAnual {

    private final Path archivoPdf;
    private final Path archivoZip;

    public ArchivosReporteAnual(Path archivoPdf, Path archivoZip) {
        this.archivoPdf = archivoPdf;
        this.archivoZip = archivoZip;
    }

    public Path getArchivoPdf() {
        return archivoPdf;
    }

    public Path getArchivoZip() {
        return archivoZip;
    }
}
