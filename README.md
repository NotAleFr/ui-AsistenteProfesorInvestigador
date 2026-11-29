# Asistente Profesor-Investigador

Aplicación de escritorio en Java 27 (Swing, FlatLaf y SQLite) para gestionar planes académicos, evidencias y seguimiento del PEDPD.

## Requisitos

- JDK 27 (incluye `jpackage`)
- Apache Maven 3.9+

## Funcionalidades

- **Plan académico:** planes por periodo (`AAAA-1` / `AAAA-2`) con nombre único, registros por categoría PEDPD, borrador, alta a Seguimiento y eliminación con limpieza de adjuntos.
- **Seguimiento de evidencias:** tabla con indicadores por estatus, pestañas por semestre, búsqueda por título (insensible a mayúsculas y acentos), filtros combinados, opciones con puntaje y adjuntos (`.pdf`, `.jpg`, `.jpeg`, `.png`, `.docx`, `.xlsx`) con hash SHA-256.
- **Alertas y recordatorios:** evaluación automática RF-19, bandeja con marcado de leídas por sesión y recordatorios al iniciar (RF-21).
- **Ajustes y persistencia:** restauración de catálogo, restablecimiento total con doble confirmación, SQLite en modo WAL, verificación de integridad al arranque y respaldos automáticos.

## Desarrollo

Desde `assistant/`:

```bash
cd assistant
mvn compile exec:java
```

## Pruebas

```bash
cd assistant
mvn test
```

## Compilación y empaquetado

Empaquetado portable (`app-image`) con `jpackage`:

```bash
cd assistant
mvn -Pjpackage package
```

Instaladores nativos opcionales:

```bash
# macOS (dmg o pkg)
mvn -Pjpackage package -Djpackage.type=dmg

# Windows (msi o exe; requiere WiX Toolset)
mvn -Pjpackage package -Djpackage.type=msi
```

Para sobrescribir el directorio de base de datos y adjuntos:

```bash
-Dasistente.dataDir=<ruta>
```
