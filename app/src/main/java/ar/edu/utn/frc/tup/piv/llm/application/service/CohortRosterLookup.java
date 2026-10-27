package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

/** Lee el roster de varias cohortes en Courses en paralelo, con un tope, en vez
 * de en serie: la vista de consumo por usuario necesita el de todas las cohortes
 * con consumo antes de contar y paginar. Ante varias fallas gana la de la
 * primera cohorte, igual que al leer de a una. */
final class CohortRosterLookup {
  /** Lecturas simultáneas a Courses, como máximo, por pedido. */
  static final int MAX_PARALLEL = 8;

  /** Rol de cada participante, de la que es dueño courses-service. */
  private final CourseRosterPort roster;

  /** @param rosterParam roles de cada cohorte, de Cursos */
  CohortRosterLookup(CourseRosterPort rosterParam) {
    this.roster = rosterParam;
  }

  /** @param courses cohortes a leer, sin repetidos
   * @param actor quien pide, para la trazabilidad hacia Courses
   * @return rol de cada usuario, por cohorte
   * @throws CodedException 503 si Courses falla */
  Map<UUID, Map<UUID, String>> rolesOf(Collection<UUID> courses, CallerIdentity actor) {
    Map<UUID, Map<UUID, String>> rosters = new HashMap<>();
    Semaphore slots = new Semaphore(MAX_PARALLEL);
    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      Map<UUID, Future<Lookup>> lookups = new LinkedHashMap<>();
      for (UUID course : courses) {
        lookups.put(course, pool.submit(() -> readWithin(slots, course, actor)));
      }
      try {
        // En orden: ante varias fallas gana la de la primera cohorte.
        for (Map.Entry<UUID, Future<Lookup>> entry : lookups.entrySet()) {
          Lookup lookup = await(entry.getValue());
          if (lookup.failure() != null) {
            throw lookup.failure();
          }
          rosters.put(entry.getKey(), lookup.roles());
        }
      } finally {
        // Si una falla, el pedido ya está rechazado: las demás no hacen falta.
        lookups.values().forEach(lookup -> lookup.cancel(true));
      }
    }
    return rosters;
  }

  // Devuelve la falla en vez de lanzarla, para relanzarla tal cual (503 de
  // Courses) desde el hilo del pedido.
  private Lookup readWithin(Semaphore slots, UUID course, CallerIdentity actor)
      throws InterruptedException {
    slots.acquire();
    try {
      return new Lookup(roster.rolesOf(course, actor), null);
    } catch (RuntimeException failure) {
      return new Lookup(null, failure);
    } finally {
      slots.release();
    }
  }

  private static Lookup await(Future<Lookup> lookup) {
    try {
      return lookup.get();
    } catch (ExecutionException failed) {
      throw unavailable(failed);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw unavailable(interrupted);
    }
  }

  private static CodedException unavailable(Throwable cause) {
    return CatalogCodes.unavailable("Courses no está disponible", "courses", cause);
  }

  /** @param roles rol de cada usuario, si la lectura terminó bien
   * @param failure falla de Courses, si no */
  private record Lookup(Map<UUID, String> roles, RuntimeException failure) { }
}
