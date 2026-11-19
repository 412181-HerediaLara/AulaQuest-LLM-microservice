package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Lee y valida por esquema la respuesta de un evaluador del equipo (A o B):
 * por dimensión, nivel, puntaje y cita del turno del alumno. Sin cita, con
 * un nivel inválido o fuera de la rúbrica, toda la respuesta es inválida. */
public final class EvaluationTeamParser {
  /** Versión del formato que piden los prompts del equipo. */
  public static final String SCHEMA_VERSION = "team-1.0";
  /** Campo con la versión del formato. */
  private static final String SCHEMA_FIELD = "schemaVersion";
  /** Campo con el arreglo de dimensiones. */
  private static final String DIMENSIONS_FIELD = "dimensions";
  /** Campo con la clave de la dimensión. */
  private static final String UNIT_FIELD = "unitId";
  /** Campo con los ids de las reglas que pesaron. */
  private static final String RULES_FIELD = "rules";
  /** Campo con la frase de justificación. */
  private static final String JUSTIFICATION_FIELD = "justification";
  /** Campo con la cita. */
  private static final String CITATION_FIELD = "citation";
  /** Puntaje máximo de una dimensión. */
  private static final int MAX_SCORE = 100;
  /** Parser compartido del JSON del proveedor. */
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private EvaluationTeamParser() { }

  /** @param json respuesta del evaluador, ya sin Markdown alrededor
   * @param expectedKeys claves de las dimensiones de la rúbrica, todas obligatorias
   * @param turnCount cantidad de turnos de la transcripción: la cita tiene que
   *     apuntar a uno que exista; si es negativa no se controla el rango
   * @return la evaluación, con un veredicto por dimensión en el orden de la rúbrica
   * @throws InvalidModelResponseException si la respuesta no cumple el esquema */
  public static TeamEvaluation parse(String json, List<String> expectedKeys, int turnCount) {
    return parse(json, expectedKeys, turnCount, Map.of());
  }

  /** Igual que {@link #parse(String, List, int)}, y además lleva el puntaje de
   * cada dimensión al rango de su nivel: un puntaje que no cae en el rango del
   * nivel que el evaluador eligió es incoherente con las anclas, y se corrige
   * al borde más cercano de ese rango en vez de descartar la respuesta (que
   * costaría otra llamada). El nivel y la cita no se tocan.
   * @param json respuesta del evaluador, ya sin Markdown alrededor
   * @param expectedKeys claves de las dimensiones de la rúbrica, todas obligatorias
   * @param turnCount cantidad de turnos de la transcripción
   * @param bands rangos por nivel de cada dimensión (clave en minúscula); una
   *     dimensión sin rangos no se corrige
   * @return la evaluación, con un veredicto por dimensión en el orden de la rúbrica
   * @throws InvalidModelResponseException si la respuesta no cumple el esquema */
  public static TeamEvaluation parse(String json, List<String> expectedKeys, int turnCount,
      Map<String, ScoreBands> bands) {
    return parse(json, expectedKeys, turnCount, bands, null);
  }

  /** Igual que {@link #parse(String, List, int, Map)}, y además valida las
   * reglas que el evaluador cita por dimensión ({@code rules}) contra las de la
   * corrida: los ids que no existen se descartan (quedan en
   * {@link DimensionVerdict#discardedRules()}), no invalidan la respuesta. Las
   * reglas y la justificación son opcionales: el formato anterior, sin ellas,
   * sigue siendo válido.
   * @param json respuesta del evaluador, ya sin Markdown alrededor
   * @param expectedKeys claves de las dimensiones de la rúbrica, todas obligatorias
   * @param turnCount cantidad de turnos de la transcripción
   * @param bands rangos por nivel de cada dimensión (clave en minúscula)
   * @param ruleIds ids de las reglas de la corrida (guía base, docente, skills);
   *     nulo para no validar los ids citados
   * @return la evaluación, con un veredicto por dimensión en el orden de la rúbrica
   * @throws InvalidModelResponseException si la respuesta no cumple el esquema */
  public static TeamEvaluation parse(String json, List<String> expectedKeys, int turnCount,
      Map<String, ScoreBands> bands, Collection<String> ruleIds) {
    JsonNode root = readRoot(json);
    if (!SCHEMA_VERSION.equals(root.path(SCHEMA_FIELD).asText())) {
      throw invalid("schemaVersion debe ser \"" + SCHEMA_VERSION + "\"");
    }
    JsonNode dimensions = root.get(DIMENSIONS_FIELD);
    if (dimensions == null || !dimensions.isArray()) {
      throw invalid("Falta el arreglo \"" + DIMENSIONS_FIELD + "\"");
    }
    Set<String> allowed = new HashSet<>(expectedKeys);
    List<DimensionVerdict> verdicts = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (JsonNode entry : dimensions) {
      DimensionVerdict verdict = coherent(verdictOf(entry, allowed, turnCount, ruleIds), bands);
      if (!seen.add(verdict.dimension())) {
        throw invalid("La dimensión " + verdict.dimension() + " está repetida");
      }
      verdicts.add(verdict);
    }
    for (String key : expectedKeys) {
      if (!seen.contains(key)) {
        throw invalid("Falta la dimensión " + key);
      }
    }
    // Se devuelve en el orden de la rúbrica, no en el que contestó el modelo.
    verdicts.sort(java.util.Comparator.comparingInt(v -> expectedKeys.indexOf(v.dimension())));
    return TeamEvaluation.of(verdicts);
  }

  private static DimensionVerdict coherent(DimensionVerdict verdict, Map<String, ScoreBands> bands) {
    ScoreBands own = bands == null ? null : bands.get(verdict.dimension());
    if (own == null) {
      return verdict;
    }
    int score = own.coerce(verdict.level(), verdict.score());
    return score == verdict.score() ? verdict
        : new DimensionVerdict(verdict.dimension(), verdict.level(), score, verdict.citation(), verdict.rules(),
            verdict.discardedRules(), verdict.justification());
  }

  private static DimensionVerdict verdictOf(JsonNode entry, Set<String> allowed, int turnCount,
      Collection<String> ruleIds) {
    if (entry == null || !entry.isObject()) {
      throw invalid("Cada dimensión debe ser un objeto");
    }
    String key = entry.path(UNIT_FIELD).asText("").trim();
    if (!allowed.contains(key)) {
      throw invalid("Dimensión fuera de la rúbrica: '" + key + "'");
    }
    EvaluationLevel level = EvaluationLevel.parse(textOrNull(entry.get("level")))
        .orElseThrow(() -> invalid("La dimensión " + key + " no tiene un nivel low, medium o high"));
    JsonNode score = entry.get("score");
    if (score == null || !score.isIntegralNumber() || score.intValue() < 0 || score.intValue() > MAX_SCORE) {
      throw invalid("La dimensión " + key + " necesita un puntaje entero entre 0 y 100");
    }
    TurnCitation citation = TurnCitationReader.read(key, entry.get(CITATION_FIELD), turnCount);
    List<String> cited = citedRules(entry.get(RULES_FIELD));
    List<String> valid = new ArrayList<>();
    List<String> discarded = new ArrayList<>();
    for (String id : cited) {
      String known = ruleIds == null ? id : canonical(id, ruleIds);
      if (known == null) {
        discarded.add(id);
      } else if (!valid.contains(known)) {
        valid.add(known);
      }
    }
    return new DimensionVerdict(key, level, score.intValue(), citation, valid, discarded,
        DimensionVerdict.clip(textOrNull(entry.get(JUSTIFICATION_FIELD))));
  }

  // Los ids que dijo el modelo, sin repetir; un valor que no es un arreglo de
  // textos no cita nada (las reglas son opcionales).
  private static List<String> citedRules(JsonNode node) {
    List<String> cited = new ArrayList<>();
    if (node != null && node.isArray()) {
      for (JsonNode id : node) {
        String text = textOrNull(id);
        if (text != null && !text.isBlank() && !cited.contains(text.strip())) {
          cited.add(text.strip());
        }
      }
    }
    return cited;
  }

  // El id tal como figura en la corrida; "p1" vale como "P1". Nulo si no existe.
  private static String canonical(String id, Collection<String> ruleIds) {
    return ruleIds.stream().filter(known -> known.equalsIgnoreCase(id)).findFirst().orElse(null);
  }

  private static String textOrNull(JsonNode node) {
    return node == null || !node.isTextual() ? null : node.asText();
  }

  private static JsonNode readRoot(String json) {
    if (json == null || json.isBlank()) {
      throw invalid("La respuesta del evaluador llegó vacía");
    }
    try {
      JsonNode root = MAPPER.readTree(json);
      if (root == null || !root.isObject()) {
        throw invalid("La respuesta debe ser un objeto JSON");
      }
      return root;
    } catch (JsonProcessingException malformed) {
      throw new InvalidModelResponseException("La respuesta del evaluador no es JSON válido", malformed);
    }
  }

  private static InvalidModelResponseException invalid(String message) {
    return new InvalidModelResponseException(message);
  }
}
