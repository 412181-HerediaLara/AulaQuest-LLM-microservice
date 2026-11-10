package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyVersion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ReloadableSeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ActivePolicyPort;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Mantiene la política vigente de cada organización igual a la activa en
 * la base (MOD-H10a): quien lo programa lo llama cada 30 s. Sin política
 * activa rige el application.yml. Compara por igualdad y no por mayor:
 * volver atrás activa una versión menor. Sin Spring.
 */
public final class ActivePolicyReloader {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ActivePolicyReloader.class);

  /** Fuente de las versiones activas. */
  private final ActivePolicyPort source;
  /** Política que ven el router y el calibrador. */
  private final ReloadableSeverityClassifier target;
  /** Versión cargada en esta instancia, por organización. */
  private final Map<UUID, Long> loaded = new HashMap<>();

  /** @param sourceParam fuente de las versiones activas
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
   * @return true si cambió la política vigente de alguna organización */
  public synchronized boolean refresh() {
    Map<UUID, PolicyVersion> active;
    try {
      active = source.activeByOrganization();
    } catch (RuntimeException e) {
      LOG.warn("No se pudo leer la política activa; se conserva la vigente ({})", e.getClass().getSimpleName());
      return false;
    }
    boolean changed = false;
    for (Map.Entry<UUID, PolicyVersion> entry : active.entrySet()) {
      PolicyVersion version = entry.getValue();
      if (!Long.valueOf(version.version()).equals(loaded.get(entry.getKey()))) {
        target.replace(entry.getKey(), version.toClassifier());
        loaded.put(entry.getKey(), version.version());
        LOG.info("Política de moderación activa de la organización {}: versión {}", entry.getKey(),
            version.version());
        changed = true;
      }
    }
    for (UUID gone : loaded.keySet().stream().filter(id -> !active.containsKey(id)).toList()) {
      target.evict(gone);
      loaded.remove(gone);
      LOG.info("La organización {} ya no tiene política de moderación activa: rige la del application.yml", gone);
      changed = true;
    }
    return changed;
  }
}
