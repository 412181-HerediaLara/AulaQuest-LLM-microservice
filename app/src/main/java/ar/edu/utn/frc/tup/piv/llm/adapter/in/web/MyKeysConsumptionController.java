package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ConsumptionPeriodResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CredentialSpendItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import java.time.Clock;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** "Mi consumo con mis keys" (2026-10-24): lo que gastó cada key personal de un
 * docente en el período, en cualquier curso y función donde la activó. Lo ve
 * solo su dueño: el docente nunca ve las keys ni el gasto de otro. */
@RestController
@RequestMapping("${app.api.private-path}/me/ai-consumption")
public class MyKeysConsumptionController {
  /**
   * Saldo y gasto por key.
   */
  private final AiCredentialFundsService funds;

  /**
   * Reloj UTC, para el período por defecto.
   */
  private final Clock clock;

  /** @param fundsParam saldo y gasto por key
   * @param clockParam reloj UTC */
  public MyKeysConsumptionController(AiCredentialFundsService fundsParam, Clock clockParam) {
    this.funds = fundsParam;
    this.clock = clockParam;
  }

  /** Saldo propio de cada key personal del docente y el gasto del período.
   * @param from primer dia del gasto, ISO-8601; por defecto el inicio del mes
   * @param to ultimo dia del gasto, ISO-8601; por defecto hoy
   * @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return cada key personal activa con su saldo y su gasto */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.read", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/credentials")
  public KeysResponse credentials(
      @RequestParam(name = "from", required = false) String from,
      @RequestParam(name = "to", required = false) String to,
      @RequestParam(name = "include_non_ai", required = false) String includeNonAi) {
    var owner = GatewayUserSupport.requireHumanAccount().delegatedUserId();
    var filter = ConsumptionFilter.parse(from, to, includeNonAi, clock);
    return new KeysResponse(ConsumptionPeriodResponse.of(filter),
        funds.ownerCredentialsInPeriod(owner, filter).stream().map(CredentialSpendItem::from).toList());
  }

  /** @param period período del gasto
   * @param items una por key personal del docente */
  public record KeysResponse(ConsumptionPeriodResponse period, List<CredentialSpendItem> items) { }
}
