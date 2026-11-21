package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.CatalogProvider;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.KnownProvider;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.ProviderDraft;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseByokCatalogService.View;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

/** Formas de cable del catálogo BYOK del curso. */
public final class CourseByokCatalogDtos {
  private CourseByokCatalogDtos() { }

  static KnownItem known(KnownProvider provider) {
    return new KnownItem(provider.id(), provider.label(), provider.baseUrl());
  }

  /** Alta de un proveedor: uno conocido o "otro" con URL propia.
   * @param knownId id de la lista fija
   * @param label nombre del proveedor propio
   * @param baseUrl URL base del proveedor propio */
  public record ProviderRequest(@JsonProperty("known_id") String knownId, String label,
      @JsonProperty("base_url") String baseUrl) {
    ProviderDraft toDraft() {
      return new ProviderDraft(knownId, label, baseUrl);
    }
  }

  /** Alta de un modelo.
   * @param provider proveedor del catálogo
   * @param modelId modelo del proveedor
   * @param acceptRetention aceptación de la retención del proveedor */
  public record ModelRequest(String provider, @JsonProperty("model_id") String modelId,
      @JsonProperty("accept_retention") boolean acceptRetention) { }

  // Proveedor del catálogo visto desde el curso: scope es ORGANIZATION o COURSE y
  // removable solo vale para los del curso.
  public record ProviderItem(UUID id, String provider, String label, @JsonProperty("base_url") String baseUrl,
      @JsonProperty("known_id") String knownId, String scope, boolean removable) {
    static ProviderItem from(CatalogProvider found) {
      boolean course = found.courseCohortId() != null;
      return new ProviderItem(found.id(), found.provider(), found.label(), found.baseUrl(), found.knownId(),
          course ? "COURSE" : "ORGANIZATION", course);
    }
  }

  /** Modelo del curso.
   * @param deploymentId despliegue
   * @param provider identificador público del proveedor
   * @param modelId modelo
   * @param retentionClass retención declarada
   * @param acceptedForAssistedLevels si el profesor la aceptó */
  public record ModelItem(@JsonProperty("deployment_id") UUID deploymentId, String provider,
      @JsonProperty("model_id") String modelId, @JsonProperty("retention_class") String retentionClass,
      @JsonProperty("accepted_for_assisted_levels") boolean acceptedForAssistedLevels) {
    static ModelItem from(ByokModel model) {
      return new ModelItem(model.deploymentId(), model.provider(), model.modelId(),
          model.policy().retentionClass().name(), model.policy().acceptedForAssistedLevels());
    }
  }

  /** Proveedor de la lista fija.
   * @param knownId id
   * @param label nombre
   * @param baseUrl URL base */
  public record KnownItem(@JsonProperty("known_id") String knownId, String label,
      @JsonProperty("base_url") String baseUrl) { }

  /** Catálogo que ve el curso.
   * @param teachersCanAdd interruptor de la organización
   * @param known lista fija
   * @param providers proveedores de la organización y del curso
   * @param models modelos del curso */
  public record CatalogResponse(@JsonProperty("teachers_can_add") boolean teachersCanAdd, List<KnownItem> known,
      List<ProviderItem> providers, List<ModelItem> models) {
    static CatalogResponse from(View view) {
      return new CatalogResponse(view.teachersCanAdd(),
          view.known().stream().map(CourseByokCatalogDtos::known).toList(),
          view.providers().stream().map(ProviderItem::from).toList(),
          view.models().stream().map(ModelItem::from).toList());
    }
  }
}
