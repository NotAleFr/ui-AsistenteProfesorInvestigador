package mx.unison.assistant.model;

/**
 * Estado de un plan académico (columna {@code PlanAcademico.Estado}).
 * Solo los planes {@code ACTIVO} aparecen en Seguimiento, Alertas y Reportes (RF-08, RF-24).
 */
public enum EstadoPlan {
    BORRADOR("Borrador"),
    ACTIVO("Activo"),
    ARCHIVADO("Archivado");

    private final String label;

    EstadoPlan(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    // Valor que se guarda en la columna Estado
    public String toDb() {
        return name();
    }

    public static EstadoPlan fromDb(String value) {
        for (EstadoPlan estado : values()) {
            if (estado.name().equals(value)) {
                return estado;
            }
        }
        throw new IllegalArgumentException("Estado de plan desconocido: " + value);
    }
}
