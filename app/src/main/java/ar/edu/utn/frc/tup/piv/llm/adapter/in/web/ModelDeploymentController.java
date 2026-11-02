package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.model.CourseModelDeploymentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.model.ModelDeploymentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.ProviderCapabilitiesResponse;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelDeploymentService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Consulta de despliegues de modelo habilitados por curso y de adapters admin. */
@RestController
public class ModelDeploymentController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";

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
   * @return página con los modelos habilitados. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.provider-credential.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("${app.api.private-path}/courses/{courseId}/model-deployments")
  public CourseModelDeploymentPage listForCourse(
      @PathVariable UUID courseId) {
    var viewer = courseAuthorization.requireCourseManager(courseId, () -> authorization.require());
    return new CourseModelDeploymentPage(service.courseOptions(courseId, viewer.delegatedUserId()).stream()
        .map(CourseModelDeploymentResponse::from).toList());
  }

  /** Lista los adaptadores de proveedor instalados, con los modelos habilitados
   * de cada uno.
   * @return página con los adaptadores y sus modelos. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.provider.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("${app.api.private-path}/admin/model-adapters")
  public ModelAdapterPage listAdapters() {
    if (authorization.isHumanCaller()) {
      authorization.requirePermittedAccount();
    } else {
      authorization.require();
    }
    var deployments = service.listEnabledDeployments();
    return new ModelAdapterPage(
        providers.descriptors().stream()
            .map(
                provider ->
                    new ModelAdapterSummary(
                        provider.key(),
                        provider.displayName(),
                        provider.adapterVersion(),
                        ProviderCapabilitiesResponse.from(provider.capabilities()),
                        deployments.stream()
                            .filter(d -> provider.key().equals(d.provider()))
                            .map(ModelDeploymentResponse::from)
                            .toList()))
            .toList());
  }

  /** @param items modelos habilitados. */
  public record ModelDeploymentPage(List<ModelDeploymentResponse> items) { }

  /** @param items modelos que se pueden elegir en el curso, con su tipo y su key */
  public record CourseModelDeploymentPage(List<CourseModelDeploymentResponse> items) { }

  /** @param items adaptadores de proveedor instalados. */
  public record ModelAdapterPage(List<ModelAdapterSummary> items) { }

  /** @param providerKey clave del proveedor.
   * @param displayName nombre visible del proveedor.
   * @param adapterVersion versión del adaptador instalado.
   * @param capabilities capacidades soportadas por el adaptador.
   * @param deployments modelos habilitados de ese proveedor. */
  public record ModelAdapterSummary(
      @JsonProperty("provider_key") String providerKey,
      @JsonProperty("display_name") String displayName,
      @JsonProperty("adapter_version") String adapterVersion,
      ProviderCapabilitiesResponse capabilities,
      List<ModelDeploymentResponse> deployments) { }
}
