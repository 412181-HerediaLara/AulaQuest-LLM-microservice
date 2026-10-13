package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** Reconstruye al arrancar los contadores diarios de {@link GatewayBudget}
 * desde el registro persistente, para que un reinicio no pierda el consumo
 * del dia. */
@Component
public class GatewayBudgetRestorer implements ApplicationRunner {
  /** Logger de la reconstruccion. */
  private static final Logger LOG =
      LoggerFactory.getLogger(GatewayBudgetRestorer.class);
  /** Presupuesto cuyos contadores se reconstruyen. */
  private final GatewayBudget budget;
  /** Registro persistente de llamadas. */
  private final AiCallLogPort log;
  /** Reloj para determinar el inicio del dia UTC. */
  private final Clock clock;

  /** @param budgetParam presupuesto a reconstruir
   * @param logParam registro persistente de llamadas */
  @Autowired
  public GatewayBudgetRestorer(
      GatewayBudget budgetParam, AiCallLogPort logParam) {
    this(budgetParam, logParam, Clock.systemUTC());
  }

  GatewayBudgetRestorer(
      GatewayBudget budgetParam, AiCallLogPort logParam, Clock clockParam) {
    this.budget = budgetParam;
    this.log = logParam;
    this.clock = clockParam;
  }

  /** Reconstruye los contadores del dia UTC vigente.
   * @param args argumentos de arranque, sin uso */
  @Override
  public void run(ApplicationArguments args) {
    restore();
  }

  /** Reconstruye los contadores del dia UTC vigente.
   * Si la base no responde el servicio arranca igual, con contadores en
   * cero. */
  void restore() {
    var startOfDay =
        LocalDate.now(clock.withZone(ZoneOffset.UTC))
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant();
    try {
      budget.restore(log.successfulUsageSince(startOfDay));
    } catch (DataAccessException exception) {
      LOG.warn("No se pudieron reconstruir los contadores del dia", exception);
    }
  }
}
