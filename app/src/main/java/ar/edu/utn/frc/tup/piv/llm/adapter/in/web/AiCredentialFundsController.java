package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ConsumptionPeriodResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CredentialFundsItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CredentialPageParameters;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CredentialSpendItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.FundsChanges;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.PageInfo;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ProviderFundsRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.KeyAccess;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Saldo aproximado por key en "Consumo de IA" (2026-10-23): las keys
 * globales y las de curso, con lo cargado, lo consumido según sus tokens y lo
 * que queda. Las personales no: son de cada docente. Solo ADMIN. */
@RestController
@RequestMapping("${app.api.private-path}/admin/consumption")
public class AiCredentialFundsController {
  /** Historical scope accepted for Back Office service calls. */
  private static final String BACK_OFFICE_SCOPE = "llm.golden-set.manage";

  /** Permission and service scope for this operation. */
  private static final String CONSUMPTION_WRITE = "llm.consumption.write";

  /** Filas por página por defecto en el listado paginado de credenciales. */
  private static final int DEFAULT_PAGE_SIZE = 10;

  /**
   * Header de idempotencia de las cargas.
   */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

  /**
   * Saldo y carga por key.
   */
  private final AiCredentialFundsService funds;

  /**
   * ADMIN.
   */
  private final GoldenSetAuthorization authorization;

  /**
   * Reloj UTC, para el período por defecto.
   */
  private final Clock clock;

  /** @param fundsParam saldo y carga por key
   * @param authorizationParam ADMIN
   * @param clockParam reloj UTC */
  public AiCredentialFundsController(AiCredentialFundsService fundsParam, GoldenSetAuthorization authorizationParam,
      Clock clockParam) {
    this.funds = fundsParam;
    this.authorization = authorizationParam;
    this.clock = clockParam;
  }

  /** @param from primer día del gasto (ISO-8601); por defecto el inicio del mes
   * @param to último día (ISO-8601); por defecto hoy
   * @param includeNonAi si cuenta el consumo de cursos sin IA
   * @param paging page, size, q y sort; cualquiera activa la paginación
   * @return saldo y gasto por key en el período */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.consumption.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {"llm.consumption.read", BACK_OFFICE_SCOPE})
  @GetMapping("/credentials")
  public CredentialsResponse credentials(
      @RequestParam(name = "from", required = false) String from,
      @RequestParam(name = "to", required = false) String to,
      @RequestParam(name = "include_non_ai", required = false) String includeNonAi,
      @ModelAttribute CredentialPageParameters paging) {
    authorization.requirePermittedConsumptionActor();
    var filter = ConsumptionFilter.parse(from, to, includeNonAi, clock);
    if (!paging.requested()) {
      return new CredentialsResponse(ConsumptionPeriodResponse.of(filter),
          funds.credentialsInPeriod(filter).stream().map(CredentialSpendItem::from).toList(), null);
    }
    var result = funds.credentialsInPeriod(filter,
        paging.page() == null ? 0 : paging.page(),
        paging.size() == null ? DEFAULT_PAGE_SIZE : paging.size(),
        paging.query(), paging.sort());
    return new CredentialsResponse(ConsumptionPeriodResponse.of(filter),
        result.items().stream().map(CredentialSpendItem::from).toList(),
        PageInfo.of(result.number(), result.size(), result.totalItems()));
  }

  /** Corregir saldo: fija el saldo actual de la key.
   * @param credentialId key global o de curso
   * @param idempotencyKey UUID que identifica el pedido; obligatorio
   * @param body saldo actual y motivo
   * @return el saldo de la key tras la corrección */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONSUMPTION_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {CONSUMPTION_WRITE, BACK_OFFICE_SCOPE})
  @PutMapping("/credentials/{credential_id}/funds")
  public CredentialFundsItem declare(
      @PathVariable("credential_id") UUID credentialId,
      @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody ProviderFundsRequest body) {
    var actor = authorization.requirePermittedConsumptionActor();
    return CredentialFundsItem.from(
        funds.correct(KeyAccess.admin(), credentialId, FundsChanges.of(body, idempotencyKey), actor));
  }

  /** Agregar saldo: suma una recarga al saldo de la key.
   * @param credentialId key global o de curso
   * @param idempotencyKey UUID que identifica el pedido; obligatorio
   * @param body monto recargado y motivo
   * @return el saldo de la key tras la recarga */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONSUMPTION_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {CONSUMPTION_WRITE, BACK_OFFICE_SCOPE})
  @PostMapping("/credentials/{credential_id}/funds/top-ups")
  @ResponseStatus(HttpStatus.CREATED)
  public CredentialFundsItem topUp(
      @PathVariable("credential_id") UUID credentialId,
      @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody ProviderFundsRequest body) {
    var actor = authorization.requirePermittedConsumptionActor();
    return CredentialFundsItem.from(
        funds.topUp(KeyAccess.admin(), credentialId, FundsChanges.of(body, idempotencyKey), actor));
  }

  /** @param period período del gasto
   * @param items una por key global o de curso
   * @param page metadata ausente en la respuesta legacy sin paginación */
  public record CredentialsResponse(ConsumptionPeriodResponse period, List<CredentialSpendItem> items,
      @JsonInclude(JsonInclude.Include.NON_NULL) PageInfo page) { }
}
