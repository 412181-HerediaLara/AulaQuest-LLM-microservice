package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

// Total fijado por el ADMIN para un curso; la version mas alta es la vigente.
/** @param id identificador de la fila
 * @param courseCohortId curso-cohorte
 * @param version numero de version, desde 1
 * @param totalUsd total del curso, con 4 decimales
 * @param createdBy administrador que lo fijo
 * @param createdAt instante en UTC; lo fija la base al guardar */
public record CourseBudgetEntry(
    UUID id,
    UUID courseCohortId,
    int version,
    BigDecimal totalUsd,
    UUID createdBy,
    Instant createdAt) { }
