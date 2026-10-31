package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseUnitsTest {

  private static final UUID UNIT_1 = UUID.fromString("00000000-0000-4000-8000-000000000101");
  private static final UUID SUB_1 = UUID.fromString("00000000-0000-4000-8000-000000000102");
  private static final UUID SUBSUB_1 = UUID.fromString("00000000-0000-4000-8000-000000000103");
  private static final UUID UNIT_2 = UUID.fromString("00000000-0000-4000-8000-000000000201");
  private static final UUID SUB_2 = UUID.fromString("00000000-0000-4000-8000-000000000202");
  private static final UUID UNIT_3 = UUID.fromString("00000000-0000-4000-8000-000000000301");

  @Test
  void findsSectionsUpToFirstUnitWhenTargetIsRoot() {
    List<PublicSections.Section> sections = List.of(
        new PublicSections.Section(UNIT_1, null, true, true, 1),
        new PublicSections.Section(SUB_1, UNIT_1, true, true, 1),
        new PublicSections.Section(UNIT_2, null, true, true, 2),
        new PublicSections.Section(SUB_2, UNIT_2, true, true, 1));

    Optional<Set<UUID>> result = CourseUnits.sectionsUpToUnitOf(sections, UNIT_1);

    assertThat(result).hasValue(Set.of(UNIT_1, SUB_1));
  }

  @Test
  void findsSectionsUpToUnitWhenTargetIsSubSection() {
    List<PublicSections.Section> sections = List.of(
        new PublicSections.Section(UNIT_1, null, true, true, 1),
        new PublicSections.Section(SUB_1, UNIT_1, true, true, 1),
        new PublicSections.Section(SUBSUB_1, SUB_1, true, true, 1),
        new PublicSections.Section(UNIT_2, null, true, true, 2),
        new PublicSections.Section(SUB_2, UNIT_2, true, true, 1));

    Optional<Set<UUID>> result = CourseUnits.sectionsUpToUnitOf(sections, SUBSUB_1);

    assertThat(result).hasValue(Set.of(UNIT_1, SUB_1, SUBSUB_1));
  }

  @Test
  void findsSectionsUpToLastUnit() {
    List<PublicSections.Section> sections = List.of(
        new PublicSections.Section(UNIT_1, null, true, true, 1),
        new PublicSections.Section(SUB_1, UNIT_1, true, true, 1),
        new PublicSections.Section(UNIT_2, null, true, true, 2),
        new PublicSections.Section(SUB_2, UNIT_2, true, true, 1),
        new PublicSections.Section(UNIT_3, null, true, true, 3));

    Optional<Set<UUID>> result = CourseUnits.sectionsUpToUnitOf(sections, SUB_2);

    assertThat(result).hasValue(Set.of(UNIT_1, SUB_1, UNIT_2, SUB_2));

    Optional<Set<UUID>> all = CourseUnits.sectionsUpToUnitOf(sections, UNIT_3);
    assertThat(all).hasValue(Set.of(UNIT_1, SUB_1, UNIT_2, SUB_2, UNIT_3));
  }

  @Test
  void breaksDuplicateRootOrderById() {
    UUID rootA = UUID.fromString("00000000-0000-4000-8000-000000000001");
    UUID rootB = UUID.fromString("00000000-0000-4000-8000-000000000002");
    List<PublicSections.Section> sections = List.of(
        new PublicSections.Section(rootB, null, true, true, 1),
        new PublicSections.Section(rootA, null, true, true, 1));

    assertThat(CourseUnits.sectionsUpToUnitOf(sections, rootA)).hasValue(Set.of(rootA));
    assertThat(CourseUnits.sectionsUpToUnitOf(sections, rootB)).hasValue(Set.of(rootA, rootB));
  }

  @Test
  void placesRootsWithoutOrderLastAndBreaksTiesById() {
    UUID rootWithOrder = UUID.fromString("00000000-0000-4000-8000-000000000009");
    UUID rootWithoutOrderA = UUID.fromString("00000000-0000-4000-8000-000000000002");
    UUID rootWithoutOrderB = UUID.fromString("00000000-0000-4000-8000-000000000003");
    List<PublicSections.Section> sections = List.of(
        new PublicSections.Section(rootWithoutOrderB, null, true, true, null),
        new PublicSections.Section(rootWithOrder, null, true, true, 1),
        new PublicSections.Section(rootWithoutOrderA, null, true, true, null));

    assertThat(CourseUnits.sectionsUpToUnitOf(sections, rootWithOrder))
        .hasValue(Set.of(rootWithOrder));
    assertThat(CourseUnits.sectionsUpToUnitOf(sections, rootWithoutOrderA))
        .hasValue(Set.of(rootWithOrder, rootWithoutOrderA));
    assertThat(CourseUnits.sectionsUpToUnitOf(sections, rootWithoutOrderB))
        .hasValue(Set.of(rootWithOrder, rootWithoutOrderA, rootWithoutOrderB));
  }

  @Test
  void includesHiddenButActiveSections() {
    UUID hiddenUnit = UUID.fromString("00000000-0000-4000-8000-000000000010");
    UUID hiddenSub = UUID.fromString("00000000-0000-4000-8000-000000000011");
    List<PublicSections.Section> sections = List.of(
        new PublicSections.Section(UNIT_1, null, true, true, 1),
        new PublicSections.Section(hiddenUnit, null, false, true, 2),
        new PublicSections.Section(hiddenSub, hiddenUnit, false, true, 1));

    assertThat(CourseUnits.sectionsUpToUnitOf(sections, hiddenSub))
        .hasValue(Set.of(UNIT_1, hiddenUnit, hiddenSub));
  }

  @Test
  void returnsEmptyForInactiveTargetOrInactiveAncestor() {
    UUID inactiveTarget = UUID.fromString("00000000-0000-4000-8000-000000000099");
    UUID inactiveParent = UUID.fromString("00000000-0000-4000-8000-000000000088");
    UUID childOfInactive = UUID.fromString("00000000-0000-4000-8000-000000000077");

    List<PublicSections.Section> sections = List.of(
        new PublicSections.Section(UNIT_1, null, true, true, 1),
        new PublicSections.Section(inactiveTarget, null, true, false, 2),
        new PublicSections.Section(inactiveParent, null, true, false, 3),
        new PublicSections.Section(childOfInactive, inactiveParent, true, true, 1));

    assertThat(CourseUnits.sectionsUpToUnitOf(sections, inactiveTarget)).isEmpty();
    assertThat(CourseUnits.sectionsUpToUnitOf(sections, childOfInactive)).isEmpty();
  }

  @Test
  void returnsEmptyForUnknownSectionOrNullArguments() {
    List<PublicSections.Section> sections = List.of(
        new PublicSections.Section(UNIT_1, null, true, true, 1));

    assertThat(CourseUnits.sectionsUpToUnitOf(sections, UUID.randomUUID())).isEmpty();
    assertThat(CourseUnits.sectionsUpToUnitOf(null, UNIT_1)).isEmpty();
    assertThat(CourseUnits.sectionsUpToUnitOf(sections, null)).isEmpty();
    assertThat(CourseUnits.sectionsUpToUnitOf(List.of(), UNIT_1)).isEmpty();
  }

  @Test
  void returnsEmptyWhenCycleDetected() {
    UUID secA = UUID.fromString("00000000-0000-4000-8000-000000000001");
    UUID secB = UUID.fromString("00000000-0000-4000-8000-000000000002");
    UUID secC = UUID.fromString("00000000-0000-4000-8000-000000000003");

    List<PublicSections.Section> sections = List.of(
        new PublicSections.Section(secA, secC, true, true, 1),
        new PublicSections.Section(secB, secA, true, true, 1),
        new PublicSections.Section(secC, secB, true, true, 1));

    assertThat(CourseUnits.sectionsUpToUnitOf(sections, secA)).isEmpty();
    assertThat(CourseUnits.sectionsUpToUnitOf(sections, secB)).isEmpty();
  }

  @Test
  void returnsEmptyWhenParentIsMissing() {
    UUID missingParent = UUID.fromString("00000000-0000-4000-8000-000000000099");
    UUID child = UUID.fromString("00000000-0000-4000-8000-000000000001");

    List<PublicSections.Section> sections = List.of(
        new PublicSections.Section(child, missingParent, true, true, 1));

    assertThat(CourseUnits.sectionsUpToUnitOf(sections, child)).isEmpty();
  }
}
