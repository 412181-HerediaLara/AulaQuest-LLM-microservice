package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.List;
import java.util.UUID;

/** Boundary de Desafíos: lista los desafíos de una cohorte.
 * LLM solo los muestra al docente; no decide elegibilidad con esta lista. */
public interface ChallengeListPort {
  /** Pide a Desafíos todos los desafíos de la cohorte, sin filtrar por estado.
   * @param courseCohortId cohorte cuyos desafíos se listan
   * @param caller identidad del llamador, para propagar trazabilidad
   * @return desafíos de la cohorte */
  List<ChallengeSummary> challengesOf(UUID courseCohortId, CallerIdentity caller);

  /** @param id identificador del desafío
   * @param title título visible
   * @param status estado en Desafíos (p. ej. PUBLISHED, DRAFT, ARCHIVED) */
  record ChallengeSummary(UUID id, String title, String status) { }
}
