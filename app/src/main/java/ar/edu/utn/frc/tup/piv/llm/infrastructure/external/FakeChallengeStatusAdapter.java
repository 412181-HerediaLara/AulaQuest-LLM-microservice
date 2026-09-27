package ar.edu.utn.frc.tup.piv.llm.infrastructure.external;

import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ChallengeStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ChallengeStatusPort;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Adaptador fake para consultar el estado de un desafío hasta que
 * practice-service confirme el contrato definitivo (REST o Kafka). */
// PENDIENTE: reemplazar por adapter real cuando practice-service confirme el
// contrato (ver T1 en tareas/ep-05/h03.md)
@Component
@Profile({"default", "dev", "test"})
public class FakeChallengeStatusAdapter implements ChallengeStatusPort {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(FakeChallengeStatusAdapter.class);

  /** Estado forzado por desafío, para pruebas que necesitan un desafío
   * cerrado/inexistente puntual. */
  private final Map<UUID, ChallengeStatus> overrides = new ConcurrentHashMap<>();
  /** Estado devuelto para cualquier desafío sin override explícito. */
  private volatile ChallengeStatus defaultStatus = ChallengeStatus.ABIERTO;
  /** Usado para contar consultas por estado resultante; opcional. */
  private final MeterRegistry meterRegistry;

  /** @param meterRegistryParam registro de métricas */
  public FakeChallengeStatusAdapter(@Autowired(required = false) MeterRegistry meterRegistryParam) {
    this.meterRegistry = meterRegistryParam;
  }

  /** Construye el adaptador sin registro de métricas. */
  public FakeChallengeStatusAdapter() {
    this(null);
  }

  /** Resuelve el estado del desafío: {@link ChallengeStatus#NO_EXISTE} si no se
   * pasó id, el override configurado con {@link #setStatus} si existe, o
   * {@link #defaultStatus} en su defecto. No hay puntos de extensión pensados
   * para subclases.
   * @param challengeId identificador del desafío a consultar
   * @return el estado resuelto para ese desafío */
  @Override
  public ChallengeStatus consultar(UUID challengeId) {
    ChallengeStatus result;
    if (challengeId == null) {
      result = ChallengeStatus.NO_EXISTE;
    } else {
      result = overrides.getOrDefault(challengeId, defaultStatus);
    }
    LOG.debug("ChallengeStatusPort.consultar challengeId={} -> status={}", challengeId, result);
    if (meterRegistry != null) {
      meterRegistry.counter("challenge.status.queries", "status", result.name()).increment();
    }
    return result;
  }

  /** Fuerza el estado devuelto para un desafío puntual. No hay puntos de
   * extensión pensados para subclases.
   * @param challengeId desafío a forzar
   * @param status estado a devolver para ese desafío */
  public void setStatus(UUID challengeId, ChallengeStatus status) {
    overrides.put(challengeId, status);
  }

  /** Cambia el estado devuelto para cualquier desafío sin override explícito.
   * No hay puntos de extensión pensados para subclases.
   * @param defaultStatusParam nuevo estado por defecto */
  public void setDefaultStatus(ChallengeStatus defaultStatusParam) {
    this.defaultStatus = defaultStatusParam;
  }

  /** Restablece los overrides y el estado por defecto a {@link
   * ChallengeStatus#ABIERTO}. No hay puntos de extensión pensados para
   * subclases. */
  public void clear() {
    overrides.clear();
    this.defaultStatus = ChallengeStatus.ABIERTO;
  }
}
