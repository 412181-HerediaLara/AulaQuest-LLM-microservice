package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Purgar no tiene vuelta atrás: un curso se confirma sin IA solo si la lectura
 * sin IA se sostiene el tiempo mínimo, y cualquier otra respuesta reinicia la cuenta. */
class NoAiConfirmationTest {
  private static final Duration WINDOW = Duration.ofMinutes(10);

  private final UUID course = UUID.randomUUID();
  private final MovableClock clock = new MovableClock(Instant.parse("2026-10-25T12:00:00Z"));
  private final NoAiConfirmation confirmation = new NoAiConfirmation(WINDOW, clock);

  @Test
  void aSingleReadingWithoutAiDoesNotConfirm() {
    assertThat(confirmation.confirms(course, CourseAiMode.NO_AI)).isFalse();
  }

  @Test
  void aSecondReadingBeforeTheWindowDoesNotConfirmButOneAfterItDoes() {
    confirmation.confirms(course, CourseAiMode.NO_AI);

    clock.advance(Duration.ofMinutes(1));
    assertThat(confirmation.confirms(course, CourseAiMode.NO_AI)).isFalse();

    clock.advance(Duration.ofMinutes(9));
    assertThat(confirmation.confirms(course, CourseAiMode.NO_AI)).isTrue();
  }

  @Test
  void anyOtherAnswerInBetweenStartsTheCountAgain() {
    confirmation.confirms(course, CourseAiMode.NO_AI);
    clock.advance(Duration.ofMinutes(5));
    assertThat(confirmation.confirms(course, CourseAiMode.UNKNOWN)).isFalse();

    clock.advance(Duration.ofMinutes(6));
    assertThat(confirmation.confirms(course, CourseAiMode.NO_AI)).isFalse();
    clock.advance(WINDOW);
    assertThat(confirmation.confirms(course, CourseAiMode.NO_AI)).isTrue();
  }

  @Test
  void afterConfirmingTheCountStartsOverForTheNextAttemptsOfThatCourse() {
    confirmation.confirms(course, CourseAiMode.NO_AI);
    clock.advance(WINDOW);
    assertThat(confirmation.confirms(course, CourseAiMode.NO_AI)).isTrue();

    assertThat(confirmation.confirms(course, CourseAiMode.NO_AI)).isFalse();
  }

  @Test
  void eachCourseHasItsOwnCount() {
    UUID other = UUID.randomUUID();
    confirmation.confirms(course, CourseAiMode.NO_AI);
    clock.advance(WINDOW);

    assertThat(confirmation.confirms(other, CourseAiMode.NO_AI)).isFalse();
    assertThat(confirmation.confirms(course, CourseAiMode.NO_AI)).isTrue();
  }

  @Test
  void theDefaultWindowIsTenMinutes() {
    var defaults = NoAiConfirmation.defaults();

    assertThat(defaults.confirms(course, CourseAiMode.NO_AI)).isFalse();
    assertThat(defaults.confirms(course, CourseAiMode.NO_AI)).isFalse();
    assertThat(NoAiConfirmation.DEFAULT_MINUTES).isEqualTo(10);
  }

  /** Reloj que avanza a mano. */
  private static final class MovableClock extends Clock {
    private Instant now;

    MovableClock(Instant start) {
      now = start;
    }

    void advance(Duration step) {
      now = now.plus(step);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
