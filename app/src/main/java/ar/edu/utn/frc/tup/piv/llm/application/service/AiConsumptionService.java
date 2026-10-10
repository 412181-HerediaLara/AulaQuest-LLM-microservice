package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainDetail;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UnknownConsumptionDomainException;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.stereotype.Service;

/** Consultas de consumo y costo de IA para el administrador. */
@Service
public class AiConsumptionService {
  /** Lecturas agregadas del registro de llamadas. */
  private final AiConsumptionQueryPort queries;

  /** @param queriesParam lecturas agregadas del registro de llamadas */
  public AiConsumptionService(AiConsumptionQueryPort queriesParam) {
    this.queries = queriesParam;
  }

  /** @param filter rango y cursos sin IA
   * @return un item por dominio, del que mas cuesta al que menos */
  public List<DomainConsumption> domains(ConsumptionFilter filter) {
    return queries.byDomain(filter);
  }

  /** @param filter rango y cursos sin IA
   * @param domainText dominio recibido en la ruta
   * @return el detalle del dominio; en cero si no hubo llamadas
   * @throws UnknownConsumptionDomainException si no es un dominio conocido */
  public DomainDetail domain(ConsumptionFilter filter, String domainText) {
    AiCallDomain domain = parse(domainText);
    DomainConsumption summary =
        queries.byDomain(filter).stream()
            .filter(item -> item.domain().equals(domain.wire()))
            .findFirst()
            .orElseGet(() -> empty(domain));
    return new DomainDetail(
        summary,
        queries.latency(filter, domain),
        queries.byModel(filter, domain));
  }

  private static AiCallDomain parse(String domainText) {
    try {
      return AiCallDomain.parse(domainText);
    } catch (IllegalArgumentException exception) {
      throw new UnknownConsumptionDomainException(domainText, exception);
    }
  }

  private static DomainConsumption empty(AiCallDomain domain) {
    return new DomainConsumption(
        domain.wire(), new ConsumptionTotals(0, 0, 0, BigDecimal.ZERO), 0, 0);
  }
}
