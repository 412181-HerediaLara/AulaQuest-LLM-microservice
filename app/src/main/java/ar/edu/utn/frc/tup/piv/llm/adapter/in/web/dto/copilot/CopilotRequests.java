package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.copilot;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Cuerpos de las operaciones del copiloto de calibración (contrato v1). */
public final class CopilotRequests {

  /** Sin instancias: solo utilidades estáticas. */
  private CopilotRequests() {
  }

  /**
   * Desafío del cuerpo de sesión, o nulo si no hay cuerpo.
   *
   * @param body cuerpo de la sesión, o nulo
   * @return el desafío, o nulo
   */
  public static UUID challengeOf(CreateSession body) {
    return body == null ? null : body.challengeId();
  }

  /**
   * Crear o reanudar una sesión (operación 1).
   *
   * @param challengeId desafío, o nulo para la sesión del curso
   */
  public record CreateSession(@JsonProperty("challenge_id") UUID challengeId) {
  }

  /**
   * Mensaje del docente (operación 4).
   *
   * @param text mensaje, de 1 a 2000 caracteres
   * @param revision revisión que vio el docente
   * @param focus ruta del elemento, o nulo
   */
  public record Turn(String text, Long revision, String focus) {
  }

  /**
   * Edición manual del borrador (operación 6).
   *
   * @param revision revisión que vio el docente
   * @param patch operaciones de la lista cerrada
   */
  public record Draft(Long revision, JsonNode patch) {
  }

  /**
   * Cambio de etapa (operación 7).
   *
   * @param stage etapa pedida
   * @param revision revisión que vio el docente
   */
  public record Stage(String stage, Long revision) {
  }

  /**
   * Pedido de casos (operación 8).
   *
   * @param revision revisión que vio el docente
   * @param cases un objetivo por caso
   */
  public record Cases(Long revision, List<CaseTargets> cases) {
  }

  /**
   * Objetivo de un caso: puntaje por dimensión.
   *
   * @param targets puntaje objetivo por clave de dimensión, de 0 a 100
   */
  public record CaseTargets(Map<String, Integer> targets) {
  }

  /**
   * Ensayo de casos (operación 9).
   *
   * @param revision revisión que vio el docente
   */
  public record Rehearse(Long revision) {
  }

  /**
   * Entrega al servicio de calibración (operación 10).
   *
   * @param revision revisión que vio el docente
   */
  public record Handoff(Long revision) {
  }
}
