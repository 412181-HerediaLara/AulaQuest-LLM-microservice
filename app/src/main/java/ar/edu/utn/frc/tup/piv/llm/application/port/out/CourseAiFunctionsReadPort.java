package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Lecturas del panel de funciones de IA del curso (solo lectura). */
public interface CourseAiFunctionsReadPort {
  /** @param course curso
   * @param owner docente que mira
   * @return sus activaciones habilitadas en el curso, por uso, con tope por
   *     alumno y términos; las de otros docentes no aparecen */
  Map<PersonalKeyUse, Terms> termsOf(UUID course, UUID owner);

  /** @param course curso
   * @return el modelo con el que está vectorizado el índice RAG del curso (el
   *     de la mayoría de sus fragmentos), o vacío si no hay fragmentos */
  Optional<String> ragIndexModel(UUID course);

  /** @param studentCapUsd tope por alumno, o {@code null}
   * @param studentCapPeriod período del tope, o {@code null}
   * @param termsVersion versión de términos aceptada, o {@code null}
   * @param acceptedAt cuándo se aceptaron, o {@code null} */
  record Terms(BigDecimal studentCapUsd, String studentCapPeriod, String termsVersion, Instant acceptedAt) { }
}
