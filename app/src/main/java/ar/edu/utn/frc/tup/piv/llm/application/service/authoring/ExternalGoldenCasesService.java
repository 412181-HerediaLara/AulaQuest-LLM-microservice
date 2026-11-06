package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService.ExternalTemplate;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService.ExternalValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.JsonObjectExtractor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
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

/** IA externa para casos de prueba de una rúbrica publicada: arma el texto y
 * la plantilla JSON solo de casos y valida lo que pega el docente con las
 * mismas reglas que el armado completo, sin guardar nada ni gastar IA. */
@Service
@DetailedPromptEnabled
public class ExternalGoldenCasesService {
  /** Versión del texto de instrucciones. */
  public static final String INSTRUCTIONS_VERSION = "golden-cases-external-instructions-v1";
  /** Plantilla de las instrucciones. */
  private static final String INSTRUCTIONS = AuthoringPrompts.load(INSTRUCTIONS_VERSION + ".txt");

  /** Lector JSON. */
  private final ObjectMapper mapper;
  /** Límites configurables. */
  private final RubricAuthoringProperties properties;

  /** @param mapperParam lector JSON
   * @param propertiesParam límites del armado */
  public ExternalGoldenCasesService(ObjectMapper mapperParam, RubricAuthoringProperties propertiesParam) {
    this.mapper = mapperParam;
    this.properties = propertiesParam;
  }

  /** @param keys claves de la rúbrica publicada
   * @param userPrompt user prompt aceptado
   * @param caseCount casos a pedir, de 3 a 5
   * @return instrucciones y plantilla para copiar */
  ExternalTemplate template(List<String> keys, String userPrompt, int caseCount) {
    UserPromptBuilder.requireCaseCount(caseCount);
    String text = INSTRUCTIONS.replace("{{CASOS}}", Integer.toString(caseCount))
        .replace("{{CLAVES}}", String.join(", ", keys))
        .replace("{{USER_PROMPT}}", UserPromptBuilder.accepted(userPrompt));
    return new ExternalTemplate(RubricBundle.SCHEMA_VERSION, text, skeleton(keys, caseCount));
  }

  /** @param pasted texto que devolvió la IA externa
   * @param keys claves de la rúbrica publicada
   * @return si es válido, sus errores y los casos normalizados */
  ExternalValidation validate(String pasted, List<String> keys) {
    if (pasted == null || pasted.isBlank() || pasted.length() > properties.getMaxPasteChars()) {
      return ExternalValidation.invalid(List.of(new BundleViolation("$", BundleReader.OUT_OF_RANGE,
          "Pegá entre 1 y " + properties.getMaxPasteChars() + " caracteres")));
    }
    JsonNode root;
    try {
      root = mapper.readTree(JsonObjectExtractor.extract(pasted));
    } catch (JsonProcessingException unreadable) {
      return ExternalValidation.invalid(List.of(
          new BundleViolation("$", ExternalBundleService.NOT_JSON, "No es un JSON válido")));
    }
    try {
      var cases = GoldenCasesValidator.validate(root, keys,
          new RubricBundle.Provenance(RubricAuthoringOrigin.EXTERNAL_AI, INSTRUCTIONS_VERSION, null));
      return new ExternalValidation(true, List.of(), RubricBundleJson.writeCases(cases, keys));
    } catch (InvalidRubricBundleException invalid) {
      return ExternalValidation.invalid(invalid.violations());
    }
  }

  private ObjectNode skeleton(List<String> keys, int caseCount) {
    ObjectNode root = mapper.createObjectNode();
    root.put("schema_version", RubricBundle.SCHEMA_VERSION);
    ArrayNode cases = root.putArray("golden_cases");
    for (int i = 0; i < caseCount; i++) {
      cases.add(goldenCase(ProposedGoldenCase.LEVELS.get(i % ProposedGoldenCase.LEVELS.size()), keys));
    }
    return root;
  }

  private ObjectNode goldenCase(String level, List<String> keys) {
    ObjectNode node = mapper.createObjectNode();
    node.put("level_hint", level);
    ArrayNode transcript = node.putArray("transcript");
    transcript.addObject().put("role", "STUDENT").put("content", "");
    transcript.addObject().put("role", "TUTOR").put("content", "");
    ObjectNode scores = node.putObject("reference_scores");
    ObjectNode reasons = node.putObject("score_justifications");
    keys.forEach(key -> {
      scores.putNull(key);
      reasons.put(key, "");
    });
    return node;
  }
}
