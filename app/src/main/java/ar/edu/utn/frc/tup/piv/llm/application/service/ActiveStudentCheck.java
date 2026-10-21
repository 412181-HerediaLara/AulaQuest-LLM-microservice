package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

/** Comprueba contra Courses que cada destinatario sea alumno activo del curso.
 * Courses solo responde de a un usuario, así que un reparto masivo consulta en
 * paralelo con un tope, en vez de en serie. Ante varias fallas gana la del
 * primer alumno de la lista, igual que al consultar de a uno. */
final class ActiveStudentCheck {
  /** Consultas simultáneas a Courses, como máximo, por pedido. */
  static final int MAX_PARALLEL = 8;

  /** Membresía de cursos, de la que es dueño courses-service. */
  private final CourseMembershipPort memberships;

  /** @param membershipsParam membresía de cursos */
  ActiveStudentCheck(CourseMembershipPort membershipsParam) {
    this.memberships = membershipsParam;
  }

  /** @param course curso-cohorte
   * @param studentId destinatario
   * @param actor quien pide, para la trazabilidad hacia Courses
   * @throws CodedException 403 si no es alumno activo del curso */
  void require(UUID course, UUID studentId, CallerIdentity actor) {
    if (!memberships.membership(course, studentId, actor).isActiveStudent()) {
      throw new CodedException(
          CatalogCodes.LLM_STUDENT_NOT_ACTIVE,
          "El destinatario no es un alumno activo del curso",
          Map.of("courseId", course.toString(), "studentId", studentId.toString()));
    }
  }

  /** @param course curso-cohorte
   * @param studentIds destinatarios, sin repetidos
   * @param actor quien pide, para la trazabilidad hacia Courses
   * @throws CodedException 403 si alguno no es alumno activo, 503 si
   *     Courses falla */
  void requireAll(UUID course, List<UUID> studentIds, CallerIdentity actor) {
    Semaphore slots = new Semaphore(MAX_PARALLEL);
    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<RuntimeException>> checks = new ArrayList<>(studentIds.size());
      for (UUID studentId : studentIds) {
        checks.add(pool.submit(() -> checkWithin(slots, course, studentId, actor)));
      }
      try {
        // En orden: ante varias fallas gana la del primer alumno de la lista.
        for (Future<RuntimeException> check : checks) {
          RuntimeException rejection = await(check);
          if (rejection != null) {
            throw rejection;
          }
        }
      } finally {
        // Si uno falla, el pedido ya está rechazado: las demás no hacen falta.
        checks.forEach(check -> check.cancel(true));
      }
    }
  }

  // Devuelve el rechazo en vez de lanzarlo, para relanzarlo tal cual (403 o
  // 503 de Courses) desde el hilo del pedido.
  private RuntimeException checkWithin(
      Semaphore slots, UUID course, UUID studentId, CallerIdentity actor)
      throws InterruptedException {
    slots.acquire();
    try {
      require(course, studentId, actor);
      return null;
    } catch (RuntimeException rejection) {
      return rejection;
    } finally {
      slots.release();
    }
  }

  private static RuntimeException await(Future<RuntimeException> check) {
    try {
      return check.get();
    } catch (ExecutionException failed) {
      throw unavailable(failed);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw unavailable(interrupted);
    }
  }

  private static CodedException unavailable(Throwable cause) {
    return CatalogCodes.unavailable(
        "No se pudo verificar la membresía en Courses", "courses", cause);
  }
}
