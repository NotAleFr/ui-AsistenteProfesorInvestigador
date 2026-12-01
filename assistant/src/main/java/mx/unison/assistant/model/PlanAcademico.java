package mx.unison.assistant.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Representa un Plan de Trabajo académico creado por el profesor-investigador
 * para organizar sus actividades por año y periodo semestral (tabla {@code PlanAcademico}).
 * Puede ser una versión de otro plan ({@code idPlanOrigen}) o una plantilla reutilizable.
 */
public class PlanAcademico {

    private int idPlanAcademico;
    private String nombrePlan;
    private int anioPlan;
    private String periodoPlan; // Formato YYYY-1 o YYYY-2
    private EstadoPlan estado = EstadoPlan.BORRADOR;
    private boolean esPlantilla;
    private Integer idPlanOrigen; // null si no deriva de otro plan
    private String fechaCreacion;     // "YYYY-MM-DD HH:MM:SS" en UTC (CURRENT_TIMESTAMP de SQLite)
    private String fechaModificacion; // "YYYY-MM-DD HH:MM:SS" en UTC

    public PlanAcademico() {
    }

    public PlanAcademico(int idPlanAcademico, String nombrePlan, int anioPlan, String periodoPlan) {
        this.idPlanAcademico = idPlanAcademico;
        this.nombrePlan = nombrePlan;
        this.anioPlan = anioPlan;
        this.periodoPlan = periodoPlan;
    }

    public int getIdPlanAcademico() {
        return idPlanAcademico;
    }

    public void setIdPlanAcademico(int idPlanAcademico) {
        this.idPlanAcademico = idPlanAcademico;
    }

    public String getNombrePlan() {
        return nombrePlan;
    }

    public void setNombrePlan(String nombrePlan) {
        this.nombrePlan = nombrePlan;
    }

    public int getAnioPlan() {
        return anioPlan;
    }

    public void setAnioPlan(int anioPlan) {
        this.anioPlan = anioPlan;
    }

    public String getPeriodoPlan() {
        return periodoPlan;
    }

    public void setPeriodoPlan(String periodoPlan) {
        this.periodoPlan = periodoPlan;
    }

    public EstadoPlan getEstado() {
        return estado;
    }

    public void setEstado(EstadoPlan estado) {
        this.estado = estado;
    }

    // Activo = en Seguimiento (RF-08)
    public boolean isActivo() {
        return estado == EstadoPlan.ACTIVO;
    }

    public boolean isEsPlantilla() {
        return esPlantilla;
    }

    public void setEsPlantilla(boolean esPlantilla) {
        this.esPlantilla = esPlantilla;
    }

    public Integer getIdPlanOrigen() {
        return idPlanOrigen;
    }

    public void setIdPlanOrigen(Integer idPlanOrigen) {
        this.idPlanOrigen = idPlanOrigen;
    }

    public String getFechaCreacion() {
        return fechaCreacion;
    }

    public void setFechaCreacion(String fechaCreacion) {
        this.fechaCreacion = fechaCreacion;
    }

    public String getFechaModificacion() {
        return fechaModificacion;
    }

    public void setFechaModificacion(String fechaModificacion) {
        this.fechaModificacion = fechaModificacion;
    }

    @Override
    public String toString() {
        return nombrePlan;
    }

    // Compara por id para que JComboBox.setSelectedItem() encuentre el valor guardado
    @Override
    public boolean equals(Object other) {
        if (!(other instanceof PlanAcademico)) {
            return false;
        }
        PlanAcademico that = (PlanAcademico) other;
        return idPlanAcademico == that.idPlanAcademico;
    }

    @Override
    public int hashCode() {
        return idPlanAcademico;
    }

    /**
     * Número de versión (1, 2, ...) de cada plan dentro de su linaje (RF-10). Las versiones se cuentan
     * en orden de creación desde la raíz que se encuentra subiendo por {@code idPlanOrigen}.
     * Un origen que no está en la lista (por ejemplo, una plantilla) cuenta como raíz.
     *
     * @param plans planes regulares.
     * @return mapa de {@code idPlanAcademico} a su número de versión.
     */
    public static Map<Integer, Integer> versionNumbers(List<PlanAcademico> plans) {
        Map<Integer, PlanAcademico> plansById = new HashMap<>();
        for (PlanAcademico plan : plans) {
            plansById.put(plan.getIdPlanAcademico(), plan);
        }
        Map<Integer, List<Integer>> idsByRoot = new HashMap<>();
        for (PlanAcademico plan : plans) {
            int rootId = lineageRootId(plan, plansById);
            idsByRoot.computeIfAbsent(rootId, key -> new ArrayList<>()).add(plan.getIdPlanAcademico());
        }
        Map<Integer, Integer> versions = new HashMap<>();
        for (List<Integer> lineageIds : idsByRoot.values()) {
            lineageIds.sort(null);
            for (int i = 0; i < lineageIds.size(); i++) {
                versions.put(lineageIds.get(i), i + 1);
            }
        }
        return versions;
    }

    // Sube por idPlanOrigen mientras el origen esté en la lista; los visitados evitan ciclos
    private static int lineageRootId(PlanAcademico plan, Map<Integer, PlanAcademico> plansById) {
        PlanAcademico current = plan;
        Set<Integer> visitedIds = new HashSet<>();
        visitedIds.add(current.getIdPlanAcademico());
        while (current.getIdPlanOrigen() != null && plansById.containsKey(current.getIdPlanOrigen())
                && visitedIds.add(current.getIdPlanOrigen())) {
            current = plansById.get(current.getIdPlanOrigen());
        }
        return current.getIdPlanAcademico();
    }
}
