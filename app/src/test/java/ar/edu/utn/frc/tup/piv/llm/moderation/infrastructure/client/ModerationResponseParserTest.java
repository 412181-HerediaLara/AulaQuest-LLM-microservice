package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Invalid transport evidence must never become a clean verdict by coercion. */
class ModerationResponseParserTest {
  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "null", "{}", "[]", "{", "{\"results\":[]}",
      "{\"results\":[null]}", "{\"results\":[{}]}", "{\"results\":{}}",
      "{\"results\":[{\"flagged\":\"false\"}]}", "{\"results\":[{\"flagged\":0}]}",
      "{\"results\":[{\"flagged\":false},{\"flagged\":true}]}",
      "{\"results\":[{\"flagged\":false,\"categories\":[]}]}",
      "{\"results\":[{\"flagged\":false,\"categories\":{\"hate\":1}}]}",
      "{\"results\":[{\"flagged\":false,\"category_scores\":{\"hate\":\"0\"}}]}",
      "{\"results\":[{\"flagged\":false,\"category_scores\":{\"hate\":null}}]}",
      "{\"results\":[{\"flagged\":false,\"category_scores\":{\"hate\":-0.1}}]}",
      "{\"results\":[{\"flagged\":false,\"category_scores\":{\"hate\":1.1}}]}",
      "{\"results\":[{\"flagged\":false}]} {}"})
  void invalidEvidenceIsRejected(String raw) {
    assertThatThrownBy(() -> ModerationResponseParser.parse(raw)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void acceptsActualBooleanAndNumericEvidenceWithoutChangingValues() {
    var response = ModerationResponseParser.parse("""
        {"results":[{"flagged":true,"categories":{"hate":true},"category_scores":{"hate":0.9}}]}
        """);
    assertThat(response.results().getFirst().flagged()).isTrue();
    assertThat(response.results().getFirst().categoryScores()).containsEntry("hate", 0.9);
    assertThat(ModerationResponseParser.parse("{\"results\":[{\"flagged\":false}]}")
        .results().getFirst().flagged()).isFalse();
  }
}
