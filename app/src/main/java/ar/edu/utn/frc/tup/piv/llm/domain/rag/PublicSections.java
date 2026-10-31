package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Secciones de Cursos abiertas para todo el curso (aprobado 2026-10-22): el
 * agente responde en lugares públicos y solo cita material que cualquier
 * alumno puede ver. Una sección está abierta si está activa y visible, sus
 * restricciones se cumplen para cualquiera y lo mismo vale para cada padre;
 * las condiciones de grupo o prerrequisito dependen del alumno y la cierran,
 * igual que un operador desconocido (fail-closed). */
public final class PublicSections {
  /** Condición de fecha de Cursos, la única que no depende del alumno. */
  public static final String DATE = "DATE";
  /** Operador de Cursos que pide que se cumpla al menos una condición. */
  public static final String ANY = "ANY";
  /** Operador de Cursos que pide que se cumplan todas las condiciones. */
  public static final String ALL = "ALL";

  private PublicSections() { }

  /** @param id sección
   * @param parentId sección padre, o {@code null} si es de primer nivel
   * @param visible si Cursos la muestra a los alumnos
   * @param active si no está dada de baja
   * @param orderIndex posición u orden relativo, o {@code null} */
  public record Section(UUID id, UUID parentId, boolean visible, boolean active, Integer orderIndex) {
    /** Exige el id de la sección. */
    public Section {
      Objects.requireNonNull(id, "id es obligatorio");
    }

    /** Sin orden conocido.
     * @param idParam sección
     * @param parentParam sección padre, o {@code null}
     * @param visibleParam si Cursos la muestra a los alumnos
     * @param activeParam si no está dada de baja */
    public Section(UUID idParam, UUID parentParam, boolean visibleParam, boolean activeParam) {
      this(idParam, parentParam, visibleParam, activeParam, null);
    }
  }

  /** @param type DATE, GROUP o SECTION_COMPLETED
   * @param from apertura inclusiva, o {@code null}
   * @param until cierre exclusivo, o {@code null} */
  public record Condition(String type, Instant from, Instant until) { }

  /** @param operator ALL o ANY
   * @param conditions condiciones; vacía no restringe */
  public record Restriction(String operator, List<Condition> conditions) {
    /** Normaliza las condiciones nulas a vacías. */
    public Restriction {
      conditions = List.copyOf(Objects.requireNonNullElse(conditions, List.of()));
    }
  }

  /** @param sections secciones activas o no de la cohorte
   * @param restrictions restricción propia de cada sección que tenga una
   * @param now instante de la evaluación
   * @return ids de las secciones abiertas para todo el curso */
  public static Set<UUID> open(
      List<Section> sections, Map<UUID, Restriction> restrictions, Instant now) {
    Map<UUID, Section> byId = new HashMap<>();
    for (Section section : sections) {
      byId.put(section.id(), section);
    }
    Set<UUID> open = new HashSet<>();
    for (Section section : sections) {
      if (isOpen(section, byId, restrictions, now)) {
        open.add(section.id());
      }
    }
    return Set.copyOf(open);
  }

  private static boolean isOpen(
      Section start, Map<UUID, Section> byId, Map<UUID, Restriction> restrictions, Instant now) {
    Set<UUID> seen = new HashSet<>();
    Section current = start;
    while (current != null) {
      if (!seen.add(current.id()) || !current.active() || !current.visible()
          || !satisfiedByAnyone(restrictions.get(current.id()), now)) {
        return false;
      }
      if (current.parentId() == null) {
        return true;
      }
      // Un padre que Cursos no listó está dado de baja u oculto: cierra la
      // rama.
      current = byId.get(current.parentId());
    }
    return false;
  }

  /** @param restriction restricción de una sección, o {@code null}
   * @param now instante de la evaluación
   * @return si cualquier alumno la cumple ahora */
  static boolean satisfiedByAnyone(Restriction restriction, Instant now) {
    if (restriction == null || restriction.conditions().isEmpty()) {
      return true;
    }
    if (ANY.equalsIgnoreCase(restriction.operator())) {
      return restriction.conditions().stream().anyMatch(c -> openDate(c, now));
    }
    // Un operador que no conocemos no se adivina: la sección queda cerrada.
    return ALL.equalsIgnoreCase(restriction.operator())
        && restriction.conditions().stream().allMatch(c -> openDate(c, now));
  }

  private static boolean openDate(Condition condition, Instant now) {
    return DATE.equalsIgnoreCase(condition.type())
        && (condition.from() == null || !now.isBefore(condition.from()))
        && (condition.until() == null || now.isBefore(condition.until()));
  }
}
