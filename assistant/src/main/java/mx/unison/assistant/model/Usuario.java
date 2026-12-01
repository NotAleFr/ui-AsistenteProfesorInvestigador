package mx.unison.assistant.model;

import java.time.LocalDateTime;

public record Usuario(String nombreCompleto, String nombreUsuario, LocalDateTime fechaCreacion) {}
