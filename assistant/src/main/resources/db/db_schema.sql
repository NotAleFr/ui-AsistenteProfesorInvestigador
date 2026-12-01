-- ============================================================
-- Creación de la base de datos de evidencias (SQLite 3.37+)
-- ============================================================
PRAGMA foreign_keys = ON;

-- ---------- Catálogos ----------

CREATE TABLE Categoria (
    IdCategoria         INTEGER PRIMARY KEY AUTOINCREMENT,
    ClaveCategoria      TEXT NOT NULL UNIQUE,
    NombreCategoria     TEXT NOT NULL,
    DefinicionCategoria TEXT
) STRICT;

CREATE TABLE TipoEvidencia (
    IdTipoEvidencia         INTEGER PRIMARY KEY AUTOINCREMENT,
    ClaveTipoEvidencia      TEXT NOT NULL UNIQUE,
    NombreTipoEvidencia     TEXT NOT NULL,
    DefinicionTipoEvidencia TEXT,
    ContenidoAcreditacion   TEXT,
    PuntajeMaximo           REAL CHECK (PuntajeMaximo >= 0),
    IdCategoria             INTEGER NOT NULL,
    FOREIGN KEY (IdCategoria) REFERENCES Categoria (IdCategoria)
        ON UPDATE CASCADE ON DELETE RESTRICT
) STRICT;

CREATE TABLE Opcion (
    IdOpcion        INTEGER PRIMARY KEY AUTOINCREMENT,
    NombreOpcion    TEXT NOT NULL,
    PuntajeOpcion   REAL CHECK (PuntajeOpcion >= 0),
    OrdenOpcion     INTEGER NOT NULL,
    IdTipoEvidencia INTEGER NOT NULL,
    UNIQUE (IdTipoEvidencia, OrdenOpcion),
    UNIQUE (IdOpcion, IdTipoEvidencia),
    FOREIGN KEY (IdTipoEvidencia) REFERENCES TipoEvidencia (IdTipoEvidencia)
        ON UPDATE CASCADE ON DELETE RESTRICT
) STRICT;

CREATE TABLE Estatus (
    IdEstatus     INTEGER PRIMARY KEY AUTOINCREMENT,
    NombreEstatus TEXT NOT NULL UNIQUE
) STRICT;

CREATE TABLE Acreditacion (
    IdAcreditacion     INTEGER PRIMARY KEY AUTOINCREMENT,
    NombreAcreditacion TEXT NOT NULL UNIQUE
) STRICT;

-- ---------- Tablas principales ----------

CREATE TABLE Evidencia (
    IdEvidencia       INTEGER PRIMARY KEY AUTOINCREMENT,
    Titulo            TEXT NOT NULL,
    Descripcion       TEXT,
    Anio              INTEGER NOT NULL CHECK (Anio BETWEEN 1900 AND 2200),
    Periodo           TEXT NOT NULL,
    FechaInicio       TEXT,                -- ISO 8601: YYYY-MM-DD
    FechaFinalizacion TEXT,                -- ISO 8601: YYYY-MM-DD
    FechaModificacion TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    IdTipoEvidencia   INTEGER NOT NULL,
    IdOpcion          INTEGER,             -- se elige en Seguimiento; NULL mientras no se elija
    IdEstatus         INTEGER NOT NULL DEFAULT 1,   -- 1 = Pendiente
    IdAcreditacion    INTEGER NOT NULL DEFAULT 1,   -- 1 = Pendiente
    IdPlanAcademico   INTEGER NOT NULL,
    CHECK (FechaInicio IS NULL OR FechaFinalizacion IS NULL
           OR FechaFinalizacion >= FechaInicio),
    FOREIGN KEY (IdTipoEvidencia) REFERENCES TipoEvidencia (IdTipoEvidencia)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    -- La opción debe pertenecer al mismo tipo de actividad de la evidencia
    FOREIGN KEY (IdOpcion, IdTipoEvidencia) REFERENCES Opcion (IdOpcion, IdTipoEvidencia)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    FOREIGN KEY (IdEstatus)       REFERENCES Estatus (IdEstatus)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    FOREIGN KEY (IdAcreditacion)  REFERENCES Acreditacion (IdAcreditacion)
        ON UPDATE CASCADE ON DELETE RESTRICT,
    FOREIGN KEY (IdPlanAcademico) REFERENCES PlanAcademico (IdPlanAcademico)
        ON UPDATE CASCADE ON DELETE RESTRICT
) STRICT;

CREATE TABLE Documento (
    IdDocumento        INTEGER PRIMARY KEY AUTOINCREMENT,
    RutaAlmacenamiento TEXT NOT NULL UNIQUE,
    NombreOriginal     TEXT NOT NULL,
    TamanoBytes        INTEGER NOT NULL CHECK (TamanoBytes >= 0),
    SHA256             TEXT NOT NULL CHECK (length(SHA256) = 64),
    FechaSubida        TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    IdEvidencia        INTEGER NOT NULL,
    FOREIGN KEY (IdEvidencia) REFERENCES Evidencia (IdEvidencia)
        ON UPDATE CASCADE ON DELETE CASCADE
) STRICT;

-- Estado: BORRADOR (RF-07), ACTIVO en Seguimiento (RF-08), ARCHIVADO (compatibilidad).
-- Una plantilla (RF-25) nunca puede estar activa. Debe coincidir con DatabaseMigrator (v2).
CREATE TABLE PlanAcademico (
    IdPlanAcademico   INTEGER PRIMARY KEY AUTOINCREMENT,
    NombrePlan        TEXT NOT NULL,
    AnioPlan          INTEGER NOT NULL,
    PeriodoPlan       TEXT NOT NULL,
    Estado            TEXT NOT NULL DEFAULT 'BORRADOR' CHECK (Estado IN ('BORRADOR', 'ACTIVO', 'ARCHIVADO')),
    EsPlantilla       INTEGER NOT NULL DEFAULT 0 CHECK (EsPlantilla IN (0, 1)),
    IdPlanOrigen      INTEGER REFERENCES PlanAcademico (IdPlanAcademico) ON DELETE SET NULL,
    FechaCreacion     TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FechaModificacion TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (NOT (EsPlantilla = 1 AND Estado = 'ACTIVO'))
) STRICT;

-- Acreditaciones válidas por tipo de actividad (RF-27). Un tipo sin filas no usa acreditación
-- y los reportes muestran "N/A". Debe coincidir con DatabaseMigrator (v3).
CREATE TABLE TipoAcreditacionPermitida (
    IdTipoEvidencia INTEGER NOT NULL,
    IdAcreditacion  INTEGER NOT NULL,
    PRIMARY KEY (IdTipoEvidencia, IdAcreditacion),
    FOREIGN KEY (IdTipoEvidencia) REFERENCES TipoEvidencia (IdTipoEvidencia) ON DELETE CASCADE,
    FOREIGN KEY (IdAcreditacion)  REFERENCES Acreditacion  (IdAcreditacion)  ON DELETE CASCADE
) STRICT;

CREATE TABLE Alertas (
	IdAlerta INTEGER PRIMARY KEY AUTOINCREMENT,
	ContenidoAlerta TEXT NOT NULL,
	FechaHoraCreacion TEXT DEFAULT CURRENT_TIMESTAMP
) STRICT;

-- ---------- Índices sobre llaves foráneas ----------

CREATE INDEX idx_tipoevidencia_categoria ON TipoEvidencia (IdCategoria);
CREATE INDEX idx_evidencia_tipo          ON Evidencia (IdTipoEvidencia);
CREATE INDEX idx_evidencia_opcion        ON Evidencia (IdOpcion);
CREATE INDEX idx_evidencia_estatus       ON Evidencia (IdEstatus);
CREATE INDEX idx_evidencia_acreditacion  ON Evidencia (IdAcreditacion);
CREATE INDEX idx_evidencia_plan          ON Evidencia (IdPlanAcademico);
CREATE INDEX idx_documento_evidencia     ON Documento (IdEvidencia);
CREATE INDEX idx_planacademico_origen   ON PlanAcademico (IdPlanOrigen);

-- ---------- Trigger: actualizar FechaModificacion ----------

CREATE TRIGGER trg_evidencia_fecha_modificacion
AFTER UPDATE ON Evidencia
FOR EACH ROW
WHEN NEW.FechaModificacion = OLD.FechaModificacion
BEGIN
    UPDATE Evidencia
       SET FechaModificacion = CURRENT_TIMESTAMP
     WHERE IdEvidencia = NEW.IdEvidencia;
END;

CREATE TRIGGER trg_planacademico_fecha_modificacion
AFTER UPDATE OF NombrePlan, AnioPlan, PeriodoPlan, Estado, EsPlantilla, IdPlanOrigen, FechaCreacion ON PlanAcademico
FOR EACH ROW
WHEN NEW.FechaModificacion = OLD.FechaModificacion
BEGIN
    UPDATE PlanAcademico
       SET FechaModificacion = CURRENT_TIMESTAMP
     WHERE IdPlanAcademico = NEW.IdPlanAcademico;
END;

-- Agregar, editar, mover o borrar registros también modifica el plan
CREATE TRIGGER trg_evidencia_insert_plan_modificacion
AFTER INSERT ON Evidencia
FOR EACH ROW
BEGIN
    UPDATE PlanAcademico
       SET FechaModificacion = CURRENT_TIMESTAMP
     WHERE IdPlanAcademico = NEW.IdPlanAcademico;
END;

CREATE TRIGGER trg_evidencia_update_plan_modificacion
AFTER UPDATE ON Evidencia
FOR EACH ROW
BEGIN
    UPDATE PlanAcademico
       SET FechaModificacion = CURRENT_TIMESTAMP
     WHERE IdPlanAcademico IN (OLD.IdPlanAcademico, NEW.IdPlanAcademico);
END;

CREATE TRIGGER trg_evidencia_delete_plan_modificacion
AFTER DELETE ON Evidencia
FOR EACH ROW
BEGIN
    UPDATE PlanAcademico
       SET FechaModificacion = CURRENT_TIMESTAMP
     WHERE IdPlanAcademico = OLD.IdPlanAcademico;
END;

-- ---------- Versión del esquema (DatabaseMigrator) ----------

CREATE TABLE Usuario (
    IdUsuario            INTEGER PRIMARY KEY CHECK (IdUsuario = 1),
    NombreCompleto       TEXT NOT NULL,
    NombreUsuario        TEXT NOT NULL,
    PasswordHash         TEXT NOT NULL,
    PasswordSalt         TEXT NOT NULL,
    PasswordIterations   INTEGER NOT NULL DEFAULT 210000,
    RecoveryCodeHash     TEXT NOT NULL,
    RecoveryCodeSalt     TEXT NOT NULL,
    FechaCreacion        TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
) STRICT;

PRAGMA user_version = 5;
