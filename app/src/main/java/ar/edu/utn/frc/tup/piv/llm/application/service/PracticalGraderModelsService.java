package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PracticalGraderAllowedModels;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PracticalGraderAllowedModels.Model;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** The admin of an organization lists the models admitted for practical
 * grading. An empty list admits any chat model; with a list, a teacher key
 * activation outside it cannot be activated and, if it was already there, is
 * not used (the organization grades instead). */
@Service
public class PracticalGraderModelsService {
  /** Field of the list in validation errors. */
  private static final String MODELS_FIELD = "models";

  /** Stored lists. */
  private final PracticalGraderAllowedModels allowed;
  /** Organization of the request. */
  private final OrganizationScopeContext organizations;
  /** Service clock. */
  private final Clock clock;

  /** @param allowedParam stored lists
   * @param organizationsParam organization of the request
   * @param clockParam service clock */
  public PracticalGraderModelsService(PracticalGraderAllowedModels allowedParam,
      OrganizationScopeContext organizationsParam, Clock clockParam) {
    this.allowed = allowedParam;
    this.organizations = organizationsParam;
    this.clock = clockParam;
  }

  /** @return the list of the organization of the request; empty admits any chat model */
  public List<Model> list() {
    return allowed.list(organizations.requireOrganizationId());
  }

  /** Replaces the whole list of the organization of the request.
   * @param models the models to leave; an empty list admits any chat model
   * @param actor admin who changes the list
   * @return the list as it stays */
  public List<Model> replace(List<Model> models, UUID actor) {
    UUID organization = organizations.requireOrganizationId();
    Set<Model> seen = new HashSet<>();
    for (Model model : models) {
      if (blank(model.providerKey()) || blank(model.modelId())) {
        throw CatalogCodes.unprocessable("Each model needs provider_key and model_id.", MODELS_FIELD,
            CatalogCodes.VALIDATION_REQUIRED, Map.of());
      }
      if (!seen.add(Model.of(model.providerKey(), model.modelId()))) {
        throw CatalogCodes.unprocessable("A model can be listed only once.", MODELS_FIELD,
            CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
      }
    }
    List<Model> trimmed = models.stream()
        .map(model -> new Model(model.providerKey().trim(), model.modelId().trim())).toList();
    allowed.replace(organization, trimmed, actor, clock.instant());
    return allowed.list(organization);
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }
}
