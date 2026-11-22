package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import java.io.IOException;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/** El listener de `ATTEMPT_CLOSED` evalúa dentro del hilo de consumo. Con el equipo, el peor
 * intento hace, una detrás de otra, las llamadas de A (hasta el máximo de la regla escalonada),
 * la de B y la del árbitro, y cada una puede gastar su timeout y un reintento. Si el lote supera
 * `max.poll.interval.ms`, Kafka expulsa al consumidor y reentrega; si supera el lease del reintento
 * diferido, otra réplica evalúa el mismo intento. Este test fija la relación entre esos valores. */
class EvaluationKafkaPollConsistencyTest {

  /** Llamadas de B y del árbitro por intento. */
  private static final int TEAM_CALLS_BESIDES_A = 2;
  /** Intentos de cada llamada: la inicial y su único reintento. */
  private static final int ATTEMPTS_PER_CALL = 2;
  /** Valor por defecto de un `${VARIABLE:valor}`. */
  private static final Pattern DEFAULT_VALUE = Pattern.compile("^\\$\\{[A-Z0-9_]+:(\\d+)}$");

  /** Peor intento del equipo, en serie y sin solapar a A con B (cota superior de la ruta crítica). */
  private static long worstEvaluationMs() throws IOException {
    long callTimeoutMs = Math.max(defaultOf("llm.evaluation.timeout-ms"), defaultOf("llm.calibration.call-timeout-ms"));
    long aCalls = defaultOf("llm.calibration.staged.max-calls");
    return (aCalls + TEAM_CALLS_BESIDES_A) * ATTEMPTS_PER_CALL * callTimeoutMs;
  }

  @Test
  void aPollBatchOfTeamEvaluationsFitsInTheMaxPollInterval() throws IOException {
    long maxPollRecords = defaultOf("spring.kafka.consumer.max-poll-records");
    long maxPollIntervalMs = defaultOf("spring.kafka.consumer.properties.max.poll.interval.ms");

    assertThat(maxPollIntervalMs).isGreaterThanOrEqualTo(maxPollRecords * worstEvaluationMs());
  }

  @Test
  void theDeferredRetryLeaseOutlastsTheWorstTeamEvaluation() throws IOException {
    long leaseMs = Duration.ofMinutes(defaultOf("llm.evaluation.deferred-retry.lease-minutes")).toMillis();

    assertThat(leaseMs).isGreaterThan(worstEvaluationMs());
  }

  @Test
  void theModelUsesTheRealMaximumOfCallsOfTheRule() throws IOException {
    // Si la regla sube su tope, el modelo de arriba tiene que seguirlo: se lee de la misma fuente.
    assertThat(defaultOf("llm.calibration.staged.max-calls")).isEqualTo(StagedScoringRule.DEFAULT_MAX_CALLS);
  }

  /** Lee el valor por defecto de una propiedad de `application.yml`. */
  private static long defaultOf(String property) throws IOException {
    var sources = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
    for (PropertySource<?> source : sources) {
      Object raw = source.getProperty(property);
      if (raw != null) {
        Matcher matcher = DEFAULT_VALUE.matcher(raw.toString());
        assertThat(matcher.matches()).as("%s debe ser ${VARIABLE:número}", property).isTrue();
        return Long.parseLong(matcher.group(1));
      }
    }
    throw new AssertionError("application.yml no define " + property);
  }
}
