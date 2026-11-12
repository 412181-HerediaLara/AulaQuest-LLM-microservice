package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tabla de verdad de hoy (fase 1b del plan de modos por función): para cada llamada que decide entre key personal,
 * modelo de la organización y {@code enabled}, qué sirve según la activación, el {@code enabled} global de la función
 * y el override del curso. La fija el código actual y el resolver tiene que respetarla. */
public final class PolicyTruthTable {
  /** Modelo de la key personal; se distingue del de la organización por el nombre. */
  public static final String PERSONAL_MODEL = "teacher-model";
  /** Modelo asignado a la función en la organización. */
  public static final String ORG_MODEL = "org-model";
  /** Key personal de las activaciones del fixture. */
  public static final UUID CREDENTIAL = UUID.randomUUID();
  /** Dueño de la key personal. */
  public static final UUID TEACHER = UUID.randomUUID();

  private PolicyTruthTable() { }

  /** Estado de la activación de la key del docente. */
  public enum Key {
    /** Activada y usable. */
    PRESENT,
    /** Sin activación en el curso. */
    ABSENT,
    /** Activada pero suspendida (saldo o fallas seguidas). */
    SUSPENDED
  }

  /** {@code course_function_model_config} del curso. */
  public enum CourseOverride {
    /** El curso no personalizó la función: rige la global. */
    NONE,
    /** El curso la personalizó y está habilitada. */
    ENABLED,
    /** El curso la personalizó y está deshabilitada. */
    DISABLED
  }

  /** Quién sirvió la llamada. */
  public enum Served {
    /** El modelo de la key del docente. */
    PERSONAL,
    /** El modelo de la organización. */
    ORGANIZATION,
    /** La función se cortó. */
    REFUSED
  }

  /** @param key estado de la activación
   * @param globalEnabled {@code function_model_config.enabled}
   * @param override {@code course_function_model_config.enabled} */
  public record Case(Key key, boolean globalEnabled, CourseOverride override) {
    /** @return si la función está habilitada para el curso (el override manda sobre la global) */
    public boolean enabled() {
      return override == CourseOverride.NONE ? globalEnabled : override == CourseOverride.ENABLED;
    }

    /** @return qué sirve hoy; {@code personalBeforeEnabled} es verdadero si la key personal se prueba antes que
     *     {@code enabled} (todas las rutas salvo la cadena del tutor) */
    public Served expected(boolean personalBeforeEnabled) {
      if (key == Key.PRESENT && (personalBeforeEnabled || enabled())) {
        return Served.PERSONAL;
      }
      return enabled() ? Served.ORGANIZATION : Served.REFUSED;
    }

    @Override
    public String toString() {
      return "key=" + key + ",global=" + globalEnabled + ",override=" + override;
    }
  }

  /** @return las 18 combinaciones de activación, global y override */
  public static List<Case> cases() {
    var all = new ArrayList<Case>();
    for (Key key : Key.values()) {
      for (boolean global : new boolean[] {true, false}) {
        for (CourseOverride override : CourseOverride.values()) {
          all.add(new Case(key, global, override));
        }
      }
    }
    return all;
  }

  /** @param activation estado de la activación
   * @param use uso que se activa
   * @param course curso
   * @return el enrutador real de la key personal, con puertos dobles que reproducen la activación */
  public static PersonalKeyRouting routing(Key activation, PersonalKeyUse use, UUID course) {
    var activations = mock(PersonalKeyActivationPort.class);
    if (activation != Key.ABSENT) {
      var model = new Model(new ModelDeploymentSummary(UUID.randomUUID(), "fake", PERSONAL_MODEL, "1", "ENABLED"),
          false, CREDENTIAL, "Mi key", "ACTIVE", TEACHER);
      when(activations.find(eq(course), eq(use), any()))
          .thenReturn(Optional.of(new Activation(TEACHER, course, use, model, Instant.now())));
    }
    var organization = mock(PersonalKeyOrganization.class);
    when(organization.credentialInCourseOrganization(any(), any())).thenReturn(true);
    var routing = new PersonalKeyRouting(activations, organization);
    var availability = mock(CredentialEconomicAvailability.class);
    when(availability.permitsPersonal(any())).thenReturn(activation != Key.SUSPENDED);
    routing.setAvailability(availability);
    var equivalence = mock(EvaluatorModelEquivalence.class);
    when(equivalence.sameAsActive(any(), any())).thenReturn(true);
    routing.setEquivalence(equivalence);
    // Sin filas de política: el resolver pasa por la política y tiene que dar lo mismo que sin ella.
    when(organization.organizationOfCourse(any())).thenReturn(Optional.of(UUID.randomUUID()));
    routing.setPolicies(new FunctionPolicyContext(mock(FunctionPolicyPort.class), organization,
        mock(FallbackSpendPort.class), mock(ModelDeploymentPort.class), Clock.systemUTC()));
    return routing;
  }
}
