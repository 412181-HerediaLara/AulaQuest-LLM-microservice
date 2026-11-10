package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PublicSectionsTest {
  private static final Instant NOW = Instant.parse("2026-10-22T12:00:00Z");
  private static final UUID ROOT = UUID.randomUUID();
  private static final UUID CHILD = UUID.randomUUID();

  private static PublicSections.Section section(UUID id, UUID parent, boolean visible) {
    return new PublicSections.Section(id, parent, visible, true);
  }

  private static PublicSections.Restriction restriction(String operator, PublicSections.Condition... conditions) {
    return new PublicSections.Restriction(operator, List.of(conditions));
  }

  private static PublicSections.Condition date(String from, String until) {
    return new PublicSections.Condition("DATE", from == null ? null : Instant.parse(from),
        until == null ? null : Instant.parse(until));
  }

  @Test
  void aVisibleSectionWithoutRestrictionsAndItsVisibleChildAreOpen() {
    var open = PublicSections.open(List.of(section(ROOT, null, true), section(CHILD, ROOT, true)), Map.of(), NOW);

    assertThat(open).containsExactlyInAnyOrder(ROOT, CHILD);
  }

  @Test
  void aHiddenParentClosesTheWholeBranch() {
    var open = PublicSections.open(List.of(section(ROOT, null, false), section(CHILD, ROOT, true)), Map.of(), NOW);

    assertThat(open).isEmpty();
  }

  @Test
  void aSectionGivenDeBajaOrWithAnUnlistedParentIsClosed() {
    UUID gone = UUID.randomUUID();
    var open = PublicSections.open(List.of(new PublicSections.Section(ROOT, null, true, false),
        section(CHILD, gone, true)), Map.of(), NOW);

    assertThat(open).isEmpty();
  }

  @Test
  void aDateWindowOpenNowLetsEveryoneIn() {
    var restrictions = Map.of(ROOT, restriction("ALL", date("2026-10-01T00:00:00Z", "2026-11-01T00:00:00Z")));

    assertThat(PublicSections.open(List.of(section(ROOT, null, true)), restrictions, NOW)).containsExactly(ROOT);
  }

  @Test
  void aFutureOrPastDateClosesTheSection() {
    var future = Map.of(ROOT, restriction("ALL", date("2026-10-23T00:00:00Z", null)));
    var past = Map.of(ROOT, restriction("ALL", date(null, "2026-10-22T12:00:00Z")));

    assertThat(PublicSections.open(List.of(section(ROOT, null, true)), future, NOW)).isEmpty();
    assertThat(PublicSections.open(List.of(section(ROOT, null, true)), past, NOW)).isEmpty();
  }

  @Test
  void groupOrPrerequisiteConditionsDependOnTheStudentSoTheyClose() {
    var group = new PublicSections.Condition("GROUP", null, null);
    var prerequisite = new PublicSections.Condition("SECTION_COMPLETED", null, null);

    assertThat(PublicSections.satisfiedByAnyone(restriction("ALL", group), NOW)).isFalse();
    assertThat(PublicSections.satisfiedByAnyone(restriction("ALL", date(null, null), prerequisite), NOW)).isFalse();
  }

  @Test
  void anyIsOpenWhenOneDateConditionIsOpenEvenNextToAGroupOne() {
    var group = new PublicSections.Condition("GROUP", null, null);

    assertThat(PublicSections.satisfiedByAnyone(restriction("ANY", group, date(null, null)), NOW)).isTrue();
    assertThat(PublicSections.satisfiedByAnyone(restriction("ANY", group), NOW)).isFalse();
  }

  @Test
  void anEmptyRestrictionOrNoneAtAllDoesNotRestrict() {
    assertThat(PublicSections.satisfiedByAnyone(null, NOW)).isTrue();
    assertThat(PublicSections.satisfiedByAnyone(new PublicSections.Restriction("ALL", null), NOW)).isTrue();
  }

  @Test
  void anUnknownOrMissingOperatorClosesTheSection() {
    assertThat(PublicSections.satisfiedByAnyone(restriction("NONE", date(null, null)), NOW)).isFalse();
    assertThat(PublicSections.satisfiedByAnyone(restriction(null, date(null, null)), NOW)).isFalse();
    assertThat(PublicSections.satisfiedByAnyone(restriction("", date(null, null)), NOW)).isFalse();
  }

  @Test
  void aParentCycleNeverLoopsForever() {
    var open = PublicSections.open(List.of(section(ROOT, CHILD, true), section(CHILD, ROOT, true)), Map.of(), NOW);

    assertThat(open).isEmpty();
  }

  @Test
  void aSectionNeedsItsId() {
    assertThatThrownBy(() -> new PublicSections.Section(null, null, true, true))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void onlyASectionWhoseDateWindowAlreadyEndedIsExpired() {
    UUID ended = UUID.randomUUID();
    UUID future = UUID.randomUUID();
    UUID openEnded = UUID.randomUUID();
    var restrictions = Map.of(
        ended, restriction("ALL", date("2026-10-01T00:00:00Z", "2026-10-20T00:00:00Z")),
        future, restriction("ALL", date("2026-11-01T00:00:00Z", "2026-12-01T00:00:00Z")),
        openEnded, restriction("ALL", date("2026-10-01T00:00:00Z", null)));

    var expired = PublicSections.expired(List.of(section(ended, null, true), section(future, null, true),
        section(openEnded, null, true), section(ROOT, null, false)), restrictions, NOW);

    assertThat(expired).containsExactly(ended);
  }

  @Test
  void anEndedParentExpiresItsChildrenAndGroupConditionsDoNot() {
    UUID grouped = UUID.randomUUID();
    var restrictions = Map.of(
        ROOT, restriction("ALL", date(null, "2026-10-20T00:00:00Z")),
        grouped, restriction("ALL", new PublicSections.Condition("GROUP", null, null, UUID.randomUUID())));

    var expired = PublicSections.expired(List.of(section(ROOT, null, true), section(CHILD, ROOT, true),
        section(grouped, null, true)), restrictions, NOW);

    assertThat(expired).containsExactlyInAnyOrder(ROOT, CHILD);
  }

  @Test
  void withAnyEveryConditionMustBeAnEndedDateAndAnUnknownOperatorNeverExpires() {
    UUID mixed = UUID.randomUUID();
    UUID allEnded = UUID.randomUUID();
    UUID unknown = UUID.randomUUID();
    var restrictions = Map.of(
        mixed, restriction("ANY", date(null, "2026-10-20T00:00:00Z"),
            new PublicSections.Condition("GROUP", null, null, UUID.randomUUID())),
        allEnded, restriction("ANY", date(null, "2026-10-20T00:00:00Z"), date(null, "2026-10-21T00:00:00Z")),
        unknown, restriction("SOMEDAY", date(null, "2026-10-20T00:00:00Z")));

    var expired = PublicSections.expired(List.of(section(mixed, null, true), section(allEnded, null, true),
        section(unknown, null, true)), restrictions, NOW);

    assertThat(expired).containsExactly(allEnded);
  }
}
