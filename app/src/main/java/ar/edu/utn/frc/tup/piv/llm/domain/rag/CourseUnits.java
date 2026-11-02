package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Secciones que entran en el alcance de un desafío (HU 11990): las de su
 * unidad y las de las anteriores, con sus sub-secciones. Una unidad es una
 * sección activa de primer nivel; se ordenan por orderIndex, con los nulos al
 * final y desempate por id. La visibilidad no se mira: una unidad oculta pero
 * activa entra en el alcance a propósito (el tutor puede apoyarse en ella). */
public final class CourseUnits {

  /** Orden de las unidades: orderIndex ascendente, nulos al final, luego id. */
  private static final Comparator<PublicSections.Section> UNIT_ORDER = Comparator
      .comparing(PublicSections.Section::orderIndex,
          Comparator.nullsLast(Comparator.<Integer>naturalOrder()))
      .thenComparing(PublicSections.Section::id);

  private CourseUnits() { }

  /** @param sections secciones de la cohorte
   * @param sectionId sección del desafío
   * @return secciones del alcance, o vacío si la sección es desconocida o
   *     inactiva, o si su jerarquía tiene un ciclo o un padre faltante */
  public static Optional<Set<UUID>> sectionsUpToUnitOf(
      List<PublicSections.Section> sections, UUID sectionId) {
    if (sections == null || sectionId == null) {
      return Optional.empty();
    }
    Map<UUID, PublicSections.Section> active = sections.stream()
        .filter(PublicSections.Section::active)
        .collect(Collectors.toMap(
            PublicSections.Section::id, Function.identity(), (first, second) -> first));
    return unitOf(active, sectionId).map(unit -> upToUnit(active, unit));
  }

  /** @param sections secciones de la cohorte
   * @param sectionId sección del desafío
   * @return secciones de la unidad propia, o vacío si no se puede resolver */
  public static Optional<Set<UUID>> sectionsOfUnit(
      List<PublicSections.Section> sections, UUID sectionId) {
    if (sections == null || sectionId == null) {
      return Optional.empty();
    }
    Map<UUID, PublicSections.Section> active = sections.stream()
        .filter(PublicSections.Section::active)
        .collect(Collectors.toMap(
            PublicSections.Section::id, Function.identity(), (first, second) -> first));
    return unitOf(active, sectionId).map(unit -> withDescendants(active, List.of(unit.id())));
  }

  // Sube por los padres hasta la unidad; un id repetido es un ciclo.
  private static Optional<PublicSections.Section> unitOf(
      Map<UUID, PublicSections.Section> active, UUID sectionId) {
    Set<UUID> visited = new HashSet<>();
    PublicSections.Section current = active.get(sectionId);
    while (current != null && current.parentId() != null) {
      if (!visited.add(current.id())) {
        return Optional.empty();
      }
      current = active.get(current.parentId());
    }
    return Optional.ofNullable(current);
  }

  private static Set<UUID> upToUnit(
      Map<UUID, PublicSections.Section> active, PublicSections.Section unit) {
    List<UUID> units = active.values().stream()
        .filter(section -> section.parentId() == null)
        .filter(section -> UNIT_ORDER.compare(section, unit) <= 0)
        .map(PublicSections.Section::id)
        .toList();
    return withDescendants(active, units);
  }

  private static Set<UUID> withDescendants(
      Map<UUID, PublicSections.Section> active, List<UUID> units) {
    Map<UUID, List<UUID>> children = active.values().stream()
        .filter(section -> section.parentId() != null)
        .collect(Collectors.groupingBy(
            PublicSections.Section::parentId,
            Collectors.mapping(PublicSections.Section::id, Collectors.toList())));
    Set<UUID> result = new HashSet<>(units);
    Deque<UUID> pending = new ArrayDeque<>(units);
    while (!pending.isEmpty()) {
      for (UUID child : children.getOrDefault(pending.poll(), List.of())) {
        if (result.add(child)) {
          pending.add(child);
        }
      }
    }
    return Set.copyOf(result);
  }
}
