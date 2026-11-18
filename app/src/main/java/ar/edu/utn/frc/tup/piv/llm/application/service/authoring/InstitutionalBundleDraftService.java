package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PlatformGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin: un bundle (v1 o v2) crea la plantilla institucional y el Golden
 * Set de plataforma, ambos en borrador, sin calibración ni corrida.
 * Publicarlos y calibrarlos queda para las rutas de plantillas y golden set.
 */
@Service
public class InstitutionalBundleDraftService {
  /** Plantillas institucionales. */
  private final InstitutionalRubricPort rubrics;
  /** Golden sets de plataforma. */
  private final PlatformGoldenSetService goldenSets;

  /**
   * @param rubricsParam plantillas institucionales
   * @param goldenSetsParam golden sets de plataforma
   */
  public InstitutionalBundleDraftService(InstitutionalRubricPort rubricsParam, PlatformGoldenSetService goldenSetsParam) {
    this.rubrics = rubricsParam;
    this.goldenSets = goldenSetsParam;
  }

  /**
   * Valida sin guardar nada.
   *
   * @param bundle bundle en JSON, v1 o v2
   * @return errores y avisos con su ruta
   */
  public BundleValidation validate(JsonNode bundle) {
    BundleValidation base = RubricBundleValidator.validateAny(bundle);
    if (base.valid() && base.v2() != null && base.v2().inheritsRubric()) {
      // Heredar la rúbrica del curso no tiene sentido para una plantilla institucional.
      var errors = new java.util.ArrayList<>(base.errors());
      errors.add(new BundleViolation("/dimensions",
          BundleReader.REQUIRED, "Una plantilla institucional necesita sus dimensiones"));
      return new BundleValidation(errors, base.warnings(), null, null);
    }
    return base;
  }

  /**
   * Crea plantilla y golden set en borrador, en una transacción.
   * Un bundle inválido no crea nada.
   *
   * @param bundle bundle en JSON, v1 o v2
   * @param actor admin, con su traza
   * @return ids creados y avisos
   */
  @Transactional
  public Created create(JsonNode bundle, CallerIdentity actor) {
    BundleValidation validation = validate(bundle);
    if (!validation.valid()) {
      throw new InvalidRubricBundleException(InvalidRubricBundleException.INVALID, validation.errors());
    }
    RubricBundle rubric = CalibrationBundleDraftService.rubricBundle(validation);
    String name = CalibrationBundleDraftService.name(validation);
    if (rubrics.nameTaken(name)) {
      throw new CodedException(CatalogCodes.LLM_RUBRIC_NAME_TAKEN,
          "Ya hay una plantilla institucional con ese nombre", Map.<String, Object>of("name", name));
    }
    String prompt = validation.v2() == null ? null : validation.v2().teacherPrompt();
    var template = rubrics.createDraft(new InstitutionalRubricPort.Content(name, prompt,
        BundleResources.pack(name, rubric).dimensions(), null), actor.delegatedUserId());
    var goldenSet = goldenSets.createPreparedDraft(name, template.id(), rubric.keys(), actor);
    for (var item : CalibrationBundleDraftService.cases(validation, rubric.keys())) {
      goldenSets.addPreparedCase(goldenSet.id(), rubric.keys(), item, actor);
    }
    return new Created(template.id(), goldenSet.id(), validation.warnings());
  }

  /**
   * Lo creado por el pedido.
   *
   * @param rubricTemplateId plantilla institucional en borrador
   * @param goldenSetId golden set de plataforma en borrador
   * @param warnings avisos del bundle
   */
  public record Created(UUID rubricTemplateId, UUID goldenSetId, List<BundleViolation> warnings) { }
}
