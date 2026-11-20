package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminEventPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Publicación que no hace nada: rige con los eventos apagados (por defecto),
 * hasta que el contrato con Backoffice quede acordado. La auditoría local se
 * escribe igual. */
@Component
@ConditionalOnProperty(prefix = "llm.credentials.audit-events", name = "enabled",
    havingValue = "false", matchIfMissing = true)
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
}
