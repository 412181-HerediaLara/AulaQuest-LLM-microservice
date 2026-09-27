package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelDeploymentService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import java.util.List;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Consulta de despliegues de modelo habilitados por curso y de adapters admin. */
@RestController
public class ModelDeploymentController {
  /** Consulta los modelos habilitados para calibración/evaluación. */
  private final ModelDeploymentService service;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** Catálogo de adaptadores de proveedor instalados en el AI Gateway. */
  private final ProviderRegistry providers;

  /** @param serviceParam servicio de modelos desplegados.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre el curso.
   * @param providersParam registro de adaptadores de proveedor instalados. */
  public ModelDeploymentController(
      ModelDeploymentService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      ProviderRegistry providersParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.providers = providersParam;
  }

  /** Lista los modelos habilitados disponibles para el curso.
   * @param courseId curso a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con los modelos habilitados. */
  @GetMapping("${app.api.private-path}/courses/{courseId}/model-deployments")
  public ModelDeploymentPage listForCourse(
      @PathVariable UUID courseId, @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    return new ModelDeploymentPage(service.listEnabledDeployments());
  }

  /** Lista los adaptadores de proveedor instalados, con los modelos habilitados
   * de cada uno.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con los adaptadores y sus modelos. */
  @GetMapping("${app.api.private-path}/admin/model-adapters")
  public ModelAdapterPage listAdapters(@RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    var deployments = service.listEnabledDeployments();
    return new ModelAdapterPage(
        providers.descriptors().stream()
            .map(
                provider ->
                    new ModelAdapterSummary(
                        provider.key(),
                        provider.displayName(),
                        provider.adapterVersion(),
                        provider.capabilities(),
                        deployments.stream()
                            .filter(d -> provider.key().equals(d.provider()))
                            .toList()))
            .toList());
  }

  /** @param items modelos habilitados. */
  public record ModelDeploymentPage(List<ModelDeploymentSummary> items) { }

  /** @param items adaptadores de proveedor instalados. */
  public record ModelAdapterPage(List<ModelAdapterSummary> items) { }

  /** @param providerKey clave del proveedor.
   * @param displayName nombre visible del proveedor.
   * @param adapterVersion versión del adaptador instalado.
   * @param capabilities capacidades soportadas por el adaptador.
   * @param deployments modelos habilitados de ese proveedor. */
  public record ModelAdapterSummary(
      String providerKey,
      String displayName,
      String adapterVersion,
      ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities capabilities,
      List<ModelDeploymentSummary> deployments) { }
}
