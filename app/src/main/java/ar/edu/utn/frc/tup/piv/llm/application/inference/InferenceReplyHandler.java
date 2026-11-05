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
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Cierra una operación despachada (o reconciliada) con la respuesta del
 * proveedor: salida cortada o inválida falla con su motivo y la salida
 * original. Solo se quita la envoltura de un único bloque markdown con JSON
 * válido o una clave $schema copiada cuando solo sin ella cumple el esquema.
 * El gasto se liquida siempre. */
class InferenceReplyHandler {
  /** Bloque markdown que ocupa toda la salida, con o sin lenguaje; que sea uno
   * solo lo asegura la lectura estricta de su contenido. */
  private static final Pattern CODE_FENCE = Pattern.compile("```(?:json)?\\s*(.*?)\\s*```",
      Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
  /** Clave de metadatos de JSON Schema que los modelos copian a la salida. */
  private static final String META_SCHEMA = "$schema";
  /** Violación de una salida que no es JSON. */
  private static final List<SchemaViolation> NOT_JSON =
      List.of(new SchemaViolation("", "output is not valid JSON"));
  /** Bolsa de presupuesto. */
  private final InferenceBudgetPort budget;
  /** Lector de la salida y del esquema. */
  private final ObjectMapper mapper;
  /** Lector del bloque: falla si queda algo después del JSON. */
  private final ObjectReader fencedReader;

  /** @param budgetParam bolsa de presupuesto
   * @param mapperParam lector JSON */
  InferenceReplyHandler(InferenceBudgetPort budgetParam, ObjectMapper mapperParam) {
    this.budget = budgetParam;
    this.mapper = mapperParam;
    this.fencedReader = mapperParam.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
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
    var fenced = fencedContent(reply.text());
    Optional<JsonNode> parsed = fenced.map(content -> parse(fencedReader, content))
        .orElseGet(() -> parse(mapper.reader(), reply.text()));
    List<SchemaViolation> violations = parsed.map(node -> violations(schema, node)).orElse(NOT_JSON);
    if (!violations.isEmpty() && parsed.isPresent() && parsed.get().isObject()
        && parsed.get().has(META_SCHEMA)) {
      ObjectNode clean = parsed.get().deepCopy();
      clean.remove(META_SCHEMA);
      if (violations(schema, clean).isEmpty()) {
        return operation.completed(clean.toString(), cost, reply.run());
      }
    }
    if (!violations.isEmpty()) {
      return operation.failed(failure(FailureReason.SCHEMA_INVALID, reply, violations), cost);
    }
    return operation.completed(fenced.orElse(reply.text()), cost, reply.run());
  }

  private List<SchemaViolation> violations(String schema, JsonNode output) {
    try {
      return OutputSchemaValidator.validate(mapper.readTree(schema), output);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("El esquema guardado es ilegible", e);
    }
  }

  private static Optional<String> fencedContent(String text) {
    if (text == null) {
      return Optional.empty();
    }
    var matcher = CODE_FENCE.matcher(text.strip());
    return matcher.matches() ? Optional.of(matcher.group(1).strip()) : Optional.empty();
  }

  private static Optional<JsonNode> parse(ObjectReader reader, String text) {
    if (text == null) {
      return Optional.empty();
    }
    try {
      return Optional.ofNullable(reader.readTree(text)).filter(node -> !node.isMissingNode());
    } catch (JsonProcessingException e) {
      return Optional.empty();
    }
  }

  private static Detail failure(FailureReason reason, InferenceModelPort.Reply reply,
      List<SchemaViolation> violations) {
    return new Detail(null, reason, reply.text(), violations, reply.run());
  }
}
