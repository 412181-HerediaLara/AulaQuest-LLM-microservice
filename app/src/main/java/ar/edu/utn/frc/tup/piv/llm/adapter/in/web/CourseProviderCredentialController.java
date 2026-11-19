package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.ConnectionTestRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.ConnectionTestResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.DiscoveredModel;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.RegisterModel;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.RotateSecret;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.SecretStoreStatusResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.UpdateCredential;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialController.ProviderPage;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CredentialFundsItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.FundsChanges;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.KeyFundsResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ProviderFundsRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.CredentialSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.ProviderDescriptorResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.KeyAccess;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** "Claves del curso" (ADR-027 §3): keys propias de un curso, en el Vault, que
 * solo se ven y se usan en ese curso. El docente activo del curso las ve; desde
 * el 2026-10-21 solo un ADMIN las cambia. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class CourseProviderCredentialController {
  /** Scope con el que Back Office llega a estas rutas como servicio. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";


  /** Authorization code of these routes. */
  private static final String AUTHZ_PERMISSION_LLM_COURSE_AI_WRITE = "llm.course-ai.write";

  /** Alta con la key en el Vault. */
  private final ProviderCredentialService credentials;

  /** Edición, rotación, baja, prueba y modelos. */
  private final ProviderCredentialAdminService admin;

  /** ADMIN o servicio delegante. */
  private final GoldenSetAuthorization authorization;

  /** Docente activo del curso. */
  private final CourseAuthorization courses;

  /** Protocolos instalados. */
  private final ProviderRegistry registry;

  /** Saldo aproximado de cada key. */
  private final AiCredentialFundsService funds;

  /** @param credentialsParam alta de credenciales
   * @param adminParam mantenimiento de credenciales
   * @param authorizationParam autorización base
   * @param coursesParam autorización de docente del curso
   * @param registryParam protocolos instalados
   * @param fundsParam saldo aproximado de cada key */
  public CourseProviderCredentialController(
      ProviderCredentialService credentialsParam, ProviderCredentialAdminService adminParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam, ProviderRegistry registryParam,
      AiCredentialFundsService fundsParam) {
    this.credentials = credentialsParam;
    this.admin = adminParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
    this.registry = registryParam;
    this.funds = fundsParam;
  }

  /** Paso 1 del alta de una clave del curso: el docente no puede leer la ruta
   * de ADMIN, así que el curso expone los mismos protocolos.
   * @param courseId curso
   * @return los protocolos instalados y los campos que pide cada uno */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.provider-credential.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/providers")
  public ProviderPage providers(@PathVariable UUID courseId) {
    courses.requireCourseManager(courseId, authorization::require);
    return new ProviderPage(registry.descriptors().stream().map(ProviderDescriptorResponse::from).toList());
  }

  /** Línea de estado del Vault en "Claves del curso": con el Vault caído se
   * bloquean el alta y la rotación.
   * @param courseId curso
   * @return almacén y disponibilidad */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.provider-credential.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/secret-store/status")
  public SecretStoreStatusResponse status(@PathVariable UUID courseId) {
    courses.requireCourseManager(courseId, authorization::require);
    var status = admin.status();
    return new SecretStoreStatusResponse(status.store(), status.reachable());
  }

  /** @param courseId curso
   * @return las tarjetas de las keys del curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.provider-credential.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/provider-credentials")
  public CourseCredentialPage list(@PathVariable UUID courseId) {
    courses.requireCourseManager(courseId, authorization::require);
    Map<UUID, KeyFundsResponse> balances = KeyFundsResponse.byKey(funds.balances(KeyAccess.course(courseId), false));
    return new CourseCredentialPage(admin.cards(courseId).stream()
        .map(card -> card(card.view(), card.models(), card.usages(), balances.get(card.view().id()))).toList());
  }

  /** @param courseId curso
   * @param request protocolo, nombre, configuración y key
   * @return la tarjeta creada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_COURSE_AI_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/provider-credentials")
  public CredentialSummaryResponse create(@PathVariable UUID courseId, @Valid @RequestBody CreateCourseCredential request) {
    var actor = courses.requireCourseAiAdmin(courseId, authorization::require);
    var saved = credentials.create(new ProviderCredentialService.NewCredentialCommand(
        request.providerKey(), request.displayName(),
        request.configuration() == null ? Map.of() : request.configuration(),
        request.secrets() == null ? Map.of() : request.secrets(), courseId), actor.delegatedUserId());
    return new CredentialSummaryResponse(saved.id(), saved.providerKey(), saved.displayName(), saved.configuration(),
        saved.mask(), saved.state(), saved.createdAt(), null, List.of(), List.of(), null);
  }

  /** @param courseId curso
   * @param request protocolo, configuración y key a probar; no se guarda nada
   * @return latencia y modelos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_COURSE_AI_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/provider-credentials/connection-test")
  public ConnectionTestResponse testNew(@PathVariable UUID courseId, @Valid @RequestBody ConnectionTestRequest request) {
    courses.requireCourseAiAdmin(courseId, authorization::require);
    return response(admin.testConnection(request.providerKey(),
        request.configuration() == null ? Map.of() : request.configuration(),
        request.secrets() == null ? Map.of() : request.secrets()));
  }

  /** @param courseId curso
   * @param id key del curso
   * @return latencia y modelos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_COURSE_AI_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/provider-credentials/{id}/connection-test")
  public ConnectionTestResponse testExisting(@PathVariable UUID courseId, @PathVariable UUID id) {
    courses.requireCourseAiAdmin(courseId, authorization::require);
    return response(admin.testConnection(courseId, id));
  }

  /** @param courseId curso
   * @param id key del curso
   * @param request nombre y/o configuración
   * @return la tarjeta actualizada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_COURSE_AI_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PatchMapping("/provider-credentials/{id}")
  public CredentialSummaryResponse update(
      @PathVariable UUID courseId, @PathVariable UUID id, @RequestBody UpdateCredential request) {
    var actor = courses.requireCourseAiAdmin(courseId, authorization::require);
    var view = admin.update(courseId, id,
        new ProviderCredentialAdminService.CredentialEdit(request.displayName(), request.configuration()),
        actor.delegatedUserId());
    return card(view, admin.models(id), admin.usages(id), null);
  }

  /** @param courseId curso
   * @param id key del curso
   * @param request key nueva
   * @return la tarjeta con la key rotada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_COURSE_AI_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/provider-credentials/{id}/secret")
  public CredentialSummaryResponse rotate(
      @PathVariable UUID courseId, @PathVariable UUID id, @Valid @RequestBody RotateSecret request) {
    var actor = courses.requireCourseAiAdmin(courseId, authorization::require);
    var view = admin.rotate(courseId, id, request.secrets(), actor.delegatedUserId());
    return card(view, admin.models(id), admin.usages(id), null);
  }

  /** @param courseId curso
   * @param id key del curso; 409 si una función del curso la usa */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_COURSE_AI_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/provider-credentials/{id}")
  public void remove(@PathVariable UUID courseId, @PathVariable UUID id) {
    courses.requireCourseAiAdmin(courseId, authorization::require);
    admin.remove(courseId, id);
  }

  /** @param courseId curso
   * @param id key del curso
   * @param request modelo y tipo
   * @return el modelo registrado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_COURSE_AI_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/provider-credentials/{id}/models")
  public CredentialSummaryResponse.Model registerModel(
      @PathVariable UUID courseId, @PathVariable UUID id, @Valid @RequestBody RegisterModel request) {
    courses.requireCourseAiAdmin(courseId, authorization::require);
    var saved = admin.registerModel(courseId, id, request.modelId(), request.kind());
    return new CredentialSummaryResponse.Model(saved.id(), saved.modelId(), saved.kind());
  }

  /** @param courseId curso
   * @param id modelo de una key del curso; 409 si una función lo usa */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_COURSE_AI_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/model-deployments/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void removeModel(@PathVariable UUID courseId, @PathVariable UUID id) {
    courses.requireCourseAiAdmin(courseId, authorization::require);
    admin.removeModel(courseId, id);
  }

  static CredentialSummaryResponse card(ProviderCredentialAdminService.CredentialView view,
      List<ProviderCredentialAdminService.RegisteredModel> models, List<ProviderCredentialAdminService.Usage> usages,
      KeyFundsResponse keyFunds) {
    return new CredentialSummaryResponse(view.id(), view.providerKey(), view.displayName(), view.configuration(),
        view.mask(), view.state(), view.createdAt(), view.rotatedAt(),
        models.stream().map(m -> CredentialSummaryResponse.Model.withLimits(m.id(), m.modelId(), m.kind(), m.limitsSource())).toList(),
        usages.stream().map(u -> new CredentialSummaryResponse.Usage(
            u.function(), u.role(), u.deploymentId(), u.modelId(), u.courseCohortId())).toList(),
        keyFunds);
  }

  /** Corregir saldo: fija el saldo actual de una key del curso (2026-10-23).
   * @param courseId curso
   * @param id key del curso
   * @param idempotencyKey UUID que identifica el pedido; obligatorio
   * @param body saldo actual y motivo
   * @return el saldo de la key tras la corrección */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_COURSE_AI_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/provider-credentials/{id}/funds")
  public CredentialFundsItem correctFunds(@PathVariable UUID courseId, @PathVariable UUID id,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      @RequestBody ProviderFundsRequest body) {
    var actor = courses.requireCourseAiAdmin(courseId, authorization::require);
    return CredentialFundsItem.from(
        funds.correct(KeyAccess.course(courseId), id, FundsChanges.of(body, idempotencyKey), actor));
  }

  /** Agregar saldo: suma una recarga a una key del curso.
   * @param courseId curso
   * @param id key del curso
   * @param idempotencyKey UUID que identifica el pedido; obligatorio
   * @param body monto recargado y motivo
   * @return el saldo de la key tras la recarga */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_COURSE_AI_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/provider-credentials/{id}/funds/top-ups")
  @ResponseStatus(HttpStatus.CREATED)
  public CredentialFundsItem topUpFunds(@PathVariable UUID courseId, @PathVariable UUID id,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      @RequestBody ProviderFundsRequest body) {
    var actor = courses.requireCourseAiAdmin(courseId, authorization::require);
    return CredentialFundsItem.from(
        funds.topUp(KeyAccess.course(courseId), id, FundsChanges.of(body, idempotencyKey), actor));
  }

  static ConnectionTestResponse response(ProviderCredentialAdminService.ConnectionResult result) {
    return new ConnectionTestResponse(result.latencyMs(), result.models().stream()
        .map(m -> new DiscoveredModel(m.modelId(), m.displayName(), m.kind(), m.recommendedFor())).toList());
  }

  /** @param providerKey protocolo instalado
   * @param displayName nombre visible
   * @param configuration configuración pública
   * @param secrets key (solo escritura) */
  public record CreateCourseCredential(
      @NotBlank @JsonProperty("provider_key") String providerKey,
      @NotBlank @JsonProperty("display_name") String displayName,
      Map<String, String> configuration, Map<String, String> secrets) { }

  /** @param items keys del curso */
  public record CourseCredentialPage(List<CredentialSummaryResponse> items) { }
}
