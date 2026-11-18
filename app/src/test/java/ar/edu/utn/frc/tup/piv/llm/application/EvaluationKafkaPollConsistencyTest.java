package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/** El listener de `ATTEMPT_CLOSED` evalúa dentro del hilo de consumo. Una evaluación
 * puede tardar dos veces el timeout del modelo (la llamada y su único reintento por
 * error de esquema); si el lote supera `max.poll.interval.ms`, Kafka expulsa al
 * consumidor y reentrega. Este test fija la relación entre los tres valores. */
class EvaluationKafkaPollConsistencyTest {

  /** Llamadas del evaluador por intento en el peor caso: la inicial y un reintento. */
  private static final int CALLS_PER_EVALUATION = 2;
  /** Valor por defecto de un `${VARIABLE:valor}`. */
  private static final Pattern DEFAULT_VALUE = Pattern.compile("^\\$\\{[A-Z0-9_]+:(\\d+)}$");

  @Test
  void aPollBatchOfEvaluationsFitsInTheMaxPollInterval() throws IOException {
    long evaluationTimeoutMs = defaultOf("llm.evaluation.timeout-ms");
    long maxPollRecords = defaultOf("spring.kafka.consumer.max-poll-records");
    long maxPollIntervalMs = defaultOf("spring.kafka.consumer.properties.max.poll.interval.ms");

    long worstBatchMs = maxPollRecords * CALLS_PER_EVALUATION * evaluationTimeoutMs;

    assertThat(maxPollIntervalMs).isGreaterThanOrEqualTo(worstBatchMs);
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
