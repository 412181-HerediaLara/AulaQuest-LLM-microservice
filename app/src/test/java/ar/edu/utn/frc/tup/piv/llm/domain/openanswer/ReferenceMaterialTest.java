package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReferenceMaterialTest {

  @Test
  void noneHasNoFragments() {
    var none = ReferenceMaterial.none();

    assertThat(none.kind()).isEqualTo(ReferenceKind.NONE);
    assertThat(none.isPresent()).isFalse();
  }

  @Test
  void aSourceKeepsItsFragments() {
    var reference = new ReferenceMaterial(ReferenceKind.GENERATOR_SOURCE, List.of("texto"));

    assertThat(reference.isPresent()).isTrue();
    assertThat(reference.fragments()).containsExactly("texto");
  }

  @Test
  void kindAndFragmentsHaveToAgree() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new ReferenceMaterial(ReferenceKind.NONE, List.of("texto")));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new ReferenceMaterial(ReferenceKind.GENERATOR_SOURCE, List.of()));
    assertThatNullPointerException().isThrownBy(() -> new ReferenceMaterial(null, List.of()));
  }

  @Test
  void anOriginNeedsARequestAndAPositionFromOne() {
    var request = UUID.randomUUID();

    assertThat(new AnswerOrigin(request, 1).position()).isEqualTo(1);
    assertThatIllegalArgumentException().isThrownBy(() -> new AnswerOrigin(request, 0));
    assertThatNullPointerException().isThrownBy(() -> new AnswerOrigin(null, 1));
  }
}
