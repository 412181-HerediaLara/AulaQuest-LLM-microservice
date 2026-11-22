package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotLevel;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.TreeMap;

/**
 * Arma lo que sale del borrador hacia el generador (la rúbrica) y el caso del
 * bundle v2 que vuelve a él.
 */
final class CopilotCaseDraftBuilder {

  /** Serializador JSON. */
  private final ObjectMapper mapper;

  CopilotCaseDraftBuilder(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
  }

  // Rúbrica del borrador para el generador: los niveles van sin nota, porque
  // escribe conversaciones de cada nivel, no puntajes.
  String rubricJson(JsonNode bundle) {
    ArrayNode out = mapper.createArrayNode();
    for (JsonNode dimension : bundle.path("dimensions")) {
      ObjectNode item = out.addObject();
      item.put("key", dimension.path("key").asText());
      item.put("name", dimension.path("name").asText());
      item.put("weight", dimension.path("weight").asDouble());
      item.put("description", dimension.path("description").asText());
      ObjectNode levels = item.putObject("levels");
      for (CopilotLevel level : CopilotLevel.values()) {
        JsonNode node = dimension.path("levels").path(level.jsonKey());
        levels.putObject(level.jsonKey())
            .put("behavior", node.path("behavior").asText())
            .put("example", node.path("example").asText());
      }
    }
    return out.toString();
  }

  // Caso del bundle v2, con la referencia = objetivo y procedencia TARGET. Sin
  // soluciones ni notas del modelo.
  JsonNode goldenJson(ProposedGoldenCase golden, String challengeStatement) {
    ObjectNode out = mapper.createObjectNode();
    out.put("level_hint", golden.targetLevel());
    ArrayNode transcript = out.putArray("transcript");
    for (ProposedGoldenCase.Turn turn : golden.transcript()) {
      transcript.addObject().put("role", turn.role()).put("content", turn.content());
    }
    ObjectNode scores = out.putObject("reference_scores");
    new TreeMap<>(golden.referenceScores()).forEach(scores::put);
    ObjectNode justifications = out.putObject("score_justifications");
    new TreeMap<>(golden.scoreJustifications()).forEach(justifications::put);
    ObjectNode source = out.putObject("score_source");
    for (String key : golden.referenceScores().keySet()) {
      source.put(key, ProposedGoldenCase.TARGET_SOURCE);
    }
    if (challengeStatement != null) {
      out.put("challenge_context", challengeStatement);
    }
    return out;
  }
}
