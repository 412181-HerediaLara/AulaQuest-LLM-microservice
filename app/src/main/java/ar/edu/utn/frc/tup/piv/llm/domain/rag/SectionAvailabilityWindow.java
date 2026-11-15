package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Ventana de una sección de Cursos (SDD 18): fuera de ella llm no lee su material.
 * @param courseCohortId cohorte, clave de partición
 * @param sectionId sección de Cursos
 * @param availableFrom apertura inclusiva, o {@code null} sin inicio
 * @param availableUntil cierre exclusivo, o {@code null} sin cierre
 * @param changedAt instante del cambio en Cursos; ordena los eventos */
public record SectionAvailabilityWindow(
    UUID courseCohortId, UUID sectionId, Instant availableFrom, Instant availableUntil, Instant changedAt) {

  /** Exige cohorte, sección e instante del cambio, y una ventana no vacía.
   * @throws IllegalArgumentException si la apertura no es anterior al cierre */
  public SectionAvailabilityWindow {
    Objects.requireNonNull(courseCohortId, "courseCohortId es obligatorio");
    Objects.requireNonNull(sectionId, "sectionId es obligatorio");
    Objects.requireNonNull(changedAt, "changedAt es obligatorio");
    if (availableFrom != null && availableUntil != null && !availableFrom.isBefore(availableUntil)) {
      throw new IllegalArgumentException("availableFrom debe ser anterior a availableUntil");
    }
  }

  /** @param now instante de la evaluación
   * @return si la sección está disponible en ese instante */
  public boolean isOpenAt(Instant now) {
    return (availableFrom == null || !now.isBefore(availableFrom))
        && (availableUntil == null || now.isBefore(availableUntil));
  }

  /** @return si no limita nada: Cursos quitó la ventana de la sección */
  public boolean isUnbounded() {
    return availableFrom == null && availableUntil == null;
  }
}
