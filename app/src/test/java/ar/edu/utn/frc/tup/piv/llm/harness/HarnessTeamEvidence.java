package ar.edu.utn.frc.tup.piv.llm.harness;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;

/**
 * Lo que el equipo de evaluación decidió en cada caso de una calibración, leído de la evidencia que el servicio
 * guarda en {@code calibration_case_results.output_artifact.team}. Es el contenido de los {@code cases-*.json}
 * del arnés y la base de las cifras del reporte (acuerdo, árbitro, duda).
 */
final class HarnessTeamEvidence {

  private static final ObjectMapper JSON = new ObjectMapper();

  private HarnessTeamEvidence() { }

  /** Cómo quedó un caso: la peor de las resoluciones de sus dimensiones. */
  enum CaseStatus {
    /** A y B coincidieron de nivel en todas las dimensiones. */
    AGREEMENT,
    /** Hubo desacuerdo y el árbitro lo resolvió citando una regla (CHOSEN) en todas las dimensiones en que difirieron. */
    CHOSEN,
    /** Alguna dimensión quedó en duda (DOUBT): el caso se retiene. */
    DOUBT,
    /** El equipo estaba incompleto o el caso no trae evidencia: se leyó solo con A. */
    SOLO_A
  }

  /**
   * Lectura de un evaluador en una dimensión.
   *
   * @param level nivel elegido
   * @param score puntaje de 0 a 100
   * @param turn turno del alumno que cita
   * @param rules ids de las reglas que citó (vacía en el formato anterior)
   * @param justification frase de justificación (vacía si no la dio)
   */
  record Reading(String level, int score, int turn, List<String> rules, String justification) {
    /** Sin reglas ni justificación.
     * @param level nivel elegido
     * @param score puntaje de 0 a 100
     * @param turn turno del alumno que cita */
    Reading(String level, int score, int turn) {
      this(level, score, turn, List.of(), "");
    }
  }

  /**
   * Decisión del árbitro en una dimensión con desacuerdo.
   *
   * @param decision CHOSEN o DOUBT
   * @param side lado elegido (A o B), solo con CHOSEN
   * @param rule regla citada, solo con CHOSEN
   * @param reason motivo, solo con DOUBT
   */
  record Arbiter(String decision, String side, String rule, String reason) { }

  /**
   * Resultado del equipo en una dimensión.
   *
   * @param dimension clave de la dimensión
   * @param resolution AGREED, ARBITER_A, ARBITER_B, DOUBT o SOLO_A
   * @param level nivel final, nulo si quedó en duda
   * @param score puntaje final, nulo si quedó en duda
   * @param a lectura de A
   * @param b lectura de B, nula sin equipo
   * @param arbiter decisión del árbitro, nula si A y B coincidieron
   * @param referenceLevel nivel de la nota del docente, nulo sin anclas comparables
   */
  record Dimension(String dimension, String resolution, String level, Integer score, Reading a, Reading b,
      Arbiter arbiter, String referenceLevel) { }

  /**
   * Decisión del equipo en un caso.
   *
   * @param caseOrder posición del caso en el set, desde 1
   * @param status cómo quedó el caso
   * @param dimensions resultado por dimensión; vacío sin evidencia
   */
  record CaseDecision(int caseOrder, CaseStatus status, List<Dimension> dimensions) { }

  /**
   * Lee la evidencia de un caso.
   *
   * @param caseOrder posición del caso en el set, desde 1
   * @param teamJson contenido de {@code output_artifact.team}, o nulo si el caso no lo trae
   * @return la decisión del equipo; {@link CaseStatus#SOLO_A} si no hay evidencia legible
   */
  static CaseDecision parse(int caseOrder, String teamJson) {
    if (teamJson == null || teamJson.isBlank()) {
      return new CaseDecision(caseOrder, CaseStatus.SOLO_A, List.of());
    }
    try {
      JsonNode outcomes = JSON.readTree(teamJson).path("outcomes");
      List<Dimension> dimensions = new ArrayList<>();
      for (JsonNode outcome : outcomes) {
        dimensions.add(new Dimension(outcome.path("dimension").asText(), outcome.path("resolution").asText(),
            text(outcome.path("level")), outcome.hasNonNull("score") ? outcome.get("score").asInt() : null,
            reading(outcome.path("a")), reading(outcome.path("b")), arbiter(outcome.path("arbiter")),
            text(outcome.path("referenceLevel"))));
      }
      return new CaseDecision(caseOrder, statusOf(dimensions), List.copyOf(dimensions));
    } catch (JsonProcessingException unreadable) {
      return new CaseDecision(caseOrder, CaseStatus.SOLO_A, List.of());
    }
  }

  /**
   * @param dimensions resultado por dimensión de un caso
   * @return el estado del caso: duda si alguna dimensión lo está; si no, árbitro si alguna se resolvió por él;
   *     si no, solo A si el equipo no leyó; si no, acuerdo
   */
  static CaseStatus statusOf(List<Dimension> dimensions) {
    if (dimensions.isEmpty()) {
      return CaseStatus.SOLO_A;
    }
    if (dimensions.stream().anyMatch(d -> "DOUBT".equals(d.resolution()))) {
      return CaseStatus.DOUBT;
    }
    if (dimensions.stream().anyMatch(d -> d.resolution().startsWith("ARBITER"))) {
      return CaseStatus.CHOSEN;
    }
    if (dimensions.stream().anyMatch(d -> "SOLO_A".equals(d.resolution()))) {
      return CaseStatus.SOLO_A;
    }
    return CaseStatus.AGREEMENT;
  }

  private static Reading reading(JsonNode node) {
    if (!node.isObject()) {
      return null;
    }
    List<String> rules = new ArrayList<>();
    node.path("rules").forEach(rule -> rules.add(rule.asText()));
    return new Reading(text(node.path("level")), node.path("score").asInt(), node.path("turn").asInt(), rules,
        node.path("justification").asText(""));
  }

  private static Arbiter arbiter(JsonNode node) {
    return node.isObject() ? new Arbiter(node.path("decision").asText(), text(node.path("side")),
        text(node.path("rule")), text(node.path("reason"))) : null;
  }

  private static String text(JsonNode node) {
    return node.isMissingNode() || node.isNull() ? null : node.asText();
  }
}
