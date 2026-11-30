package mx.unison.assistant.model;

import java.nio.file.Path;

// El PDF y el ZIP de adjuntos que deja la exportación de un concentrado, anual (RF-18) o de periodo (RF-16)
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
