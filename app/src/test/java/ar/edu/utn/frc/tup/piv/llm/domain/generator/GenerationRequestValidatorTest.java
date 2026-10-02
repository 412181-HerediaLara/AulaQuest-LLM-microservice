package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GenerationRequestValidatorTest {

  private final GenerationRequestValidator validator =
      new GenerationRequestValidator(GeneratorLimits.defaults());

  private static DocumentRange doc(Integer from, Integer to) {
    return new DocumentRange(UUID.randomUUID(), from, to);
  }

  private static void assertInvalid(Runnable action, String fragment) {
    assertThatThrownBy(action::run)
        .isInstanceOfSatisfying(
            InvalidGenerationRequestException.class,
            e -> assertThat(e.getMessage()).contains(fragment));
  }

  @Test
  void acceptsDocumentsWithOptionalPageRangesAndFocus() {
    var scope =
        new MaterialScope(List.of(doc(null, null), doc(2, null), doc(null, 9), doc(3, 3)), "índices");

    assertThatCode(() -> validator.validateScope(scope)).doesNotThrowAnyException();
  }

  @Test
  void rejectsAnEmptyOrTooLongDocumentList() {
    assertInvalid(() -> validator.validateScope(new MaterialScope(null, null)), "entre 1 y 5");
    var six = new MaterialScope(java.util.stream.IntStream.range(0, 6).mapToObj(i -> doc(null, null)).toList(), null);
    assertInvalid(() -> validator.validateScope(six), "entre 1 y 5");
  }

  @Test
  void rejectsRepeatedAndMissingDocumentIds() {
    var id = UUID.randomUUID();
    var repeated = new MaterialScope(List.of(new DocumentRange(id, null, null), new DocumentRange(id, 1, 2)), null);
    var missing = new MaterialScope(List.of(new DocumentRange(null, null, null)), null);

    assertInvalid(() -> validator.validateScope(repeated), "una sola vez");
    assertInvalid(() -> validator.validateScope(missing), "una sola vez");
  }

  @Test
  void rejectsInvalidPageRanges() {
    assertInvalid(() -> validator.validateScope(new MaterialScope(List.of(doc(0, 3)), null)), "desde 1");
    assertInvalid(() -> validator.validateScope(new MaterialScope(List.of(doc(1, 0)), null)), "desde 1");
    assertInvalid(() -> validator.validateScope(new MaterialScope(List.of(doc(5, 4)), null)), "empieza después");
  }

  @Test
  void focusTopicHasAMaximumLength() {
    var atLimit = new MaterialScope(List.of(doc(null, null)), "a".repeat(200));
    var over = new MaterialScope(List.of(doc(null, null)), "a".repeat(201));

    assertThatCode(() -> validator.validateScope(atLimit)).doesNotThrowAnyException();
    assertInvalid(() -> validator.validateScope(over), "tema de foco");
  }

  @Test
  void instructionsHaveAMaximumLengthAndAreOptional() {
    assertThatCode(() -> validator.validateInstructions(null)).doesNotThrowAnyException();
    assertThatCode(() -> validator.validateInstructions("a".repeat(1000))).doesNotThrowAnyException();
    assertInvalid(() -> validator.validateInstructions("a".repeat(1001)), "indicaciones");
  }

  @Test
  void limitsComeFromTheConfiguration() {
    var limits =
        new GeneratorLimits(
            new GeneratorLimits.RequestLimits(30, 1, 10, 20), GeneratorLimits.defaults().question());
    var strict = new GenerationRequestValidator(limits);

    assertInvalid(() -> strict.validateScope(new MaterialScope(List.of(doc(null, null), doc(null, null)), null)), "entre 1 y 1");
    assertInvalid(() -> strict.validateScope(new MaterialScope(List.of(doc(null, null)), "a".repeat(11))), "10 caracteres");
    assertInvalid(() -> strict.validateInstructions("a".repeat(21)), "20 caracteres");
  }
}
