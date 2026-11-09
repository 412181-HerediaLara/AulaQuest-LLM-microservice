package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyOverridePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyOverridePort.PersonalOverride;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Pasa a la key del sistema las asignaciones de curso con una key personal,
 * de antes de la decisión del 2026-10-21; al arrancar e idempotente. El
 * principal vuelve a lo global y el docente conserva su key en el tutor o en
 * su generador; un respaldo o un evaluador anterior se quitan; una asignación
 * global solo se avisa en el log para que la corrija un ADMIN. */
@Component
@ConditionalOnProperty(prefix = "llm.personal-keys.cleanup-overrides", name = "enabled", havingValue = "true",
    matchIfMissing = true)
public class PersonalKeyOverrideCleanup {
  /** Tipo de modelo que no responde texto. */
  private static final String EMBEDDING = "embedding";
  /** Función del tutor, la única que se conserva como tutor. */
  private static final String TUTOR = "tutor";
  /** Registro de lo que se pasó a la key del sistema, sin datos de keys. */
  private static final Logger LOG = LoggerFactory.getLogger(PersonalKeyOverrideCleanup.class);

  /** Asignaciones con keys personales. */
  private final PersonalKeyOverridePort overrides;
  /** Vuelve a lo global con la recalibración del evaluador. */
  private final CourseModelAssignmentService courses;
  /** Activaciones de la key personal por curso. */
  private final PersonalKeyActivationPort activations;

  /** Organización del curso de cada asignación mientras se limpia. */
  private final RowOrganizationScope rows;

  /** @param overridesParam asignaciones con keys personales
   * @param coursesParam asignaciones por curso
   * @param activationsParam activaciones por curso
   * @param rowsParam organización del curso de cada asignación */
  public PersonalKeyOverrideCleanup(PersonalKeyOverridePort overridesParam, CourseModelAssignmentService coursesParam,
      PersonalKeyActivationPort activationsParam, RowOrganizationScope rowsParam) {
    this.overrides = overridesParam;
    this.courses = coursesParam;
    this.activations = activationsParam;
    this.rows = rowsParam;
  }

  // Corre en el ApplicationReadyEvent: una excepción que se escape apaga el
  // servicio. Lo que falla se loguea y se reintenta en el próximo arranque.
  /** @return cuántas asignaciones de curso pasaron a la key del sistema */
  @EventListener(ApplicationReadyEvent.class)
  public int clean() {
    List<PersonalOverride> pending;
    try {
      pending = overrides.find();
    } catch (RuntimeException failure) {
      LOG.error("No se pudieron buscar las asignaciones de curso con key personal; se reintenta al próximo arranque", failure);
      return 0;
    }
    int cleaned = 0;
    for (PersonalOverride found : pending) {
      try {
        // Corre al arrancar, sin request: cada curso se limpia en su organización.
        if (found.course() == null ? clean(found) : rows.call(null, found.course(), () -> clean(found))) {
          cleaned++;
        }
      } catch (RuntimeException failure) {
        LOG.error("No se pudo pasar a la key del sistema la función {} del curso {}; se reintenta al próximo arranque",
            found.function(), found.course(), failure);
      }
    }
    if (cleaned > 0) {
      LOG.info("Asignaciones de curso con key personal pasadas a la key del sistema: {}", cleaned);
    }
    return cleaned;
  }

  private boolean clean(PersonalOverride found) {
    return switch (found.place()) {
      case COURSE_PRINCIPAL -> {
        courses.reset(found.course(), ModelFunction.valueOf(found.function().toUpperCase(Locale.ROOT)));
        keepForTeacher(found);
        yield true;
      }
      case COURSE_PREVIOUS -> overrides.clearPrevious(found.course(), found.function());
      case COURSE_BACKUP -> {
        boolean removed = overrides.deleteBackup(found.course(), found.function(), found.deploymentId());
        keepGenerator(found);
        yield removed;
      }
      case GLOBAL -> {
        LOG.error("La función global {} usa un modelo de la key personal de un docente: un ADMIN tiene que"
            + " asignarle un modelo de la plataforma", found.function());
        yield false;
      }
    };
  }

  // El docente sigue usando su key donde ahora se permite, sin pisar lo que ya
  // eligió: si era el principal del tutor, en el tutor; si no, en su generador.
  private void keepForTeacher(PersonalOverride found) {
    if (TUTOR.equals(found.function())) {
      if (activations.find(found.course(), PersonalKeyUse.TUTOR, null).isEmpty()) {
        activations.put(found.owner(), found.course(), PersonalKeyUse.TUTOR, found.deploymentId());
      }
      return;
    }
    keepGenerator(found);
  }

  // Un respaldo no se promueve a tutor principal: queda solo para el generador.
  private void keepGenerator(PersonalOverride found) {
    if (!EMBEDDING.equals(found.kind()) && activations.find(found.course(), PersonalKeyUse.GENERATOR, found.owner()).isEmpty()) {
      activations.put(found.owner(), found.course(), PersonalKeyUse.GENERATOR, found.deploymentId());
    }
  }
}
