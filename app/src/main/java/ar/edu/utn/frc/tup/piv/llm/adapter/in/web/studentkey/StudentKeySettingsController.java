package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.StrictBody;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyProvidersService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyProvidersService.ProviderState;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeySettingsService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeySettingsService.State;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** El ADMIN prende las keys de alumnos de la organización y elige qué
 * proveedores se ofrecen. */
@RestController
@RequestMapping("${app.api.private-path}/admin/student-keys")
public class StudentKeySettingsController {
  /** Campo del interruptor en los cuerpos de entrada. */
  private static final String ENABLED = "enabled";
  /** Interruptor de la organización. */
  private final StudentKeySettingsService settings;
  /** Interruptor de cada proveedor. */
  private final StudentKeyProvidersService providerSwitches;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param settingsParam interruptor de la organización
   * @param providersParam interruptor de cada proveedor
   * @param organizationsParam organización del pedido */
  public StudentKeySettingsController(StudentKeySettingsService settingsParam,
      StudentKeyProvidersService providersParam, OrganizationScopeContext organizationsParam) {
    this.settings = settingsParam;
    this.providerSwitches = providersParam;
    this.organizations = organizationsParam;
  }

  /** @return el interruptor de la organización */
  @RequirePermission(value = "llm.catalog.read", legacyRoles = {ADMIN_ROLE})
  @GetMapping("/settings")
  public SettingsView get() {
    HumanPrincipalSupport.requireUser();
    UUID organization = organizations.requireOrganizationId();
    return SettingsView.from(settings.current(organization), settings.teachersCanAdd(organization));
  }

  /** @param request estado pedido
   * @return el interruptor guardado */
  @RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @PutMapping("/settings")
  public SettingsView put(@RequestBody SettingsInput request) {
    UUID actor = HumanPrincipalSupport.requireUser().delegatedUserId();
    request.rejectUnknownFields();
    if (request.enabled() == null) {
      throw CatalogCodes.unprocessable("Falta " + ENABLED, ENABLED, CatalogCodes.VALIDATION_INVALID_VALUE,
          Map.of());
    }
    UUID organization = organizations.requireOrganizationId();
    var state = settings.switchTo(organization, request.enabled(), actor);
    if (request.teachersCanAdd() != null && !state.locked()) {
      settings.setTeachersCanAdd(organization, request.teachersCanAdd(), actor);
    }
    return SettingsView.from(state, settings.teachersCanAdd(organization));
  }

  /** @return los proveedores con su estado y su interruptor */
  @RequirePermission(value = "llm.catalog.read", legacyRoles = {ADMIN_ROLE})
  @GetMapping("/providers")
  public ProviderList providers() {
    HumanPrincipalSupport.requireUser();
    return new ProviderList(providerSwitches.list().stream().map(ProviderView::from).toList());
  }

  /** @param provider identificador público del proveedor
   * @param request estado pedido
   * @return la entrada del proveedor */
  @RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @PutMapping("/providers/{provider}")
  public ProviderView putProvider(@PathVariable String provider, @RequestBody ProviderInput request) {
    UUID actor = HumanPrincipalSupport.requireUser().delegatedUserId();
    request.rejectUnknownFields();
    if (request.enabled() == null) {
      throw CatalogCodes.unprocessable("Falta " + ENABLED, ENABLED, CatalogCodes.VALIDATION_INVALID_VALUE,
          Map.of());
    }
    return ProviderView.from(providerSwitches.set(provider, request.enabled(), actor));
  }

  // - enabled: si los alumnos usan sus keys
  // - locked: si el Agente de código en OFF bloquea el interruptor
  // - lockedReason: CODE_AGENT_OFF si está bloqueado
  // - disabledReason: CODE_AGENT_OFF si lo apagó el sistema
  // - updatedAt / updatedBy: de la fila, o null sin fila
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record SettingsView(boolean enabled, boolean locked, @JsonProperty("locked_reason") String lockedReason,
      @JsonProperty("disabled_reason") String disabledReason, @JsonProperty("updated_at") Instant updatedAt,
      @JsonProperty("updated_by") UUID updatedBy, @JsonProperty("teachers_can_add") boolean teachersCanAdd) {
    static SettingsView from(State state, boolean teachersCanAdd) {
      return new SettingsView(state.enabled(), state.locked(), state.lockedReason(), state.disabledReason(),
          state.updatedAt(), state.updatedBy(), teachersCanAdd);
    }
  }

  /** Cuerpo con solo el interruptor; un campo desconocido responde 400. */
  public static final class SettingsInput extends StrictBody {
    /** Estado pedido; obligatorio. */
    @JsonProperty(ENABLED)
    private Boolean requested;
    /** Si los profesores pueden agregar al catálogo; ausente, sin cambios. */
    @JsonProperty("teachers_can_add")
    private Boolean teachers;

    /** @return el estado pedido, o {@code null} si no vino */
    Boolean enabled() {
      return requested;
    }

    /** @return si los profesores pueden agregar, o {@code null} si no vino */
    Boolean teachersCanAdd() {
      return teachers;
    }
  }

  /** Cuerpo con solo el interruptor del proveedor; un campo desconocido responde 400. */
  public static final class ProviderInput extends StrictBody {
    /** Estado pedido; obligatorio. */
    @JsonProperty(ENABLED)
    private Boolean requested;

    /** @return el estado pedido, o {@code null} si no vino */
    Boolean enabled() {
      return requested;
    }
  }

  // - provider: identificador público del proveedor
  // - providerLabel: nombre para mostrar
  // - enabled: si se ofrece a los alumnos
  // - modelsTotal: modelos del proveedor habilitados por el ADMIN
  // - modelsEnabled: los habilitados para el Agente de código
  public record ProviderView(String provider, @JsonProperty("provider_label") String providerLabel,
      boolean enabled, @JsonProperty("models_total") int modelsTotal,
      @JsonProperty("models_enabled") int modelsEnabled) {
    static ProviderView from(ProviderState state) {
      return new ProviderView(state.provider(), state.providerLabel(), state.enabled(), state.modelsTotal(),
          state.modelsEnabled());
    }
  }

  /** @param providers proveedores de la organización */
  public record ProviderList(List<ProviderView> providers) { }
}
