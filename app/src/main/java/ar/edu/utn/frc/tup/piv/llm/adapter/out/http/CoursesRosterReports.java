package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.CoursesRosterHttp.Fetched;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.CoursesRosterHttp.ReadScope;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.CoursesRosterHttp.Participant;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort.ReportDirectory;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort.Student;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/** Proyecciones de reportes con nombres que solo viven durante la lectura. */
final class CoursesRosterReports {
  /** Rol de alumnos devuelto por Cursos. */
  private static final String STUDENT_ROLE = "STUDENT";
  /** Estado activo de Cursos. */
  private static final String ACTIVE = "ACTIVE";
  /** Matrícula confirmada y vigente en la vista de participantes. */
  private static final String VALIDATED = "VALIDATED";

  /** Transporte autenticado con la organización. */
  private final CoursesRosterHttp transport;
  /** Consultas concurrentes compartidas solo mientras están en vuelo. */
  private final ConcurrentMap<ReadScope, FutureTask<Fetched>> inFlight = new ConcurrentHashMap<>();

  /** @param transportParam cliente de participantes y cohortes */
  CoursesRosterReports(CoursesRosterHttp transportParam) {
    transport = transportParam;
  }

  /** @param course cohorte autorizada
   * @param caller identidad de la consulta
   * @return roles y nombres de una sola lectura */
  ReportDirectory directory(UUID course, CallerIdentity caller) {
    var fetched = namedRoster(transport.scope(course), caller);
    var names = new HashMap<UUID, String>();
    for (var participant : fetched.directory()) {
      if (participant.fullName() != null && !participant.fullName().isBlank()) {
        names.put(participant.userId(), participant.fullName().trim());
      }
    }
    return new ReportDirectory(Map.copyOf(fetched.roles()), Map.copyOf(names));
  }

  /** @param course cohorte autorizada
   * @param caller identidad de la consulta
   * @return alumnos y vigencia de su matrícula */
  Map<UUID, Student> students(UUID course, CallerIdentity caller) {
    var scope = transport.scope(course);
    var fetched = namedRoster(scope, caller);
    if (fetched.directory().isEmpty()) {
      return Map.of();
    }
    var cohort = transport.cohort(scope, caller);
    boolean cohortActive = cohort != null && (ACTIVE.equalsIgnoreCase(cohort.status())
        || "ACTIVO".equalsIgnoreCase(cohort.status()));
    Set<UUID> staff = activeStaff(fetched);
    var students = new HashMap<UUID, Student>();
    for (var participant : fetched.directory()) {
      if (STUDENT_ROLE.equals(participant.role())) {
        addStudent(students, participant, cohortActive, staff);
      }
    }
    return students;
  }

  private static Set<UUID> activeStaff(Fetched fetched) {
    Set<UUID> staff = new HashSet<>();
    for (var participant : fetched.directory()) {
      if (!STUDENT_ROLE.equals(participant.role()) && ACTIVE.equals(participant.status())) {
        staff.add(participant.userId());
      }
    }
    return staff;
  }

  private static void addStudent(Map<UUID, Student> students, Participant participant,
      boolean cohortActive, Set<UUID> staff) {
    String name = participant.fullName() == null ? "" : participant.fullName().trim();
    UUID id = participant.userId();
    boolean active = cohortActive && VALIDATED.equals(participant.status()) && !staff.contains(id);
    students.merge(id, new Student(name, active), (previous, current) ->
        current.active() || !previous.active() ? current : previous);
  }

  private Fetched namedRoster(ReadScope scope, CallerIdentity caller) {
    var pending = new FutureTask<>(() -> readNamed(scope, caller));
    var shared = inFlight.putIfAbsent(scope, pending);
    if (shared != null) {
      return await(shared);
    }
    try {
      pending.run();
      return await(pending);
    } finally {
      inFlight.remove(scope, pending);
    }
  }

  private Fetched readNamed(ReadScope scope, CallerIdentity caller) {
    var fetched = transport.fetch(scope, caller, true, true);
    requireComplete(fetched.complete());
    return fetched;
  }

  private static Fetched await(FutureTask<Fetched> read) {
    try {
      return read.get();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw CatalogCodes.unavailable("Se interrumpió la lectura del padrón", CoursesRosterHttp.COURSES, interrupted);
    } catch (ExecutionException failed) {
      throw namedReadFailure(failed);
    }
  }

  private static RuntimeException namedReadFailure(ExecutionException failed) {
    return failed.getCause() instanceof RuntimeException cause ? cause
        : CatalogCodes.unavailable("Falló la lectura del padrón", CoursesRosterHttp.COURSES, failed);
  }

  /** @param complete si Cursos devolvió el padrón entero */
  static void requireComplete(boolean complete) {
    if (!complete) {
      throw CatalogCodes.unavailable("Courses no devolvió el padrón completo", CoursesRosterHttp.COURSES, null);
    }
  }

}
