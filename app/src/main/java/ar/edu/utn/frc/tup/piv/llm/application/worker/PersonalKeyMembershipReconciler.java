package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyMembershipPort.Enabled;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Cada noche revisa la membresía del dueño de cada activación habilitada y
 * apaga la de quien ya no es docente con escritura: respaldo del listener por
 * si se pierde un evento. Si Cursos no responde no desactiva nada. */
@Component
@ConditionalOnProperty(prefix = "llm.personal-keys.membership-reconciler", name = "enabled",
    havingValue = "true", matchIfMissing = true)
public class PersonalKeyMembershipReconciler {
  /** Causa de la baja. */
  static final String CAUSE_MEMBERSHIP_LOST = "MEMBERSHIP_LOST";
  /** Servicio que firma la consulta. */
  private static final String SERVICE_ID = "llm-service";
  /** Logger. */
  private static final Logger LOG = LoggerFactory.getLogger(PersonalKeyMembershipReconciler.class);

  /** Activaciones de la key personal. */
  private final PersonalKeyMembershipPort activations;
  /** Membresía en Cursos. */
  private final CourseMembershipPort membership;
  /** Scope de organización del hilo. */
  private final OrganizationScopeContext organizationScope;

  /** @param activationsParam activaciones de la key personal
   * @param membershipParam membresía en Cursos
   * @param organizationScopeParam scope de organización del hilo */
  public PersonalKeyMembershipReconciler(PersonalKeyMembershipPort activationsParam,
      CourseMembershipPort membershipParam, OrganizationScopeContext organizationScopeParam) {
    this.activations = activationsParam;
    this.membership = membershipParam;
    this.organizationScope = organizationScopeParam;
  }

  /** Corrida nocturna; un error no corta el scheduler. */
  @Scheduled(cron = "${llm.personal-keys.membership-reconciler.cron:0 30 3 * * *}")
  public void run() {
    try {
      LOG.info("Reconciliación de membresías de keys personales: {} desactivadas", reconcile());
    } catch (RuntimeException failure) {
      LOG.error("Falló la reconciliación de membresías de keys personales", failure);
    }
  }

  /** @return cuántas activaciones desactivó */
  public int reconcile() {
    int closed = 0;
    for (Enabled activation : activations.listEnabled()) {
      try (var ignored = organizationScope.bindOrganization(activation.organization())) {
        if (lostWrite(activation) && activations.deactivateEnabled(activation.id(), CAUSE_MEMBERSHIP_LOST)) {
          closed++;
        }
      } catch (RuntimeException failure) {
        LOG.warn("No se pudo reconciliar la activación [course_cohort_id={}]: {}", activation.course(),
            failure.getClass().getSimpleName());
      }
    }
    return closed;
  }

  // Cursos dice que no pertenece (403/404) o que no puede escribir; otra falla
  // (Cursos caído, sin organización) sale como excepción y no desactiva.
  private boolean lostWrite(Enabled activation) {
    var caller = new CallerIdentity(SERVICE_ID, null, UUID.randomUUID().toString(), null);
    try {
      return !membership.membership(activation.course(), activation.owner(), caller).canMutate();
    } catch (CodedException denied) {
      if (CatalogCodes.FORBIDDEN.equals(denied.code())) {
        return true;
      }
      throw denied;
    }
  }
}
