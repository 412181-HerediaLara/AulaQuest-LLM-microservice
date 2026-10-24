package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCost;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Detail;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.OutputSchemaValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.SchemaViolation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Cierra una operación despachada (o reconciliada) con la respuesta del
 * proveedor: salida cortada o inválida falla con su motivo y la salida
 * original; nada se repara ni se regenera. El gasto se liquida siempre. */
class InferenceReplyHandler {
  /** Un único bloque markdown que ocupa toda la salida, con o sin lenguaje. */
  private static final Pattern CODE_FENCE = Pattern.compile("```(?:json)?\\s*(.*?)\\s*```",
      Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
  /** Bolsa de presupuesto. */
  private final InferenceBudgetPort budget;
  /** Lector de la salida y del esquema. */
  private final ObjectMapper mapper;

  /** @param budgetParam bolsa de presupuesto
   * @param mapperParam lector JSON */
  InferenceReplyHandler(InferenceBudgetPort budgetParam, ObjectMapper mapperParam) {
    this.budget = budgetParam;
    this.mapper = mapperParam;
  }

  /** @param operation operación despachada o con resultado incierto
   * @param schema esquema de salida pedido
   * @param reply respuesta del proveedor
   * @return la operación completada o fallida */
  InferenceOperation close(InferenceOperation operation, String schema, InferenceModelPort.Reply reply) {
    var cost = InferenceCost.charged(reply.costUsd(), reply.providerReported());
    budget.settle(operation.key(), reply.costUsd());
    if (reply.truncated()) {
      return operation.failed(failure(FailureReason.OUTPUT_TRUNCATED, reply, List.of()), cost);
    }
    List<SchemaViolation> violations = violations(schema, reply.text());
    if (!violations.isEmpty()) {
      return operation.failed(failure(FailureReason.SCHEMA_INVALID, reply, violations), cost);
    }
    return operation.completed(unwrapCodeFence(reply.text()), cost, reply.run());
  }

  private List<SchemaViolation> violations(String schema, String text) {
    var output = parse(unwrapCodeFence(text));
    if (output.isEmpty()) {
      return List.of(new SchemaViolation("", "output is not valid JSON"));
    }
    try {
      return OutputSchemaValidator.validate(mapper.readTree(schema), output.get());
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("El esquema guardado es ilegible", e);
    }
  }

  private static String unwrapCodeFence(String text) {
    if (text == null) {
      return null;
    }
    var matcher = CODE_FENCE.matcher(text.strip());
    return matcher.matches() ? matcher.group(1).strip() : text;
  }

  private Optional<JsonNode> parse(String text) {
    if (text == null) {
      return Optional.empty();
    }
    try {
      return Optional.ofNullable(mapper.readTree(text)).filter(node -> !node.isMissingNode());
    } catch (JsonProcessingException e) {
      return Optional.empty();
    }
  }

  private static Detail failure(FailureReason reason, InferenceModelPort.Reply reply,
      List<SchemaViolation> violations) {
    return new Detail(null, reason, reply.text(), violations, reply.run());
  }
}
