package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyVersion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ReloadableSeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ActivePolicyPort;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Mantiene la política vigente de esta instancia igual a la activa en la base
 * (MOD-H10a): quien lo programa lo llama cada 30 s. Si la base falla o todavía
 * no hay versión activa, conserva lo que rige (el application.yml al arrancar).
 * Compara por igualdad y no por mayor: volver atrás activa una versión menor.
 * Sin Spring. */
public final class ActivePolicyReloader {

  /** Versión que todavía no se cargó. */
  private static final long NONE = 0;
  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ActivePolicyReloader.class);

  /** Fuente de la versión activa. */
  private final ActivePolicyPort source;
  /** Política que ven el router y el calibrador. */
  private final ReloadableSeverityClassifier target;
  /** Versión cargada en esta instancia. */
  private final AtomicLong loaded = new AtomicLong(NONE);

  /** @param sourceParam fuente de la versión activa
   * @param targetParam política recargable que usa el servicio
   * @throws IllegalArgumentException si falta alguno */
  public ActivePolicyReloader(ActivePolicyPort sourceParam, ReloadableSeverityClassifier targetParam) {
    if (sourceParam == null || targetParam == null) {
      throw new IllegalArgumentException("source y target son obligatorios");
    }
    this.source = sourceParam;
    this.target = targetParam;
  }

  /** No pensado para extensión.
   * @return true si cambió la política vigente */
  public boolean refresh() {
    Optional<PolicyVersion> active;
    try {
      active = source.active();
    } catch (RuntimeException e) {
      LOG.warn("No se pudo leer la política activa; se conserva la vigente ({})", e.getClass().getSimpleName());
      return false;
    }
    if (active.isEmpty() || active.get().version() == loaded.get()) {
      return false;
    }
    target.replace(active.get().toClassifier());
    loaded.set(active.get().version());
    LOG.info("Política de moderación activa: versión {}", active.get().version());
    return true;
  }
}
