package mx.unison.assistant.model;

import java.util.List;
import java.util.Set;

public record ConcentradoOptions(String period, Integer planId, Set<String> statuses, boolean includeAttachmentsZip) {

    public static final List<String> STATUS_ORDER = List.of("Entregado", "En proceso", "Pendiente");

    public ConcentradoOptions {
        statuses = Set.copyOf(statuses);
    }
}
