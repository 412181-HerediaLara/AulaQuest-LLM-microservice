package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationLevels;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Lo que una calibración con equipo deja guardado: por caso, la lectura de cada
 * miembro y cómo se resolvió; por corrida, qué miembros certificó y si el equipo
 * estaba completo. Es lo que el docente ve en la revisión por caso y lo que la
 * verificación diaria compara para suspender si cambia cualquier miembro. */
final class CalibrationTeamReport {
  /** Cantidad de niveles de la escala de evaluación. */
  private static final int LEVELS = EvaluationLevel.values().length;

  private CalibrationTeamReport() { }

  /** @param outcomes resultado del equipo por dimensión
   * @param human notas de referencia del docente por clave de dimensión
   * @param anchors puntajes de ancla por dimensión
   * @return el mismo resultado con el nivel de la referencia de cada dimensión */
  static List<TeamDimensionOutcome> withReference(List<TeamDimensionOutcome> outcomes,
      Map<String, Integer> human, Map<String, List<Integer>> anchors) {
    return outcomes.stream()
        .map(outcome -> outcome.with(outcome.dimension(),
            referenceLevel(human.get(outcome.dimension()), anchors == null ? null : anchors.get(outcome.dimension()))))
        .toList();
  }

  /** Nivel de una nota de referencia: el ancla más cercana, llevada a bajo,
   * medio o alto.
   * @param score nota de referencia del docente, o nulo
   * @param anchors puntajes de ancla de la dimensión, ascendentes
   * @return el nivel, o nulo si no hay anclas comparables */
  static EvaluationLevel referenceLevel(Integer score, List<Integer> anchors) {
    if (score == null || anchors == null || anchors.size() < 2) {
      return null;
    }
    int position = CalibrationLevels.levelOf(score, anchors);
    int mapped = anchors.size() == LEVELS ? position
        : (int) Math.round((double) position * (LEVELS - 1) / (anchors.size() - 1));
    return EvaluationLevel.values()[mapped];
  }

  /** @param json serializador
   * @param outcomes resultado del equipo por dimensión
   * @return la lectura del equipo de un caso, lista para guardar
   * @throws JsonProcessingException si no se puede serializar */
  static String evidence(ObjectMapper json, List<TeamDimensionOutcome> outcomes) throws JsonProcessingException {
    Map<String, Object> team = new LinkedHashMap<>();
    team.put("outcomes", outcomes);
    return json.writeValueAsString(team);
  }

  /** @param json serializador
   * @param stored lectura del equipo guardada, o nulo
   * @return el resultado por dimensión; vacío si no hay equipo o no se lee */
  static List<TeamDimensionOutcome> read(ObjectMapper json, String stored) {
    if (stored == null || stored.isBlank()) {
      return List.of();
    }
    try {
      var node = json.readTree(stored).path("outcomes");
      return node.isMissingNode() ? List.of()
          : json.convertValue(node, new TypeReference<>() { });
    } catch (JsonProcessingException | IllegalArgumentException unreadable) {
      return List.of();
    }
  }

  /** Resumen de la corrida que se guarda en {@code inference_policy.team}.
   * @param team B y árbitro con los que corrió la calibración
   * @param usage uso medido, de donde sale el fingerprint de cada miembro
   * @param doubtfulCases casos en que el equipo declaró duda
   * @return el resumen: si el equipo estaba completo, qué faltó y los miembros
   *     certificados (B y árbitro; A se verifica con su baseline de siempre) */
  static Map<String, Object> summary(CalibrationTeam team, CalibrationUsage usage, int doubtfulCases) {
    Map<String, Object> summary = new LinkedHashMap<>();
    summary.put("complete", team.complete());
    summary.put("missing", team.missing().stream().map(Enum::name).toList());
    summary.put("doubtfulCases", doubtfulCases);
    if (team.complete()) {
      Map<String, Object> members = new LinkedHashMap<>();
      members.put("b", member(team.evaluatorB(), usage));
      members.put("arbiter", member(team.arbiter(), usage));
      summary.put("members", members);
    }
    return summary;
  }

  private static Map<String, Object> member(CalibrationTeam.Member member, CalibrationUsage usage) {
    Map<String, Object> described = new LinkedHashMap<>();
    described.put("deploymentId", member.deploymentId().toString());
    described.put("provider", member.providerKey());
    described.put("model", member.modelId());
    described.put("modelVersion", member.modelVersion());
    described.put("providerFingerprint", usage.memberFingerprint(member.deploymentId()));
    return described;
  }
}
