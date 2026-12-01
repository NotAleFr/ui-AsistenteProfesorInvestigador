package mx.unison.assistant.model;

import java.nio.file.Path;

// El documento exportado y, si se solicitó, el ZIP de adjuntos.
public class ArchivosConcentrado {

    private final Path archivoPrincipal;
    private final Path archivoZip;

    public ArchivosConcentrado(Path archivoPrincipal, Path archivoZip) {
        this.archivoPrincipal = archivoPrincipal;
        this.archivoZip = archivoZip;
    }

    public Path getArchivoPrincipal() {
        return archivoPrincipal;
    }

    public Path getArchivoZip() {
        return archivoZip;
    }
}
