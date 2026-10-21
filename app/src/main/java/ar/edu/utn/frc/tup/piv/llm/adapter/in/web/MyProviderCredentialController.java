package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseProviderCredentialController.CourseCredentialPage;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseProviderCredentialController.CreateCourseCredential;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.ConnectionTestRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.ConnectionTestResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.RegisterModel;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.RotateSecret;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.SecretStoreStatusResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialAdminController.UpdateCredential;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialController.ProviderPage;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.CredentialSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.ProviderDescriptorResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCatalogPort;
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
  private static final String AUTHZ_PERMISSION_LLM_PROVIDER_CREDENTIAL_WRITE = "llm.provider-credential.write";
  /** Alta con la key en el Vault. */
  private final ProviderCredentialService credentials;

  /** Edición, rotación, baja, prueba y modelos. */
  private final ProviderCredentialAdminService admin;

  /** Protocolos instalados. */
  private final ProviderCatalogPort catalog;

  /** @param credentialsParam alta de credenciales
   * @param adminParam mantenimiento de credenciales
   * @param catalogParam protocolos instalados */
  public MyProviderCredentialController(
      ProviderCredentialService credentialsParam, ProviderCredentialAdminService adminParam,
      ProviderCatalogPort catalogParam) {
    this.credentials = credentialsParam;
    this.admin = adminParam;
    this.catalog = catalogParam;
  }

  private static UUID me() {
    return GatewayUserSupport.requireHumanTeacherAccount().delegatedUserId();
  }

  /** @return los protocolos instalados y los campos que pide cada uno (paso 1
   * del alta) */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.provider-credential.read")
  @GetMapping("/providers")
  public ProviderPage providers() {
    me();
    return new ProviderPage(catalog.descriptors().stream().map(ProviderDescriptorResponse::from).toList());
  }

  /** @return almacén y disponibilidad: con el Vault caído se bloquean el alta y
   * la rotación */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.provider-credential.read")
  @GetMapping("/secret-store/status")
  public SecretStoreStatusResponse status() {
    me();
    var status = admin.status();
    return new SecretStoreStatusResponse(status.store(), status.reachable());
  }

  /** @return mis keys como tarjetas, con modelos y en qué cursos se usan */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.provider-credential.read")
  @GetMapping("/provider-credentials")
  public CourseCredentialPage list() {
    return new CourseCredentialPage(admin.myCards(me()).stream()
        .map(card -> CourseProviderCredentialController.card(card.view(), card.models(), card.usages())).toList());
  }

  /** @param request protocolo, nombre, configuración y key; se prueba antes de
   * guardarla
   * @return la tarjeta creada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(AUTHZ_PERMISSION_LLM_PROVIDER_CREDENTIAL_WRITE)
  @PostMapping("/provider-credentials")
  public CredentialSummaryResponse create(@Valid @RequestBody CreateCourseCredential request) {
    UUID owner = me();
    var saved = credentials.create(new ProviderCredentialService.NewCredentialCommand(
        request.providerKey(), request.displayName(),
        request.configuration() == null ? Map.of() : request.configuration(),
        request.secrets() == null ? Map.of() : request.secrets(), null, owner), owner);
    return new CredentialSummaryResponse(saved.id(), saved.providerKey(), saved.displayName(), saved.configuration(),
        saved.mask(), saved.state(), saved.createdAt(), null, List.of(), List.of());
  }

  /** @param request protocolo, configuración y key a probar; no se guarda nada
   * @return latencia y modelos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(AUTHZ_PERMISSION_LLM_PROVIDER_CREDENTIAL_WRITE)
  @PostMapping("/provider-credentials/connection-test")
  public ConnectionTestResponse testNew(@Valid @RequestBody ConnectionTestRequest request) {
    me();
    return CourseProviderCredentialController.response(admin.testConnection(request.providerKey(),
        request.configuration() == null ? Map.of() : request.configuration(),
        request.secrets() == null ? Map.of() : request.secrets()));
  }

  /** @param id una de mis keys
   * @return latencia y modelos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(AUTHZ_PERMISSION_LLM_PROVIDER_CREDENTIAL_WRITE)
  @PostMapping("/provider-credentials/{id}/connection-test")
  public ConnectionTestResponse testExisting(@PathVariable UUID id) {
    return CourseProviderCredentialController.response(admin.testMine(me(), id));
  }

  /** @param id una de mis keys
   * @param request nombre y/o configuración
   * @return la tarjeta actualizada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(AUTHZ_PERMISSION_LLM_PROVIDER_CREDENTIAL_WRITE)
  @PatchMapping("/provider-credentials/{id}")
  public CredentialSummaryResponse update(@PathVariable UUID id, @RequestBody UpdateCredential request) {
    var view = admin.updateMine(me(), id,
        new ProviderCredentialAdminService.CredentialEdit(request.displayName(), request.configuration()));
    return CourseProviderCredentialController.card(view, admin.models(id), admin.usages(id));
  }

  /** @param id una de mis keys
   * @param request key nueva; se prueba antes de reemplazar la actual
   * @return la tarjeta con la key rotada, que ya rige en todos los cursos que
   * la usan */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(AUTHZ_PERMISSION_LLM_PROVIDER_CREDENTIAL_WRITE)
  @PutMapping("/provider-credentials/{id}/secret")
  public CredentialSummaryResponse rotate(@PathVariable UUID id, @Valid @RequestBody RotateSecret request) {
    var view = admin.rotateMine(me(), id, request.secrets());
    return CourseProviderCredentialController.card(view, admin.models(id), admin.usages(id));
  }

  /** @param id una de mis keys; 409 si una función de algún curso la usa */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(AUTHZ_PERMISSION_LLM_PROVIDER_CREDENTIAL_WRITE)
  @DeleteMapping("/provider-credentials/{id}")
  public void remove(@PathVariable UUID id) {
    admin.removeMine(me(), id);
  }

  /** @param id una de mis keys
   * @param request modelo y tipo
   * @return el modelo registrado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(AUTHZ_PERMISSION_LLM_PROVIDER_CREDENTIAL_WRITE)
  @PostMapping("/provider-credentials/{id}/models")
  public CredentialSummaryResponse.Model registerModel(@PathVariable UUID id, @Valid @RequestBody RegisterModel request) {
    var saved = admin.registerMine(me(), id, request.modelId(), request.kind());
    return new CredentialSummaryResponse.Model(saved.id(), saved.modelId(), saved.kind());
  }

  /** @param id modelo de una de mis keys; 409 si una función lo usa */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(AUTHZ_PERMISSION_LLM_PROVIDER_CREDENTIAL_WRITE)
  @DeleteMapping("/model-deployments/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void removeModel(@PathVariable UUID id) {
    admin.removeMyModel(me(), id);
  }
}
