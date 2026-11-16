package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackUsagePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackUsagePort.Row;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Informe de solo lectura del uso del respaldo de una organización (ADR-032). */
@Service
public class FallbackUsageService {
  /** Lectura del ledger y del registro de llamadas. */
  private final FallbackUsagePort usage;

  /** @param usageParam lectura del uso del respaldo */
  public FallbackUsageService(FallbackUsagePort usageParam) {
    this.usage = usageParam;
  }

  /**
   * @param organizationId organización del request
   * @param function función a ver, o {@code null} para todas
   * @param from primer día de actividad del ledger, o {@code null}
   * @param to último día de actividad, inclusivo, o {@code null}
   * @return un renglón por curso, función y período, con cifras completas
   */
  public List<Row> report(UUID organizationId, ModelFunction function, LocalDate from, LocalDate to) {
    return usage.usage(organizationId,
        function == null ? null : function.name().toLowerCase(Locale.ROOT),
        from == null ? null : from.atStartOfDay().toInstant(ZoneOffset.UTC),
        to == null ? null : to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
  }
}
