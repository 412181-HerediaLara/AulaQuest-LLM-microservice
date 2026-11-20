package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminEventPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.NoneNestedConditions;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;

/** Publicación que no hace nada: rige con los eventos apagados (por defecto),
 * hasta que el contrato con Backoffice quede acordado. La auditoría local se
 * escribe igual. */
@Component
@Conditional(NoOpProviderAdminEvents.EventsNotEnabled.class)
public class NoOpProviderAdminEvents implements ProviderAdminEventPort {
  /** Sin dependencias: no hace nada. */
  NoOpProviderAdminEvents() {
    // Sin estado que inicializar.
  }

  /** {@inheritDoc} */
  @Override
  public boolean publish(ProviderAdminFact fact) {
    // Eventos apagados: no se encola nada.
    return false;
  }

  // Es el complemento exacto de la condición del adaptador del outbox: con
  // cualquier valor que no sea "true" (1, yes, on, vacío) rige este, así el
  // puerto siempre tiene una sola implementación y el servicio levanta.
  /** Rige siempre que el flag no esté en {@code true}. */
  static final class EventsNotEnabled extends NoneNestedConditions {
    /** Se evalúa al leer la configuración, antes de registrar beans. */
    EventsNotEnabled() {
      super(ConfigurationPhase.PARSE_CONFIGURATION);
    }

    /** La misma condición que enciende el adaptador del outbox. */
    @ConditionalOnProperty(prefix = "llm.credentials.audit-events", name = "enabled", havingValue = "true")
    static final class EventsEnabled {
      /** Solo lleva la condición. */
      private EventsEnabled() {
        // Sin estado.
      }
    }
  }
}
