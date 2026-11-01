package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ExamPlannerTest {

  private static final List<TypeDistribution> ROWS =
      List.of(
          new TypeDistribution(QuestionType.OPEN_ANSWER, 0, 0, 2),
          new TypeDistribution(QuestionType.MULTIPLE_CHOICE, 2, 1, 0));

  @Test
  void aDistributionGivesTheExactAmountOfEachTypeAndDifficulty() {
    ExamPlan plan =
        new ExamPlanner(new GenerationRequestValidator(GeneratorLimits.defaults()))
            .plan(PlanRequest.ofDistribution(5, ROWS));

    assertThat(plan.slots())
        .containsExactly(
            new PlanSlot(QuestionType.MULTIPLE_CHOICE, Difficulty.EASY),
            new PlanSlot(QuestionType.MULTIPLE_CHOICE, Difficulty.EASY),
            new PlanSlot(QuestionType.MULTIPLE_CHOICE, Difficulty.MEDIUM),
            new PlanSlot(QuestionType.OPEN_ANSWER, Difficulty.HARD),
            new PlanSlot(QuestionType.OPEN_ANSWER, Difficulty.HARD));
  }

  @Test
  void eachMultipleChoiceSlotCarriesItsOwnShape() {
    var first = new ChoiceConfig(4, 1);
    var second = new ChoiceConfig(5, 2);
    ExamPlan plan =
        new ExamPlanner(new GenerationRequestValidator(GeneratorLimits.defaults()))
            .plan(
                PlanRequest.ofDistribution(
                    2,
                    List.of(
                        new TypeDistribution(
                            QuestionType.MULTIPLE_CHOICE, 1, 0, 1, List.of(first, second)))));

    assertThat(plan.slots())
        .containsExactly(
            new PlanSlot(QuestionType.MULTIPLE_CHOICE, Difficulty.EASY, first),
            new PlanSlot(QuestionType.MULTIPLE_CHOICE, Difficulty.HARD, second));
  }

  @Test
  void aDistributionDerivesPercentsThatAddUp() {
    PlanRequest plan =
        PlanRequest.ofDistribution(
            3,
            List.of(
                new TypeDistribution(QuestionType.MULTIPLE_CHOICE, 1, 0, 0),
                new TypeDistribution(QuestionType.TRUE_FALSE, 0, 1, 0),
                new TypeDistribution(QuestionType.OPEN_ANSWER, 0, 0, 1)));

    assertThat(plan.typePercent().values().stream().mapToInt(Integer::intValue).sum())
        .isEqualTo(100);
    assertThat(plan.difficultyPercent().values().stream().mapToInt(Integer::intValue).sum())
        .isEqualTo(100);
  }

  private final ExamPlanner planner =
      new ExamPlanner(new GenerationRequestValidator(GeneratorLimits.defaults()));

  private static final Map<QuestionType, Integer> FORTY_TWENTY =
      Map.of(
          QuestionType.MULTIPLE_CHOICE, 40,
          QuestionType.TRUE_FALSE, 20,
          QuestionType.SHORT_ANSWER, 20,
          QuestionType.OPEN_ANSWER, 20);

  @Test
  void fifteenQuestionsFortyTwentyTwentyTwentyGiveSixThreeThreeThree() {
    var plan = planner.plan(new PlanRequest(15, FORTY_TWENTY, Map.of(Difficulty.MEDIUM, 100)));

    assertThat(plan.size()).isEqualTo(15);
    assertThat(plan.countByType())
        .containsEntry(QuestionType.MULTIPLE_CHOICE, 6)
        .containsEntry(QuestionType.TRUE_FALSE, 3)
        .containsEntry(QuestionType.SHORT_ANSWER, 3)
        .containsEntry(QuestionType.OPEN_ANSWER, 3);
    assertThat(plan.slots()).allMatch(slot -> slot.difficulty() == Difficulty.MEDIUM);
  }

  @Test
  void aSingleLevelIsAMixWithAllTheWeightOnIt() {
    var plan = planner.plan(new PlanRequest(7, FORTY_TWENTY, Map.of(Difficulty.HARD, 100)));

    assertThat(plan.countByDifficulty())
        .containsEntry(Difficulty.HARD, 7)
        .containsEntry(Difficulty.EASY, 0)
        .containsEntry(Difficulty.MEDIUM, 0);
  }

  @Test
  void aDifficultyMixKeepsBothTotalsExactAndSpreadsLevelsAcrossTypes() {
    var plan =
        planner.plan(
            new PlanRequest(
                10,
                Map.of(QuestionType.MULTIPLE_CHOICE, 50, QuestionType.TRUE_FALSE, 50),
                Map.of(Difficulty.EASY, 50, Difficulty.HARD, 50)));

    assertThat(plan.countByType())
        .containsEntry(QuestionType.MULTIPLE_CHOICE, 5)
        .containsEntry(QuestionType.TRUE_FALSE, 5);
    assertThat(plan.countByDifficulty())
        .containsEntry(Difficulty.EASY, 5)
        .containsEntry(Difficulty.HARD, 5);
    for (QuestionType type : List.of(QuestionType.MULTIPLE_CHOICE, QuestionType.TRUE_FALSE)) {
      assertThat(plan.slots().stream().filter(slot -> slot.type() == type).map(PlanSlot::difficulty))
          .contains(Difficulty.EASY, Difficulty.HARD);
    }
  }

  @Test
  void totalsAreExactAndWithinOneOfTheRequestedShareForEveryQuantity() {
    var typeMixes =
        List.of(
            FORTY_TWENTY,
            Map.of(QuestionType.OPEN_ANSWER, 100),
            Map.of(
                QuestionType.MULTIPLE_CHOICE, 34,
                QuestionType.TRUE_FALSE, 33,
                QuestionType.SHORT_ANSWER, 33));
    var difficulties =
        Map.of(Difficulty.EASY, 30, Difficulty.MEDIUM, 50, Difficulty.HARD, 20);

    for (int total = 1; total <= GeneratorLimits.DEFAULT_MAX_QUESTIONS; total++) {
      for (var mix : typeMixes) {
        var plan = planner.plan(new PlanRequest(total, mix, difficulties));

        assertThat(plan.size()).isEqualTo(total);
        for (var type : QuestionType.values()) {
          assertWithinOne(plan.countByType().get(type), total, mix.getOrDefault(type, 0));
        }
        for (var level : Difficulty.values()) {
          assertWithinOne(plan.countByDifficulty().get(level), total, difficulties.get(level));
        }
      }
    }
  }

  private static void assertWithinOne(int count, int total, int percent) {
    double exact = total * percent / 100.0;
    assertThat(count).isBetween((int) Math.floor(exact), (int) Math.ceil(exact));
  }

  @Test
  void rejectsInvalidRequestsListingEveryViolation() {
    var request = new PlanRequest(0, Map.of(QuestionType.OPEN_ANSWER, 90), Map.of(Difficulty.EASY, 120));

    assertThatThrownBy(() -> planner.plan(request))
        .isInstanceOfSatisfying(
            InvalidGenerationRequestException.class,
            e -> assertThat(e.violations()).hasSize(3));
  }

  @Test
  void rejectsMoreQuestionsThanTheConfiguredMaximum() {
    var request = new PlanRequest(31, FORTY_TWENTY, Map.of(Difficulty.MEDIUM, 100));

    assertThatThrownBy(() -> planner.plan(request))
        .isInstanceOf(InvalidGenerationRequestException.class)
        .hasMessageContaining("entre 1 y 30");
  }

  @Test
  void theMaximumFollowsTheConfiguration() {
    var limits =
        new GeneratorLimits(
            new GeneratorLimits.RequestLimits(5, 5, 200, 1000), GeneratorLimits.defaults().question());
    var strict = new ExamPlanner(new GenerationRequestValidator(limits));

    assertThat(strict.plan(new PlanRequest(5, FORTY_TWENTY, Map.of(Difficulty.EASY, 100))).size())
        .isEqualTo(5);
    assertThatThrownBy(
            () -> strict.plan(new PlanRequest(6, FORTY_TWENTY, Map.of(Difficulty.EASY, 100))))
        .isInstanceOf(InvalidGenerationRequestException.class);
  }

  @Test
  void rejectsNegativeAndMissingPercentages() {
    var negative =
        new PlanRequest(
            4,
            Map.of(QuestionType.OPEN_ANSWER, 120, QuestionType.TRUE_FALSE, -20),
            Map.of(Difficulty.EASY, 100));
    var missing = new PlanRequest(4, null, null);

    assertThatThrownBy(() -> planner.plan(negative))
        .isInstanceOf(InvalidGenerationRequestException.class);
    assertThatThrownBy(() -> planner.plan(missing))
        .isInstanceOf(InvalidGenerationRequestException.class);
  }
}
