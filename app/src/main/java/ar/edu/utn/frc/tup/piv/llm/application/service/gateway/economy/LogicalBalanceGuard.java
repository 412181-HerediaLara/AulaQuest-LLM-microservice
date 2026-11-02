package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.LogicalBalanceFloorPort;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Protección opt-in sin cambiar las respuestas informativas del presupuesto. */
@Component
public final class LogicalBalanceGuard {
  /** Lectura dentro de la transacción del llamador. */
  private final LogicalBalanceFloorPort floors;
  /** Interruptor global; false conserva todo el recorrido anterior. */
  private final GatewayEconomicSettings settings;

  /** @param floorsParam compromisos canónicos
   * @param settingsParam activación */
  public LogicalBalanceGuard(LogicalBalanceFloorPort floorsParam, GatewayEconomicSettings settingsParam) {
    floors = floorsParam;
    settings = settingsParam;
  }

  /** @param course cohorte bloqueada
   * @return mínimos lógicos, o vacío sin tocar persistencia */
  public Map<UUID, BigDecimal> students(UUID course) {
    return settings.protection() ? floors.students(course) : Map.of();
  }

  /** Piso financiero del comando absoluto, independiente de nuevas admisiones.
   * No habilita cobro ni transforma estadísticas físicas en obligaciones.
   * @param course cohorte bloqueada
   * @return histórico conciliado, liquidaciones y reservas registradas */
  public Map<UUID, BigDecimal> recordedStudents(UUID course) {
    return floors.students(course);
  }

  /** @param course locked cohort
   * @return real uncovered source obligations, distinct from protected rights */
  public Map<UUID, BigDecimal> attributionExcess(UUID course) {
    return floors.attributionExcess(course);
  }

  /** @param course cohorte bloqueada
   * @return compromisos canónicos que el reparto no puede reasignar */
  public BigDecimal recordedCourse(UUID course) {
    return floors.course(course);
  }

  /** @param course cohorte bloqueada
   * @return capacidad comprometida del curso, o cero con flag OFF */
  public BigDecimal course(UUID course) {
    return settings.protection() ? floors.course(course) : BigDecimal.ZERO;
  }
}
