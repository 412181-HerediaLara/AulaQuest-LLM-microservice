package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.time.OffsetDateTime;
import java.util.UUID;

// Una fuente propia del alumno en el cuaderno de un curso: es privada de él.
// failureCode es el motivo interno del fallo; failure() lo traduce para el alumno.
// generated: es una nota guardada desde un resumen del agente (SDD 19, F10).
public record NotebookSource(
    UUID id,
    UUID courseCohortId,
    UUID learnerId,
    NotebookSourceKind kind,
    String name,
    String sourceUrl,
    NotebookSourceState state,
    String failureCode,
    OffsetDateTime createdAt,
    boolean generated) {


  /** @return el motivo del fallo en lenguaje natural, o {@code null} si no falló */
  public NotebookFailure failure() {
    return state == NotebookSourceState.FAILED ? NotebookFailure.of(failureCode) : null;
  }
}
