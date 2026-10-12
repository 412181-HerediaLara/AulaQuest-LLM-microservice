package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Programa el recargador de la política activa (MOD-H10a): una vez al
 * arrancar, para que una instancia nueva no atienda con el application.yml
 * mientras otra política rige, y después cada
 * {@code llm.moderation.policy.refresh-delay-ms} (30 s por defecto). Con
 * {@code llm.moderation.policy.refresh-enabled=false} no existe. */
@Component
@ConditionalOnProperty(
    name = "llm.moderation.policy.refresh-enabled", havingValue = "true", matchIfMissing = true)
public class ActivePolicyRefreshJob {

  /** Recargador de la política activa. */
  private final ActivePolicyReloader reloader;

  /** @param reloaderParam recargador de la política activa */
  public ActivePolicyRefreshJob(ActivePolicyReloader reloaderParam) {
    this.reloader = reloaderParam;
  }

  /** Carga la política activa apenas la aplicación está lista. No pensado
   * para extensión. */
  @EventListener(ApplicationReadyEvent.class)
  public void loadAtStartup() {
    reloader.refresh();
  }

  /** Toma la política activa si cambió. La primera pasada espera un intervalo:
   * al arrancar ya la cargó {@link #loadAtStartup}. */
  @Scheduled(
      initialDelayString = "${llm.moderation.policy.refresh-delay-ms:30000}",
      fixedDelayString = "${llm.moderation.policy.refresh-delay-ms:30000}")
  public void refresh() {
    reloader.refresh();
  }
}
