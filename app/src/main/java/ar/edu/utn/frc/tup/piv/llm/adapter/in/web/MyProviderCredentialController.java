package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseProviderCredentialController.CourseCredentialPage;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseProviderCredentialController.CreateCourseCredential;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.ConnectionTestRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.ConnectionTestResponse;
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
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.KeyAccess;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService;
import jakarta.validation.Valid;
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

/** "Mis keys" (HU 10110): las keys de un docente, en el Vault, que usa en
 * cualquier curso donde sea docente activo. Rotarla una vez la cambia en todos.
 * Cada docente maneja solo las suyas; el admin sigue con las globales. Mismas
 * formas que "Claves del curso". */
@RestController
@RequestMapping("${app.api.private-path}/me")
public class MyProviderCredentialController {

  /** Authorization rule for these endpoints. */
  private static final String AUTHZ_PERMISSION_LLM_PERSONAL_KEY_WRITE = "llm.personal-key.write";
  /** Alta con la key en el Vault. */
  private final ProviderCredentialService credentials;

  /** Edición, rotación, baja, prueba y modelos. */
  private final ProviderCredentialAdminService admin;

  /** Protocolos instalados. */
  private final ProviderCatalogPort catalog;

  /** Saldo aproximado de cada key. */
  private final AiCredentialFundsService funds;

  /** @param credentialsParam alta de credenciales
   * @param adminParam mantenimiento de credenciales
   * @param catalogParam protocolos instalados
   * @param fundsParam saldo aproximado de cada key */
  public MyProviderCredentialController(
      ProviderCredentialService credentialsParam, ProviderCredentialAdminService adminParam,
      ProviderCatalogPort catalogParam, AiCredentialFundsService fundsParam) {
    this.credentials = credentialsParam;
    this.admin = adminParam;
    this.catalog = catalogParam;
    this.funds = fundsParam;
  }

  private static UUID me() {
    return GatewayUserSupport.requireHumanAccount().delegatedUserId();
  }

  /** @return los protocolos instalados y los campos que pide cada uno (paso 1
   * del alta) */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.read", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/providers")
  public ProviderPage providers() {
    me();
    return new ProviderPage(catalog.descriptors().stream().map(ProviderDescriptorResponse::from).toList());
  }

  /** @return almacén y disponibilidad: con el Vault caído se bloquean el alta y
   * la rotación */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.read", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/secret-store/status")
  public SecretStoreStatusResponse status() {
    me();
    var status = admin.status();
    return new SecretStoreStatusResponse(status.store(), status.reachable());
  }

  /** @return mis keys como tarjetas, con modelos y en qué cursos se usan */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.read", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/provider-credentials")
  public CourseCredentialPage list() {
    UUID owner = me();
    Map<UUID, KeyFundsResponse> balances = KeyFundsResponse.byKey(funds.balances(KeyAccess.owner(owner), false));
    return new CourseCredentialPage(admin.myCards(owner).stream()
        .map(card -> CourseProviderCredentialController.card(card.view(), card.models(), card.usages(),
            balances.get(card.view().id()))).toList());
  }

  /** @param request protocolo, nombre, configuración y key; se prueba antes de
   * guardarla
   * @return la tarjeta creada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PERSONAL_KEY_WRITE,
      legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/provider-credentials")
  public CredentialSummaryResponse create(@Valid @RequestBody CreateCourseCredential request) {
    var owner = GatewayUserSupport.requireHumanAccount();
    var saved = credentials.create(new ProviderCredentialService.NewCredentialCommand(
        request.providerKey(), request.displayName(),
        request.configuration() == null ? Map.of() : request.configuration(),
        request.secrets() == null ? Map.of() : request.secrets(), null, owner.delegatedUserId()), owner);
    return new CredentialSummaryResponse(saved.id(), saved.providerKey(), saved.displayName(), saved.configuration(),
        saved.mask(), saved.state(), saved.createdAt(), null, List.of(), List.of(), null);
  }

  /** @param request protocolo, configuración y key a probar; no se guarda nada
   * @return latencia y modelos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PERSONAL_KEY_WRITE,
      legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/provider-credentials/connection-test")
  public ConnectionTestResponse testNew(@Valid @RequestBody ConnectionTestRequest request) {
    me();
    return CourseProviderCredentialController.response(admin.testConnection(request.providerKey(),
        request.configuration() == null ? Map.of() : request.configuration(),
        request.secrets() == null ? Map.of() : request.secrets()));
  }

  /** @param id una de mis keys
   * @return latencia y modelos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PERSONAL_KEY_WRITE,
      legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/provider-credentials/{id}/connection-test")
  public ConnectionTestResponse testExisting(@PathVariable UUID id) {
    return CourseProviderCredentialController.response(admin.testMine(me(), id));
  }

  /** @param id una de mis keys
   * @param request nombre y/o configuración
   * @return la tarjeta actualizada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PERSONAL_KEY_WRITE,
      legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PatchMapping("/provider-credentials/{id}")
  public CredentialSummaryResponse update(@PathVariable UUID id, @RequestBody UpdateCredential request) {
    var view = admin.updateMine(GatewayUserSupport.requireHumanAccount(), id,
        new ProviderCredentialAdminService.CredentialEdit(request.displayName(), request.configuration()));
    return CourseProviderCredentialController.card(view, admin.models(id), admin.usages(id), null);
  }

  /** @param id una de mis keys
   * @param request key nueva; se prueba antes de reemplazar la actual
   * @return la tarjeta con la key rotada, que ya rige en todos los cursos que
   * la usan */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PERSONAL_KEY_WRITE,
      legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping("/provider-credentials/{id}/secret")
  public CredentialSummaryResponse rotate(@PathVariable UUID id, @Valid @RequestBody RotateSecret request) {
    var view = admin.rotateMine(GatewayUserSupport.requireHumanAccount(), id, request.secrets());
    return CourseProviderCredentialController.card(view, admin.models(id), admin.usages(id), null);
  }

  /** @param id una de mis keys; 409 si una función de algún curso la usa */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PERSONAL_KEY_WRITE,
      legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @DeleteMapping("/provider-credentials/{id}")
  public void remove(@PathVariable UUID id) {
    admin.removeMine(GatewayUserSupport.requireHumanAccount(), id);
  }

  /** @param id una de mis keys
   * @param request modelo y tipo
   * @return el modelo registrado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PERSONAL_KEY_WRITE,
      legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/provider-credentials/{id}/models")
  public CredentialSummaryResponse.Model registerModel(@PathVariable UUID id, @Valid @RequestBody RegisterModel request) {
    var saved = admin.registerMine(me(), id, request.modelId(), request.kind());
    return new CredentialSummaryResponse.Model(saved.id(), saved.modelId(), saved.kind());
  }

  /** @param id modelo de una de mis keys; 409 si una función lo usa */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PERSONAL_KEY_WRITE,
      legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @DeleteMapping("/model-deployments/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void removeModel(@PathVariable UUID id) {
    admin.removeMyModel(me(), id);
  }

  /** Corregir saldo: fija el saldo actual de una key personal (2026-10-23).
   * @param id key propia
   * @param idempotencyKey UUID que identifica el pedido; obligatorio
   * @param body saldo actual y motivo
   * @return el saldo de la key tras la corrección */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.write", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping("/provider-credentials/{id}/funds")
  public CredentialFundsItem correctFunds(@PathVariable UUID id,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      @RequestBody ProviderFundsRequest body) {
    var actor = GatewayUserSupport.requireHumanAccount();
    return CredentialFundsItem.from(funds.correct(KeyAccess.owner(actor.delegatedUserId()), id,
        FundsChanges.of(body, idempotencyKey), actor));
  }

  /** Agregar saldo: suma una recarga a una key personal.
   * @param id key propia
   * @param idempotencyKey UUID que identifica el pedido; obligatorio
   * @param body monto recargado y motivo
   * @return el saldo de la key tras la recarga */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.write", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/provider-credentials/{id}/funds/top-ups")
  @ResponseStatus(HttpStatus.CREATED)
  public CredentialFundsItem topUpFunds(@PathVariable UUID id,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      @RequestBody ProviderFundsRequest body) {
    var actor = GatewayUserSupport.requireHumanAccount();
    return CredentialFundsItem.from(funds.topUp(KeyAccess.owner(actor.delegatedUserId()), id,
        FundsChanges.of(body, idempotencyKey), actor));
  }
}
