package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class FlowSignalsTest {

  private static final Instant T0 = ChatFixtures.T0;

  @Test
  void countsMessagesThatRepeatTheirPredecessor() {
    List<String> texts =
        List.of(
            "como recorro la lista con un bucle for",
            "como recorro la lista con un bucle for",
            "ahora quiero ordenar los elementos alfabeticamente");
    assertThat(FlowSignals.repeatedMessages(texts)).isEqualTo(1);
  }

  @Test
  void shortMessagesAreNeverComparedAsRepeats() {
    assertThat(FlowSignals.repeatedMessages(List.of("hola tutor", "hola tutor"))).isZero();
  }

  @Test
  void aMessageBuildsOnTheTutorWhenItReusesTwoContentWords() {
    var builds = new Exchange("la lista nula rompe el bucle", "revisa la lista y el bucle", null, null);
    var unrelated = new Exchange("gracias por todo", "revisa la lista y el bucle", null, null);
    var first = new Exchange("la lista nula rompe el bucle", "", null, null);
    assertThat(FlowSignals.buildsOnTutor(builds)).isTrue();
    assertThat(FlowSignals.buildsOnTutor(unrelated)).isFalse();
    assertThat(FlowSignals.buildsOnTutor(first)).isFalse();
  }

  @Test
  void aPauseNeedsBothTimesAndAtLeastFifteenSeconds() {
    var paused = new Exchange("a", "b", T0.plusSeconds(30), T0);
    var quick = new Exchange("a", "b", T0.plusSeconds(5), T0);
    var untimed = new Exchange("a", "b", null, T0);
    var noTutor = new Exchange("a", "", T0.plusSeconds(30), null);
    assertThat(FlowSignals.pausedBeforeAsking(paused)).isTrue();
    assertThat(FlowSignals.pausedBeforeAsking(quick)).isFalse();
    assertThat(FlowSignals.pausedBeforeAsking(untimed)).isFalse();
    assertThat(FlowSignals.pausedBeforeAsking(noTutor)).isFalse();
  }

  @Test
  void aLongSilenceStartsANewSession() {
    List<Instant> times = Arrays.asList(T0, T0.plusSeconds(60), T0.plusSeconds(7200), null);
    assertThat(FlowSignals.sessions(times)).isEqualTo(2);
    assertThat(FlowSignals.sessions(List.of(T0, T0.plusSeconds(60)))).isEqualTo(1);
    assertThat(FlowSignals.sessions(Arrays.asList((Instant) null))).isZero();
  }
}
