package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que un alumno tiene disponible para ver: visibilidad, fechas y grupos
 * como en Cursos; lo que no se puede saber desde llm queda cerrado. */
class StudentSectionsTest {
  private static final Instant NOW = Instant.parse("2026-11-05T12:00:00Z");
  private static final UUID GROUP = UUID.randomUUID();
  private static final UUID OTHER_GROUP = UUID.randomUUID();

  private static PublicSections.Section unit(UUID id, int order, String title) {
    return new PublicSections.Section(id, null, true, true, order, title);
  }

  private static PublicSections.Restriction restriction(String operator, String onUnmet,
      PublicSections.Condition... conditions) {
    return new PublicSections.Restriction(operator, List.of(conditions), onUnmet);
  }

  private static PublicSections.Condition group(UUID id) {
    return new PublicSections.Condition(PublicSections.GROUP, null, null, id);
  }

  private static PublicSections.Condition date(Instant from) {
    return new PublicSections.Condition(PublicSections.DATE, from, null);
  }

  private static PublicSections.Condition completed() {
    return new PublicSections.Condition("SECTION_COMPLETED", null, null);
  }

  @Test
  void aGroupRestrictionOpensOnlyForItsMembers() {
    UUID u1 = UUID.randomUUID();
    var sections = List.of(unit(u1, 1, "Unidad 1"));
    var restrictions = Map.of(u1, restriction("ALL", "LOCKED", group(GROUP)));

    assertThat(StudentSections.available(sections, restrictions, Set.of(GROUP), NOW)).containsExactly(u1);
    assertThat(StudentSections.available(sections, restrictions, Set.of(OTHER_GROUP), NOW)).isEmpty();
    assertThat(StudentSections.available(sections, restrictions, null, NOW)).isEmpty();
  }

  @Test
  void datesHiddenParentsAndUnknownConditionsFollowCursos() {
    UUID open = UUID.randomUUID();
    UUID future = UUID.randomUUID();
    UUID prerequisite = UUID.randomUUID();
    UUID hidden = UUID.randomUUID();
    UUID childOfHidden = UUID.randomUUID();
    UUID anyOf = UUID.randomUUID();
    UUID unknownOperator = UUID.randomUUID();
    var sections = List.of(
        unit(open, 1, "Abierta"), unit(future, 2, "Futura"), unit(prerequisite, 3, "Con requisito"),
        new PublicSections.Section(hidden, null, false, true, 4, "Oculta"),
        new PublicSections.Section(childOfHidden, hidden, true, true, 1, "Hija"),
        unit(anyOf, 5, "Cualquiera"), unit(unknownOperator, 6, "Rara"));
    var restrictions = Map.of(
        open, restriction("ALL", null, date(NOW.minusSeconds(60))),
        future, restriction("ALL", "LOCKED", date(NOW.plusSeconds(60))),
        prerequisite, restriction("ALL", "LOCKED", completed()),
        anyOf, restriction("ANY", null, completed(), group(GROUP)),
        unknownOperator, restriction("XOR", null, group(GROUP)));

    assertThat(StudentSections.available(sections, restrictions, Set.of(GROUP), NOW))
        .containsExactlyInAnyOrder(open, anyOf);
  }

  @Test
  void unitsListTheAvailableAndTheLockedOnesTheStudentSeesInCourseOrder() {
    UUID second = UUID.randomUUID();
    UUID first = UUID.randomUUID();
    UUID locked = UUID.randomUUID();
    UUID hiddenUntilMet = UUID.randomUUID();
    UUID unpublished = UUID.randomUUID();
    UUID sub = UUID.randomUUID();
    var sections = List.of(
        unit(second, 2, "Unidad 2"), unit(first, 1, "Unidad 1"), unit(locked, 3, "Unidad 3"),
        unit(hiddenUntilMet, 4, "Unidad secreta"),
        new PublicSections.Section(unpublished, null, false, true, 5, "Borrador"),
        new PublicSections.Section(sub, second, true, true, 1, "Tema 2.1"));
    var restrictions = Map.of(
        locked, restriction("ALL", "LOCKED", completed()),
        hiddenUntilMet, restriction("ALL", "HIDDEN", completed()));
    Set<UUID> available = StudentSections.available(sections, restrictions, Set.of(), NOW);

    var units = StudentSections.units(sections, restrictions, available);

    assertThat(units.available()).extracting(StudentSections.Unit::title).containsExactly("Unidad 1", "Unidad 2");
    assertThat(units.locked()).extracting(StudentSections.Unit::title).containsExactly("Unidad 3");
    assertThat(units.unitOfSection().get(sub).id()).isEqualTo(second);
    assertThat(units.unitOfSection().get(first).title()).isEqualTo("Unidad 1");
    assertThat(StudentSections.Units.NONE.available()).isEmpty();
  }

  @Test
  void aSectionWithoutAKnownTopUnitHasNoUnit() {
    UUID loopA = UUID.randomUUID();
    UUID loopB = UUID.randomUUID();
    UUID orphan = UUID.randomUUID();
    var sections = List.of(
        new PublicSections.Section(loopA, loopB, true, true, 1, "A"),
        new PublicSections.Section(loopB, loopA, true, true, 1, "B"));

    var units = StudentSections.units(sections, Map.of(), Set.of(loopA, orphan));

    assertThat(units.unitOfSection()).isEmpty();
  }

  @Test
  void aRestrictionIsShownLockedOnlyWhenCursosSaysSo() {
    assertThat(new PublicSections.Restriction("ALL", List.of(), "locked").shownLocked()).isTrue();
    assertThat(new PublicSections.Restriction("ALL", List.of(), "HIDDEN").shownLocked()).isFalse();
    assertThat(new PublicSections.Restriction("ALL", List.of()).shownLocked()).isFalse();
  }
}
