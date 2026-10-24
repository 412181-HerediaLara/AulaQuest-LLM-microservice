package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyActivationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** "Tu key en este curso" (decisión del 2026-10-21, ampliada el 2026-10-24).
 * El docente activa una de sus keys personales para el generador de teóricos
 * (solo lo que genera él) o para una función del curso: el tutor, su
 * clasificador, el agente, el generador y el corrector de prácticos y el
 * corrector de abiertas. Lo demás sale siempre con la key del sistema. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/personal-keys")
public class PersonalKeyController {
  /** Mensaje fijo de "Probar". */
  private static final String PROBE_PROMPT = "Respondé únicamente: conexión operativa.";
  /** Espera máxima de "Probar". */
  private static final int PROBE_TIMEOUT_SECONDS = 20;
  /** Tope de salida de "Probar". */
  private static final int PROBE_MAX_OUTPUT_TOKENS = 32;

  /** Activaciones por curso. */
  private final PersonalKeyActivationService service;

  /** Keys de los docentes, para "Probar". */
  private final ProviderCredentialPort credentials;

  /** Inferencia real con la key, para "Probar". */
  private final ProviderInvocationGateway gateway;

  /** Autorización base para servicios. */
  private final GoldenSetAuthorization authorization;

  /** Docente activo del curso. */
  private final CourseAuthorization courses;

  /** @param serviceParam activaciones por curso
   * @param authorizationParam autorización base
   * @param coursesParam autorización de docente del curso
   * @param credentialsParam keys de los docentes
   * @param gatewayParam inferencia real con la key */
  public PersonalKeyController(PersonalKeyActivationService serviceParam, GoldenSetAuthorization authorizationParam,
      CourseAuthorization coursesParam, ProviderCredentialPort credentialsParam,
      ProviderInvocationGateway gatewayParam) {
    this.credentials = credentialsParam;
    this.gateway = gatewayParam;
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /** @param courseId curso
   * @return mi generador y los demás usos del curso */
  @GetMapping
  public Page list(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanTeacherAccount();
    var viewer = courses.requireCourseManager(courseId, authorization::require);
    return new Page(service.view(courseId, viewer.delegatedUserId()).stream().map(PersonalKeyController::view).toList());
  }

  /** @param courseId curso
   * @param function uno de los valores de {@link PersonalKeyUse#wire()}
   * @param request modelo de una de mis keys personales
   * @return la activación como queda */
  @PutMapping("/{function}")
  public Item activate(@PathVariable UUID courseId, @PathVariable String function,
      @Valid @RequestBody ActivationRequest request) {
    var use = use(function);
    var actor = GatewayUserSupport.requireHumanTeacherAccount();
    requireCanChange(courseId, use);
    return view(service.activate(courseId, use, request.modelDeploymentId(), actor.delegatedUserId()));
  }

  /** "Probar": una inferencia real con mi key, que la reabre si estaba suspendida.
   * @param courseId curso
   * @param function uso de mi key personal
   * @return la activación como queda; 4xx/5xx del proveedor si la prueba falla */
  @PostMapping("/{function}/probe")
  public Item probe(@PathVariable UUID courseId, @PathVariable String function) {
    var use = use(function);
    var actor = GatewayUserSupport.requireHumanTeacherAccount();
    requireCanChange(courseId, use);
    var target = service.probeTarget(courseId, use, actor.delegatedUserId());
    var credential = credentials.get(target.credentialId()).filter(value -> "ACTIVE".equals(value.status().state()))
        .orElseThrow(() -> LlmErrorCode.LLM_CREDENTIAL_NOT_ACTIVE.exception("La key no está activa",
            Map.of("credentialId", target.credentialId())));
    var material = gateway.material(credential);
    try {
      gateway.administrativeProbe(credential, new ProviderInvocation(target.modelId(), PROBE_PROMPT,
          new InferenceSettings("personal-key-probe", null, null, null, null, false, PROBE_MAX_OUTPUT_TOKENS),
          Duration.ofSeconds(PROBE_TIMEOUT_SECONDS)), actor);
    } catch (RuntimeException failure) {
      throw ProviderInvocationGateway.redacted(failure, material);
    }
    return view(service.entryOf(courseId, use, actor.delegatedUserId()));
  }

  /** @param courseId curso
   * @param function {@code generator} (la mía) o cualquier otro uso (el del
   *     curso, sea de quien sea) */
  @DeleteMapping("/{function}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deactivate(@PathVariable UUID courseId, @PathVariable String function) {
    var use = use(function);
    GatewayUserSupport.requireHumanTeacherAccount();
    var actor = requireCanChange(courseId, use);
    service.deactivate(courseId, use, actor);
  }

  // Un valor que no es un uso se rechaza con la lista de los que sí lo son.
  static PersonalKeyUse use(String function) {
    try {
      return PersonalKeyUse.parse(function);
    } catch (IllegalArgumentException unknown) {
      throw CatalogCodes.unprocessable(unknown.getMessage(), "function", CatalogCodes.VALIDATION_INVALID_VALUE,
          Map.of("allowed", Arrays.stream(PersonalKeyUse.values()).map(PersonalKeyUse::wire).toList()), unknown);
    }
  }

  // El generador es de cada docente que genera; los demás usos son del curso
  // (uno por curso), así que cambiarlos exige escritura en el curso.
  private UUID requireCanChange(UUID courseId, PersonalKeyUse use) {
    if (use.sharedByCourse()) {
      return courses.requireCourseEditor(courseId, authorization::require).delegatedUserId();
    }
    var actor = courses.requireCourseManager(courseId, authorization::require);
    courses.requireGenerationTeacher(courseId, actor);
    return actor.delegatedUserId();
  }

  private static Item view(PersonalKeyActivationService.Entry entry) {
    var model = entry.model() == null ? null : new ItemModel(entry.model().deploymentId(), entry.model().modelId(),
        entry.model().credentialId(), entry.model().credentialName());
    var suspension = entry.suspension();
    return new Item(entry.use().wire(), entry.owner(), entry.mine(), entry.status(), model, entry.lastFailureAt(),
        entry.updatedAt(), suspension == null ? null : suspension.reason(),
        suspension == null ? null : suspension.since(), suspension == null ? null : suspension.until());
  }

  /** @param modelDeploymentId modelo de una de mis keys personales */
  public record ActivationRequest(@NotNull @JsonProperty("model_deployment_id") UUID modelDeploymentId) { }

  /** @param items activaciones visibles para quien mira */
  public record Page(List<Item> items) { }

  // Una activación: el uso (generator, tutor, moderator...), quién la activó, si
  // es de quien mira, ACTIVE o UNAVAILABLE, y solo para su dueño el modelo y la
  // última falla.
  public record Item(String function, @JsonProperty("owner_user_id") UUID ownerUserId, boolean mine, String status,
      ItemModel model, @JsonProperty("last_failure_at") Instant lastFailureAt,
      @JsonProperty("updated_at") Instant updatedAt, @JsonProperty("suspended_reason") String suspendedReason,
      @JsonProperty("suspended_at") Instant suspendedAt, @JsonProperty("suspended_until") Instant suspendedUntil) { }

  /** @param modelDeploymentId modelo
   * @param modelId id del modelo en el proveedor
   * @param credentialId key personal
   * @param credentialName nombre de la key */
  public record ItemModel(@JsonProperty("model_deployment_id") UUID modelDeploymentId,
      @JsonProperty("model_id") String modelId, @JsonProperty("credential_id") UUID credentialId,
      @JsonProperty("credential_name") String credentialName) { }
}
