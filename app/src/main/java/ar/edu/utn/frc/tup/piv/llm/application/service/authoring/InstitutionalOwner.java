package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.UUID;

/**
 * Dueño de lo que el admin arma para su institución: trabajos, bloqueo y
 *     gasto de IA. Es la organización de la llamada, que ocupa el lugar del
 *     curso en esas filas; ningún curso real usa el id de una organización.
 *     Reemplaza al curso simbólico de plataforma.
 */
public final class InstitutionalOwner {
  private InstitutionalOwner() {
  }

  /** @return la organización de la llamada
   * @throws OrganizationScopeContext.OrganizationScopeUnavailableException si no hay */
  public static UUID current() {
    return OrganizationScopeContext.current()
        .orElseThrow(OrganizationScopeContext.OrganizationScopeUnavailableException::new);
  }

  /** @param courseCohortId curso-cohorte de una fila o pedido
   * @return si es el alcance institucional de la organización de la llamada */
  public static boolean is(UUID courseCohortId) {
    return courseCohortId != null
        && OrganizationScopeContext.current().filter(courseCohortId::equals).isPresent();
  }
}
