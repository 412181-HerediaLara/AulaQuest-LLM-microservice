package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.PracticalGraderModelsService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PracticalGraderAllowedModels.Model;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The ADMIN lists the models the organization admits for practical grading.
 * An empty list admits any chat model. */
@RestController
@RequestMapping("${app.api.private-path}/admin/practical-grader-models")
public class PracticalGraderModelsController {
  /** Use cases of the list. */
  private final PracticalGraderModelsService service;

  /** @param serviceParam use cases of the list */
  public PracticalGraderModelsController(PracticalGraderModelsService serviceParam) {
    this.service = serviceParam;
  }

  /** @return the models admitted for practical grading; empty admits any chat model */
  @RequirePermission(value = "llm.catalog.read", legacyRoles = {ADMIN_ROLE})
  @GetMapping
  public ModelsResponse list() {
    HumanPrincipalSupport.requireUser();
    return ModelsResponse.from(service.list());
  }

  /** @param request the complete list to leave; replaces the one of the organization
   * @return the list as it stays */
  @RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @PutMapping
  public ModelsResponse replace(@RequestBody ModelsRequest request) {
    if (request == null || request.models() == null) {
      throw CatalogCodes.unprocessable("models is required.", "models", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    var actor = HumanPrincipalSupport.requireUser().delegatedUserId();
    var models = request.models().stream().map(entry -> new Model(entry.providerKey(), entry.modelId())).toList();
    return ModelsResponse.from(service.replace(models, actor));
  }

  /** @param providerKey provider protocol of the model
   * @param modelId id of the model at the provider */
  public record ModelEntry(@JsonProperty("provider_key") String providerKey,
      @JsonProperty("model_id") String modelId) { }

  /** @param models the complete list to leave */
  public record ModelsRequest(List<ModelEntry> models) { }

  /** @param models the admitted models; empty admits any chat model */
  public record ModelsResponse(List<ModelEntry> models) {
    static ModelsResponse from(List<Model> models) {
      return new ModelsResponse(models.stream().map(model -> new ModelEntry(model.providerKey(), model.modelId()))
          .toList());
    }
  }
}
