package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web;

import ar.edu.utn.frc.tup.piv.fixtures.application.exception.InvalidRequestException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Desafíos de una cohorte como los expondría Desafíos.
 * Contrato propuesto por LLM, sin confirmar; lista fija, sin base de datos.
 */
@RestController
@RequestMapping(path = "/api/challenge/course-cohorts", produces = MediaType.APPLICATION_JSON_VALUE)
public final class ChallengeCatalogController {

  /** Desafíos de laboratorio: incluyen borradores y archivados a propósito. */
  private static final List<ChallengeResponse> CHALLENGES = List.of(
      new ChallengeResponse(UUID.fromString("00000000-0000-4000-8000-000000000301"),
          "Calculadora de promedios", "PUBLISHED"),
      new ChallengeResponse(UUID.fromString("00000000-0000-4000-8000-000000000302"),
          "Validador de contraseñas", "PUBLISHED"),
      new ChallengeResponse(UUID.fromString("00000000-0000-4000-8000-000000000303"),
          "Ordenamiento de listas", "PUBLISHED"),
      new ChallengeResponse(UUID.fromString("00000000-0000-4000-8000-000000000304"),
          "Juego de adivinanza", "DRAFT"),
      new ChallengeResponse(UUID.fromString("00000000-0000-4000-8000-000000000305"),
          "Contador de palabras (versión anterior)", "ARCHIVED"));

  /**
   * @param cohortId cohorte cuyos desafíos se piden
   * @return todos los desafíos de la cohorte, sin filtrar por estado
   */
  @GetMapping("/{cohortId}/challenges")
  public List<ChallengeResponse> challengesOf(@PathVariable("cohortId") String cohortId) {
    try {
      UUID.fromString(cohortId);
    } catch (IllegalArgumentException ex) {
      throw new InvalidRequestException("id de cohorte debe ser un UUID válido", ex);
    }
    return CHALLENGES;
  }

  /**
   * @param id identificador del desafío
   * @param title título visible
   * @param status estado en Desafíos (PUBLISHED, DRAFT, ARCHIVED)
   */
  public record ChallengeResponse(UUID id, String title, String status) { }
}
