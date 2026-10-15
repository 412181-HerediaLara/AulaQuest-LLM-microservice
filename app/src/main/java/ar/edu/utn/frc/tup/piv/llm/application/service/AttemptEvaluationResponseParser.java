package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.AttemptScore;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.StructuredModelResponse;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.StructuredResponseParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Parses and maps a WP10-B EVALUATOR response to the scored explanation. */
final class AttemptEvaluationResponseParser {
  /** JSON parser configured for application input. */
  private final ObjectMapper mapper;

  AttemptEvaluationResponseParser(ObjectMapper mapperParam) {
    mapper = mapperParam;
  }

  ParsedEvaluation parse(ModelInvocationResult result, EvaluatorPrompt.Rendered rubric) {
    try {
      JsonNode root = mapper.readTree(result.text());
      var envelope = mapper.createObjectNode();
      envelope.set("schemaVersion", root.get("schemaVersion"));
      envelope.set("profileHash", root.get("profileHash"));
      envelope.set("scores", root.get("scores"));
      StructuredModelResponse structured = StructuredResponseParser.parse(
          mapper.writeValueAsString(envelope), result.profileHash(), rubric.keys());
      var explained = ExplainedEvaluatorPrompt.parse(explainedView(root, structured), rubric.keys());
      return new ParsedEvaluation(explained, AttemptScore.of(explained.scores(), rubric.weights()));
    } catch (Exception invalid) {
      throw new IllegalArgumentException(
          "la respuesta del evaluador no trae puntaje, justificación y confianza esperados: "
              + invalid.getMessage(), invalid);
    }
  }

  private JsonNode explainedView(JsonNode root, StructuredModelResponse structured) {
    var node = mapper.createObjectNode();
    structured.scores().forEach(node::put);
    JsonNode metadata = root.path("metadata");
    node.set("justification", metadata.get("justification"));
    node.set("confidence", metadata.get("confidence"));
    return node;
  }

  record ParsedEvaluation(
      ExplainedEvaluatorPrompt.ExplainedScores explained, AttemptScore score) { }
}
