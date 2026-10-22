package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DraftWarning;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PromptDraftInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PromptDraftResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** Arma el prompt detallado del evaluador del tutor a partir del prompt del
 * docente y su rúbrica 1..N. Solo propone: no guarda ni activa nada. */
@Component
@DetailedPromptEnabled
public class PromptDraftTask implements AuthoringTask {
  /** Versión de la plantilla; viaja en el resultado. */
  public static final String GENERATOR_VERSION = "prompt-draft-v1";
  /** Plantilla de sistema. */
  private static final String SYSTEM = AuthoringPrompts.load("prompt-draft-system-v1.txt");

  /** Modelo del asistente por el AI Gateway. */
  private final EvaluatorAuthoringModelPort model;
  /** JSON de entrada, salida y resultado. */
  private final AuthoringJson json;

  /** @param modelParam modelo del asistente
   * @param mapperParam serializador JSON */
  public PromptDraftTask(EvaluatorAuthoringModelPort modelParam, ObjectMapper mapperParam) {
    this.model = modelParam;
    this.json = new AuthoringJson(mapperParam);
  }

  /** {@inheritDoc}. */
  @Override
  public AuthoringJobKind kind() {
    return AuthoringJobKind.PROMPT_DRAFT;
  }

  /** {@inheritDoc}. */
  @Override
  public String run(String input) {
    PromptDraftInput request = json.read(input, PromptDraftInput.class);
    String user = AuthoringPrompts.delimit("prompt_docente", request.teacherPrompt())
        + AuthoringPrompts.delimit("rubrica", json.write(request.dimensions()));
    var reply = model.ask(SYSTEM, user);
    JsonNode node = json.modelObject(reply.text());
    return json.write(new PromptDraftResult(
        AuthoringJson.text(node, "detailed_prompt"), warnings(node), GENERATOR_VERSION, reply.model()));
  }

  private static List<DraftWarning> warnings(JsonNode node) {
    JsonNode items = node.get("warnings");
    if (items == null || items.isNull()) {
      return List.of();
    }
    if (!items.isArray()) {
      throw new InvalidAuthoringOutputException("warnings must be an array");
    }
    List<DraftWarning> warnings = new ArrayList<>();
    for (JsonNode item : items) {
      if (!item.isObject()) {
        throw new InvalidAuthoringOutputException("each warning must be an object");
      }
      warnings.add(new DraftWarning(AuthoringJson.text(item, "type"), AuthoringJson.text(item, "message")));
    }
    return warnings;
  }
}
