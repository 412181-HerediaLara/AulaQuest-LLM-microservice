package ar.edu.utn.frc.tup.piv.llm.application.service.platform;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PlatformAiUsagePort;
import java.util.Map;
import org.springframework.stereotype.Service;

/** Presupuesto de IA de la plataforma: tope mensual de pedidos del admin. */
@Service
public class PlatformAiBudget {
  /** Estado HTTP del presupuesto agotado. */
  private static final int TOO_MANY_REQUESTS = 429;

  /** Configuración. */
  private final PlatformAiProperties properties;
  /** Uso del mes. */
  private final PlatformAiUsagePort usage;

  /** @param propertiesParam configuración
   * @param usageParam uso del mes */
  public PlatformAiBudget(PlatformAiProperties propertiesParam, PlatformAiUsagePort usageParam) {
    this.properties = propertiesParam;
    this.usage = usageParam;
  }

  /** @return si la plataforma puede gastar IA */
  public boolean enabled() {
    return properties.isEnabled();
  }

  /** @throws CodedException 429 si el mes ya usó el tope */
  public void requireRoom() {
    int limit = properties.getMonthlyJobLimit();
    if (usage.jobsThisMonth() >= limit) {
      throw new CodedException(CatalogCodes.LLM_PLATFORM_BUDGET_EXCEEDED,
          "Se agotó el presupuesto de IA de la plataforma de este mes", Map.of("limit", limit))
          .withHttpStatus(TOO_MANY_REQUESTS);
    }
  }
}
