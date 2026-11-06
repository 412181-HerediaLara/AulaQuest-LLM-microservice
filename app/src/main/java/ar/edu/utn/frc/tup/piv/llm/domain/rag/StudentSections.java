package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

// Un prerrequisito (completar otra sección) o un operador desconocido no se
// puede saber desde llm y deja la sección cerrada: el alumno puede ver menos
// material del que tiene, nunca más.
/** Secciones de Cursos que un alumno tiene disponibles para ver, para el chat
 * del agente: ella y cada padre activos y visibles, y su restricción cumplida
 * para el alumno (fechas y grupos). */
public final class StudentSections {
  /** Orden de las unidades: orderIndex ascendente, nulos al final, luego id. */
  private static final Comparator<PublicSections.Section> UNIT_ORDER = Comparator
      .comparing(PublicSections.Section::orderIndex,
          Comparator.nullsLast(Comparator.<Integer>naturalOrder()))
      .thenComparing(PublicSections.Section::id);

  private StudentSections() { }

  /** @param id unidad: sección de primer nivel
   * @param title título que ve el alumno, o {@code null} */
  public record Unit(UUID id, String title) { }

  /** @param available unidades disponibles, en el orden del curso
   * @param locked unidades que el alumno ve bloqueadas, en el orden del curso
   * @param unitOfSection unidad de cada sección disponible */
  public record Units(List<Unit> available, List<Unit> locked, Map<UUID, Unit> unitOfSection) {
    /** Sin unidades. */
    public static final Units NONE = new Units(List.of(), List.of(), Map.of());

    /** Copia defensiva. */
    public Units {
      available = List.copyOf(available);
      locked = List.copyOf(locked);
      unitOfSection = Map.copyOf(unitOfSection);
    }
  }

  /** @param sections secciones activas o no de la cohorte
   * @param restrictions restricción propia de cada sección que tenga una
   * @param groups grupos de la cohorte a los que pertenece el alumno
   * @param now instante de la evaluación
   * @return ids de las secciones que el alumno tiene disponibles */
  public static Set<UUID> available(List<PublicSections.Section> sections,
      Map<UUID, PublicSections.Restriction> restrictions, Set<UUID> groups, Instant now) {
    Set<UUID> memberOf = Set.copyOf(Objects.requireNonNullElse(groups, Set.of()));
    return PublicSections.open(sections, restrictions,
        condition -> PublicSections.openDate(condition, now) || inGroup(condition, memberOf));
  }

  // Bloqueadas son las que Cursos le muestra así (visibles, con la restricción
  // sin cumplir y on_unmet LOCKED). Una unidad oculta, o que Cursos esconde
  // sin cumplir su restricción, no aparece: su nombre tampoco es para él.
  /** @param sections secciones activas o no de la cohorte
   * @param restrictions restricción propia de cada sección que tenga una
   * @param available secciones disponibles para el alumno
   * @return unidades disponibles, bloqueadas y la unidad de cada sección */
  public static Units units(List<PublicSections.Section> sections,
      Map<UUID, PublicSections.Restriction> restrictions, Set<UUID> available) {
    Map<UUID, PublicSections.Section> byId = new HashMap<>();
    for (PublicSections.Section section : sections) {
      byId.put(section.id(), section);
    }
    List<PublicSections.Section> units = sections.stream()
        .filter(section -> section.parentId() == null && section.active() && section.visible())
        .sorted(UNIT_ORDER)
        .toList();
    List<Unit> open = units.stream()
        .filter(unit -> available.contains(unit.id()))
        .map(StudentSections::unit)
        .toList();
    List<Unit> locked = units.stream()
        .filter(unit -> !available.contains(unit.id()))
        .filter(unit -> restrictions.containsKey(unit.id()) && restrictions.get(unit.id()).shownLocked())
        .map(StudentSections::unit)
        .toList();
    Map<UUID, Unit> unitOfSection = new HashMap<>();
    for (UUID sectionId : available) {
      PublicSections.Section top = topOf(byId, sectionId);
      if (top != null) {
        unitOfSection.put(sectionId, unit(top));
      }
    }
    return new Units(open, locked, unitOfSection);
  }

  private static boolean inGroup(PublicSections.Condition condition, Set<UUID> groups) {
    return PublicSections.GROUP.equalsIgnoreCase(condition.type())
        && condition.groupId() != null && groups.contains(condition.groupId());
  }

  private static Unit unit(PublicSections.Section section) {
    return new Unit(section.id(), section.title());
  }

  // Sube por los padres hasta la unidad; un ciclo o un padre faltante no
  // tiene unidad.
  private static PublicSections.Section topOf(Map<UUID, PublicSections.Section> byId, UUID sectionId) {
    Set<UUID> seen = new HashSet<>();
    PublicSections.Section current = byId.get(sectionId);
    while (current != null && current.parentId() != null) {
      if (!seen.add(current.id())) {
        return null;
      }
      current = byId.get(current.parentId());
    }
    return current;
  }
}
