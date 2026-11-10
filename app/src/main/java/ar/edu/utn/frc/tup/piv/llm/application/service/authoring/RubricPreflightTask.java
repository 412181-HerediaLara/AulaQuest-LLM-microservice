package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AuthoringModelScope;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricPreflightResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Validación previa barata del modo A: una llamada corta, con tope bajo de
 * tokens de salida, que solo dice si el pedido alcanza. No genera contenido. */
@Component
@DetailedPromptEnabled
public class RubricPreflightTask implements AuthoringTask {
  /** Plantilla de sistema. */
  private static final String SYSTEM = AuthoringPrompts.load("rubric-preflight-system-v2.txt");
  /** Largo máximo de un motivo. */
  private static final int MAX_REASON = 400;

  /** Modelo del asistente por el AI Gateway. */
  private final EvaluatorAuthoringModelPort model;
  /** JSON de entrada y salida. */
  private final AuthoringJson json;
  /** Tope de tokens de salida. */
  private final RubricAuthoringProperties properties;

  /** @param modelParam modelo del asistente
   * @param mapperParam serializador JSON
   * @param propertiesParam límites del armado */
  public RubricPreflightTask(EvaluatorAuthoringModelPort modelParam, ObjectMapper mapperParam,
      RubricAuthoringProperties propertiesParam) {
    this.model = modelParam;
    this.json = new AuthoringJson(mapperParam);
    this.properties = propertiesParam;
  }

  /** {@inheritDoc}. */
  @Override
  public AuthoringJobKind kind() {
    return AuthoringJobKind.RUBRIC_PREFLIGHT;
  }

  /** {@inheritDoc}. */
  @Override
  public String run(String input) {
    RubricAuthoringInput request = json.read(input, RubricAuthoringInput.class);
    var reply = AuthoringModelScope.with(request.deploymentId(),
        () -> model.ask(SYSTEM, RubricAuthoringData.of(request, json), properties.getPreflightMaxOutputTokens()));
    JsonNode node = json.modelObject(reply.text());
    JsonNode sufficient = node.get("sufficient");
    if (sufficient == null || !sufficient.isBoolean()) {
      throw new InvalidAuthoringOutputException("sufficient must be a boolean");
    }
    List<RubricPreflightResult.Missing> missing = sufficient.booleanValue() ? List.of()
        : missing(node.get("missing"), Set.copyOf(request.keys()));
    return json.write(new RubricPreflightResult(sufficient.booleanValue(), missing,
        RubricAuthoringData.fingerprint(request, json)));
  }

  private static List<RubricPreflightResult.Missing> missing(JsonNode items, Set<String> keys) {
    if (items == null || !items.isArray()) {
      throw new InvalidAuthoringOutputException("missing must be an array");
    }
    List<RubricPreflightResult.Missing> missing = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (JsonNode item : items) {
      String key = item.isObject() ? AuthoringJson.text(item, "dimension_key") : null;
      String reason = item.isObject() ? AuthoringJson.text(item, "reason") : null;
      if (key == null || !keys.contains(key) || !seen.add(key)) {
        throw new InvalidAuthoringOutputException("each missing item needs a known, unique dimension_key");
      }
      if (reason == null || reason.isBlank() || reason.length() > MAX_REASON) {
        throw new InvalidAuthoringOutputException("each missing item needs a short reason");
      }
      missing.add(new RubricPreflightResult.Missing(key, BundleReader.clean(reason)));
    }
    return missing;
  }
}
