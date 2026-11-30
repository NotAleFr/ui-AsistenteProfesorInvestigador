package mx.unison.assistant.model;

import java.nio.file.Path;

// Los dos archivos que deja la exportación de un concentrado (anual RF-18 o de periodo RF-16): el PDF y el ZIP de adjuntos
public class ArchivosConcentrado {

    private final Path archivoPdf;
    private final Path archivoZip;

    public ArchivosConcentrado(Path archivoPdf, Path archivoZip) {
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
