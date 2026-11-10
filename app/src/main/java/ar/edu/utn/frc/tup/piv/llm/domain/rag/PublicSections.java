package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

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
  /** Condición de Cursos que pide pertenecer a un grupo de la cohorte. */
  public static final String GROUP = "GROUP";
  /** Sin cumplir la restricción, Cursos le muestra la sección bloqueada. */
  public static final String LOCKED = "LOCKED";

  private PublicSections() { }

  /** @param id sección
   * @param parentId sección padre, o {@code null} si es de primer nivel
   * @param visible si Cursos la muestra a los alumnos
   * @param active si no está dada de baja
   * @param orderIndex posición u orden relativo, o {@code null}
   * @param title título que ve el alumno, o {@code null} */
  public record Section(
      UUID id, UUID parentId, boolean visible, boolean active, Integer orderIndex, String title) {
    /** Exige el id de la sección. */
    public Section {
      Objects.requireNonNull(id, "id es obligatorio");
    }

    /** Sin título conocido.
     * @param idParam sección
     * @param parentParam sección padre, o {@code null}
     * @param visibleParam si Cursos la muestra a los alumnos
     * @param activeParam si no está dada de baja
     * @param orderParam posición u orden relativo, o {@code null} */
    public Section(UUID idParam, UUID parentParam, boolean visibleParam, boolean activeParam, Integer orderParam) {
      this(idParam, parentParam, visibleParam, activeParam, orderParam, null);
    }

    /** Sin orden conocido.
     * @param idParam sección
     * @param parentParam sección padre, o {@code null}
     * @param visibleParam si Cursos la muestra a los alumnos
     * @param activeParam si no está dada de baja */
    public Section(UUID idParam, UUID parentParam, boolean visibleParam, boolean activeParam) {
      this(idParam, parentParam, visibleParam, activeParam, null, null);
    }
  }

  /** @param type DATE, GROUP o SECTION_COMPLETED
   * @param from apertura inclusiva, o {@code null}
   * @param until cierre exclusivo, o {@code null}
   * @param groupId grupo que pide una condición GROUP, o {@code null} */
  public record Condition(String type, Instant from, Instant until, UUID groupId) {
    /** Sin grupo: fecha o prerrequisito.
     * @param typeParam tipo de condición
     * @param fromParam apertura inclusiva, o {@code null}
     * @param untilParam cierre exclusivo, o {@code null} */
    public Condition(String typeParam, Instant fromParam, Instant untilParam) {
      this(typeParam, fromParam, untilParam, null);
    }
  }

  /** @param operator ALL o ANY
   * @param conditions condiciones; vacía no restringe
   * @param onUnmet HIDDEN o LOCKED: si sin cumplirla el alumno la ve
   *     bloqueada o no la ve, o {@code null} si Cursos no lo informó */
  public record Restriction(String operator, List<Condition> conditions, String onUnmet) {
    /** Normaliza las condiciones nulas a vacías. */
    public Restriction {
      conditions = List.copyOf(Objects.requireNonNullElse(conditions, List.of()));
    }

    /** Sin saber cómo la muestra Cursos sin cumplirla.
     * @param operatorParam ALL o ANY
     * @param conditionsParam condiciones; vacía no restringe */
    public Restriction(String operatorParam, List<Condition> conditionsParam) {
      this(operatorParam, conditionsParam, null);
    }

    /** @return si sin cumplirla el alumno ve la sección bloqueada; ante la
     *     duda, no la ve */
    public boolean shownLocked() {
      return LOCKED.equalsIgnoreCase(onUnmet);
    }
  }

  /** @param sections secciones activas o no de la cohorte
   * @param restrictions restricción propia de cada sección que tenga una
   * @param now instante de la evaluación
   * @return ids de las secciones abiertas para todo el curso */
  public static Set<UUID> open(
      List<Section> sections, Map<UUID, Restriction> restrictions, Instant now) {
    return open(sections, restrictions, condition -> openDate(condition, now));
  }

  /** Secciones abiertas con una regla de condiciones dada: la sección y cada
   * padre tienen que estar activos, visibles y con su restricción cumplida.
   * @param sections secciones activas o no de la cohorte
   * @param restrictions restricción propia de cada sección que tenga una
   * @param met si una condición se cumple; lo que no sabe evaluar, no se cumple
   * @return ids de las secciones abiertas */
  static Set<UUID> open(
      List<Section> sections, Map<UUID, Restriction> restrictions, Predicate<Condition> met) {
    Map<UUID, Section> byId = new HashMap<>();
    for (Section section : sections) {
      byId.put(section.id(), section);
    }
    Set<UUID> open = new HashSet<>();
    for (Section section : sections) {
      if (isOpen(section, byId, restrictions, met)) {
        open.add(section.id());
      }
    }
    return Set.copyOf(open);
  }

  private static boolean isOpen(
      Section start, Map<UUID, Section> byId, Map<UUID, Restriction> restrictions, Predicate<Condition> met) {
    Set<UUID> seen = new HashSet<>();
    Section current = start;
    while (current != null) {
      if (!seen.add(current.id()) || !current.active() || !current.visible()
          || !satisfied(restrictions.get(current.id()), met)) {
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

  /** Secciones con la ventana de fechas vencida, propia o de un padre. Una
   * ventana futura, grupo, prerrequisito u operador desconocido no cuentan.
   * @param sections secciones activas o no de la cohorte
   * @param restrictions restricción propia de cada sección que tenga una
   * @param now instante de la evaluación
   * @return ids de las secciones con la ventana de fechas vencida */
  public static Set<UUID> expired(
      List<Section> sections, Map<UUID, Restriction> restrictions, Instant now) {
    Map<UUID, Section> byId = new HashMap<>();
    for (Section section : sections) {
      byId.put(section.id(), section);
    }
    Set<UUID> expired = new HashSet<>();
    Set<UUID> seen = new HashSet<>();
    for (Section section : sections) {
      seen.clear();
      if (branchEnded(section, byId, restrictions, seen, now)) {
        expired.add(section.id());
      }
    }
    return Set.copyOf(expired);
  }

  private static boolean branchEnded(Section start, Map<UUID, Section> byId,
      Map<UUID, Restriction> restrictions, Set<UUID> seen, Instant now) {
    Section current = start;
    while (current != null && seen.add(current.id())) {
      if (dateEnded(restrictions.get(current.id()), now)) {
        return true;
      }
      if (current.parentId() == null) {
        return false;
      }
      current = byId.get(current.parentId());
    }
    return false;
  }

  /** @param restriction restricción de una sección, o {@code null}
   * @param now instante de la evaluación
   * @return si por fechas ya no puede cumplirse: con ALL basta una fecha
   *     vencida; con ANY tienen que ser todas fechas y todas vencidas */
  private static boolean dateEnded(Restriction restriction, Instant now) {
    if (restriction == null || restriction.conditions().isEmpty()) {
      return false;
    }
    if (ALL.equalsIgnoreCase(restriction.operator())) {
      return restriction.conditions().stream().anyMatch(condition -> endedDate(condition, now));
    }
    return ANY.equalsIgnoreCase(restriction.operator())
        && restriction.conditions().stream().allMatch(condition -> endedDate(condition, now));
  }

  private static boolean endedDate(Condition condition, Instant now) {
    return DATE.equalsIgnoreCase(condition.type())
        && condition.until() != null && !now.isBefore(condition.until());
  }

  /** @param restriction restricción de una sección, o {@code null}
   * @param now instante de la evaluación
   * @return si cualquier alumno la cumple ahora */
  static boolean satisfiedByAnyone(Restriction restriction, Instant now) {
    return satisfied(restriction, condition -> openDate(condition, now));
  }

  private static boolean satisfied(Restriction restriction, Predicate<Condition> met) {
    if (restriction == null || restriction.conditions().isEmpty()) {
      return true;
    }
    if (ANY.equalsIgnoreCase(restriction.operator())) {
      return restriction.conditions().stream().anyMatch(met);
    }
    // Un operador que no conocemos no se adivina: la sección queda cerrada.
    return ALL.equalsIgnoreCase(restriction.operator())
        && restriction.conditions().stream().allMatch(met);
  }

  /** @param condition condición de una restricción
   * @param now instante de la evaluación
   * @return si es una condición de fecha abierta en ese instante */
  static boolean openDate(Condition condition, Instant now) {
    return DATE.equalsIgnoreCase(condition.type())
        && (condition.from() == null || !now.isBefore(condition.from()))
        && (condition.until() == null || now.isBefore(condition.until()));
  }
}
