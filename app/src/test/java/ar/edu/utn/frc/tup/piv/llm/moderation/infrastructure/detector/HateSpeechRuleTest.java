package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.detector;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class HateSpeechRuleTest {

  private final HateSpeechRule rule = new HateSpeechRule(
      List.of(
          Pattern.compile("de mierda"),
          Pattern.compile("son todos unos delincuentes"),
          Pattern.compile("son una plaga")),
      List.of(List.of("negros"), List.of("negro"), List.of("autos")));

  @Test
  void aCoordinatedClauseDoesNotCrossTheTargetAndTheSlur() {
    assertThat(rule.matches(List.of(
        List.of("los", "negros", "y", "ese", "profe", "de", "mierda"))))
        .isFalse();
  }

  @Test
  void aLongPredicateStillFitsTheForwardWindow() {
    assertThat(rule.matches(List.of(
        List.of("los", "negros", "son", "todos", "unos", "delincuentes"))))
        .isTrue();
  }

  @Test
  void aPersonSubjectKeepsTheCopulaCase() {
    assertThat(rule.matches(List.of(
        List.of("los", "alumnos", "son", "negros", "de", "mierda"))))
        .isTrue();
  }

  @Test
  void anObjectSubjectDoesNotBecomeHate() {
    assertThat(rule.matches(List.of(
        List.of("el", "auto", "negro", "de", "mierda"))))
        .isFalse();
  }
}
