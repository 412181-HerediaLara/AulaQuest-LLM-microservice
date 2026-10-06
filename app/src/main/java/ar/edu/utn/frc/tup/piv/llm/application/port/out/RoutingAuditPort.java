package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent;

/** Persistencia de una operación de routing ya finalizada. */
public interface RoutingAuditPort {
  /** @param event historia cerrada y sin contenido sensible */
  void record(RoutingAuditEvent event);
}
