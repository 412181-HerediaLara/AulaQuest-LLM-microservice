package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditEconomyModePort;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** Indica a Mercado si una cohorte puede vender Créditos: canal habilitado
 * y cohorte en MANAGED. Es una pista de presentación; el canal M2M sigue
 * rechazando por su cuenta una cohorte que no esté en MANAGED. */
@Component
public class MarketSalesAvailability {
  /** Falla de lectura del modo, sin datos del alumno. */
  private static final Logger LOGGER = LoggerFactory.getLogger(MarketSalesAvailability.class);
  /** Modo económico persistido de la cohorte. */
  private final CreditEconomyModePort modes;
  /** Canal de Mercado habilitado en este despliegue. */
  private final boolean marketEnabled;

  /** @param modesParam modo TRACKING/MANAGED de la cohorte
   * @param marketEnabledParam valor de {@code llm.credits.market.enabled} */
  public MarketSalesAvailability(CreditEconomyModePort modesParam,
      @Value("${llm.credits.market.enabled:false}") boolean marketEnabledParam) {
    modes = modesParam;
    marketEnabled = marketEnabledParam;
  }

  /** @param course cohorte
   * @return si Mercado puede vender Créditos de la cohorte; ante una falla
   *     de lectura responde false */
  public boolean enabled(UUID course) {
    if (!marketEnabled) {
      return false;
    }
    try {
      return modes.managed(course);
    } catch (DataAccessException unavailable) {
      LOGGER.warn("No se pudo leer el modo económico de la cohorte {}; market_sales_enabled=false", course, unavailable);
      return false;
    }
  }
}
