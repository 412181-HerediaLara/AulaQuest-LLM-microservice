package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetScorePlan;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Genera la conversación de UN caso para un puntaje objetivo (C1). Lo usan el golden set asistido
 * ({@link GoldenSetProposalTask}) y la generación de casos del copiloto. La plantilla, el formato de los datos y la
 * forma de la respuesta son los mismos en los dos; lo que cambia es el modelo que se pasa (la función GENERATOR en
 * el golden set, CALIBRATION_COPILOT en el copiloto).
 *
 * <p>La referencia del caso es el objetivo (procedencia {@link ProposedGoldenCase#TARGET_SOURCE}); las notas que
 * devuelva el modelo no se leen. Este método no hace ensayo ni valida las claves: eso lo hace quien llama.
 */
public final class GoldenCaseDrafter {

  /** Plantilla de sistema del caso (versión 4). */
  public static final String SYSTEM = AuthoringPrompts.load("golden-case-system-v4.txt");

  private GoldenCaseDrafter() {
  }

  /**
   * Arma el bloque de datos del usuario, igual para todos los casos de una misma propuesta.
   *
   * @param statement enunciado del desafío, o vacío si el curso no tiene desafío
   * @param teacherPrompt instrucciones del docente, o vacío
   * @param rubricJson rúbrica serializada
   * @param keys claves de la rúbrica, en orden
   * @return el texto de datos, sin la línea OBJETIVO
   */
  public static String data(String statement, String teacherPrompt, String rubricJson, List<String> keys) {
    return AuthoringPrompts.delimit("enunciado", statement)
        + AuthoringPrompts.delimit("prompt_docente", teacherPrompt)
        + AuthoringPrompts.delimit("rubrica", rubricJson)
        + "CLAVES: " + String.join(",", keys) + "\n";
  }

  /**
   * Pide la conversación de un caso con ese objetivo y la lee.
   *
   * @param mapper serializador JSON
   * @param model modelo que escribe el caso
   * @param data bloque de datos de {@link #data}
   * @param target puntaje objetivo por clave
   * @return el caso (sin validar claves ni ensayo) y el modelo que respondió
   * @throws InvalidAuthoringOutputException si la respuesta no tiene la forma esperada
   */
  public static Drafted draft(ObjectMapper mapper, EvaluatorAuthoringModelPort model, String data,
      Map<String, Integer> target) {
    AuthoringJson json = new AuthoringJson(mapper);
    var reply = model.ask(SYSTEM, data + "OBJETIVO: " + json.write(target) + "\n");
    return new Drafted(parse(target, json.modelObject(reply.text())), reply.model());
  }

  /**
   * @param drafted caso leído, con la referencia = objetivo
   * @param modelId modelo que respondió
   */
  public record Drafted(ProposedGoldenCase drafted, String modelId) {
  }

  // La referencia es el objetivo; las notas que pudiera devolver el modelo no se leen.
  private static ProposedGoldenCase parse(Map<String, Integer> target, JsonNode node) {
    return new ProposedGoldenCase(TargetScorePlan.levelOf(target), turns(node.get("transcript")), target,
        justifications(node.get("score_justifications")), Map.of(), ProposedGoldenCase.TARGET_SOURCE);
  }

  private static List<ProposedGoldenCase.Turn> turns(JsonNode items) {
    if (items == null || !items.isArray()) {
      throw new InvalidAuthoringOutputException("transcript must be an array");
    }
    List<ProposedGoldenCase.Turn> turns = new ArrayList<>();
    for (JsonNode item : items) {
      if (!item.isObject()) {
        throw new InvalidAuthoringOutputException("each turn must be an object");
      }
      turns.add(new ProposedGoldenCase.Turn(AuthoringJson.text(item, "role"), AuthoringJson.text(item, "content")));
    }
    return turns;
  }

  private static Map<String, String> justifications(JsonNode node) {
    Map<String, String> reasons = new LinkedHashMap<>();
    for (var entry : object(node, "score_justifications").properties()) {
      reasons.put(entry.getKey(), entry.getValue().isTextual() ? entry.getValue().asText() : null);
    }
    return reasons;
  }

  private static JsonNode object(JsonNode node, String field) {
    if (node == null || !node.isObject()) {
      throw new InvalidAuthoringOutputException(field + " must be an object");
    }
    return node;
  }
}
