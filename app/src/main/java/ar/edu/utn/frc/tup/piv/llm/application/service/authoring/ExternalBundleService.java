package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.JsonObjectExtractor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.springframework.stereotype.Service;

/** Modo C: arma el texto y la plantilla JSON reducida para la IA externa del
 * docente y valida lo que pega, sin guardar nada ni gastar IA nuestra. */
@Service
@DetailedPromptEnabled
public class ExternalBundleService {
  /** Versión del texto de instrucciones. */
  public static final String INSTRUCTIONS_VERSION = "external-instructions-v1";
  /** Plantilla de las instrucciones. */
  private static final String INSTRUCTIONS = AuthoringPrompts.load(INSTRUCTIONS_VERSION + ".txt");
  /** Error de forma del texto pegado. */
  static final String NOT_JSON = "NOT_JSON";

  /** Lector JSON. */
  private final ObjectMapper mapper;
  /** Límites configurables. */
  private final RubricAuthoringProperties properties;

  /** @param mapperParam lector JSON
   * @param propertiesParam límites del armado */
  public ExternalBundleService(ObjectMapper mapperParam, RubricAuthoringProperties propertiesParam) {
    this.mapper = mapperParam;
    this.properties = propertiesParam;
  }

  /** @param dimensions dimensiones ya validadas
   * @param userPrompt user prompt aceptado
   * @param caseCount casos a pedir, de 3 a 5
   * @return instrucciones y plantilla para copiar */
  public ExternalTemplate template(List<DimensionDraft> dimensions, String userPrompt, int caseCount) {
    UserPromptBuilder.requireCaseCount(caseCount);
    String keys = String.join(", ", dimensions.stream().map(DimensionDraft::key).toList());
    String text = INSTRUCTIONS.replace("{{CASOS}}", Integer.toString(caseCount)).replace("{{CLAVES}}", keys)
        .replace("{{USER_PROMPT}}", UserPromptBuilder.accepted(userPrompt));
    return new ExternalTemplate(RubricBundle.SCHEMA_VERSION, text, skeleton(dimensions, caseCount));
  }

  /** @param pasted texto que devolvió la IA externa
   * @param dimensions dimensiones del pedido, ya validadas
   * @return si es válido, sus errores y el bundle normalizado */
  public ExternalValidation validate(String pasted, List<DimensionDraft> dimensions) {
    if (pasted == null || pasted.isBlank() || pasted.length() > properties.getMaxPasteChars()) {
      return ExternalValidation.invalid(List.of(new BundleViolation("$", BundleReader.OUT_OF_RANGE,
          "Pegá entre 1 y " + properties.getMaxPasteChars() + " caracteres")));
    }
    JsonNode root;
    try {
      root = mapper.readTree(JsonObjectExtractor.extract(pasted));
    } catch (JsonProcessingException unreadable) {
      return ExternalValidation.invalid(List.of(new BundleViolation("$", NOT_JSON, "No es un JSON válido")));
    }
    try {
      RubricBundle bundle = RubricBundleValidator.validateAgainst(root, dimensions,
          new RubricBundle.Provenance(RubricAuthoringOrigin.EXTERNAL_AI, INSTRUCTIONS_VERSION, null));
      return new ExternalValidation(true, List.of(), RubricBundleJson.write(bundle));
    } catch (InvalidRubricBundleException invalid) {
      return ExternalValidation.invalid(invalid.violations());
    }
  }

  private ObjectNode skeleton(List<DimensionDraft> dimensions, int caseCount) {
    ObjectNode root = mapper.createObjectNode();
    root.put("schema_version", RubricBundle.SCHEMA_VERSION);
    ArrayNode dims = root.putArray("dimensions");
    dimensions.forEach(d -> dims.add(dimension(d)));
    ArrayNode cases = root.putArray("golden_cases");
    for (int i = 0; i < caseCount; i++) {
      cases.add(goldenCase(ProposedGoldenCase.LEVELS.get(i % ProposedGoldenCase.LEVELS.size()), dimensions));
    }
    return root;
  }

  private ObjectNode dimension(DimensionDraft draft) {
    ObjectNode node = mapper.createObjectNode();
    node.put("key", draft.key()).put("name", draft.name()).put("weight", draft.weight())
        .put("description", draft.description());
    ObjectNode levels = node.putObject("levels");
    List.of("low", "medium", "high").forEach(level -> levels.putObject(level).put("behavior", "")
        .put("example", "").putNull("reference_score"));
    return node;
  }

  private ObjectNode goldenCase(String level, List<DimensionDraft> dimensions) {
    ObjectNode node = mapper.createObjectNode();
    node.put("level_hint", level);
    ArrayNode transcript = node.putArray("transcript");
    transcript.addObject().put("role", "STUDENT").put("content", "");
    transcript.addObject().put("role", "TUTOR").put("content", "");
    ObjectNode scores = node.putObject("reference_scores");
    ObjectNode reasons = node.putObject("score_justifications");
    dimensions.forEach(d -> {
      scores.putNull(d.key());
      reasons.put(d.key(), "");
    });
    return node;
  }

  /** @param schemaVersion versión del esquema
   * @param instructionsText texto para la IA externa, en español
   * @param jsonTemplate plantilla reducida a completar */
  public record ExternalTemplate(int schemaVersion, String instructionsText, JsonNode jsonTemplate) { }

  /** @param valid si el JSON cumple todas las reglas
   * @param errors errores con su ruta
   * @param bundle bundle normalizado, o {@code null} si no es válido */
  public record ExternalValidation(boolean valid, List<BundleViolation> errors, JsonNode bundle) {

    static ExternalValidation invalid(List<BundleViolation> errors) {
      return new ExternalValidation(false, errors, null);
    }
  }
}
