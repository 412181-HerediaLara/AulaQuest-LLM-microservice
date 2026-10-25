package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Verifica que JEV se reconoce por el predicado de DecisionModels, antes que los markers. */
class ModerationClassifierKindJevTest {

  @ParameterizedTest
  @ValueSource(strings = {
      "typesafe/jev-1.13",
      " TypeSafe/Jev-2 ",
      "typesafe/jev",
      "TYPESAFE/JEV-3.0"
  })
  void jevModelIsRecognisedAsJevKind(String modelId) {
    assertThat(ModerationClassifierKind.of(modelId))
        .contains(ModerationClassifierKind.JEV);
  }

  @Test
  void jevProviderIdIsJev() {
    assertThat(ModerationClassifierKind.JEV.providerId()).isEqualTo("jev");
  }

  @Test
  void safeguardAndOmniAreStillRecognisedAfterJevAddition() {
    assertThat(ModerationClassifierKind.of("openai/gpt-oss-safeguard-20b"))
        .contains(ModerationClassifierKind.SAFEGUARD);
    assertThat(ModerationClassifierKind.of(" Omni-Moderation-Latest "))
        .contains(ModerationClassifierKind.OPENAI_MODERATION);
  }

  @Test
  void nullMarkerOfJevDoesNotMatchOtherModels() {
    // Un marker null no debe matchear ningun fragmento de modelId
    assertThat(ModerationClassifierKind.of("openai/gpt-oss-20b")).isEmpty();
    assertThat(ModerationClassifierKind.of("some-random-model")).isEmpty();
    assertThat(ModerationClassifierKind.of(null)).isEmpty();
  }

  @Test
  void jevIsRecognisedBeforeMarkers() {
    // typesafe/jev no contiene ningun marker de safeguard ni omni
    // pero si se reconoce como JEV por el predicado
    var kind = ModerationClassifierKind.of("typesafe/jev-1.13");
    assertThat(kind).contains(ModerationClassifierKind.JEV);
    assertThat(kind).isNotEqualTo(java.util.Optional.of(ModerationClassifierKind.SAFEGUARD));
    assertThat(kind).isNotEqualTo(java.util.Optional.of(ModerationClassifierKind.OPENAI_MODERATION));
  }
}
