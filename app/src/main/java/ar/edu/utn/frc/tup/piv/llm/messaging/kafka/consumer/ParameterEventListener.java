package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.ParameterCache;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

/** Guarda en la caché los valores que fija Backoffice.
 * Atiende {@code PARAMETER_DEFINITION_CREATED} y
 * {@code GLOBAL_CONFIGURATION_CHANGED}. Descarta con aviso lo ajeno, las
 * claves no declaradas y lo roto: nunca lanza, para no frenar la partición. */
@Component
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled",
    havingValue = "true")
public class ParameterEventListener implements ConsumerSeekAware {

  /** Grupo propio, distinto del resto de los consumidores de Tema 07. */
  static final String CONSUMER_GROUP = "tema-07-llm-service-parameter-group";
  /** Únicos eventos de administración que nos interesan. */
  private static final Set<String> EVENTS = Set.of(
      "PARAMETER_DEFINITION_CREATED", "GLOBAL_CONFIGURATION_CHANGED");
  /** Logger de esta clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(ParameterEventListener.class);

  /** Valores vigentes de los parámetros. */
  private final ParameterCache cache;
  /** Umbrales de calibración (PAR-14). */
  private final Par14Thresholds par14;
  /** Parser del envelope. */
  private final ObjectMapper mapper;

  /** @param cacheParam caché de valores
   * @param par14Param umbrales de calibración (PAR-14)
   * @param mapperParam parser del envelope */
  public ParameterEventListener(ParameterCache cacheParam,
      Par14Thresholds par14Param,
      ObjectMapper mapperParam) {
    cache = cacheParam;
    par14 = par14Param;
    mapper = mapperParam;
  }

  /** {@inheritDoc} */
  @Override
  public void onPartitionsAssigned(Map<TopicPartition, Long> assignments,
      ConsumerSeekCallback callback) {
    // La caché vive en memoria: tras un reinicio el offset commiteado
    // saltaría los valores ya publicados. La versión vuelve idempotente la relectura.
    callback.seekToBeginning(assignments.keySet());
  }

  /** @param rawValue envelope serializado */
  @KafkaListener(topics = "${llm.parameters.administration-topic:"
      + KafkaTopics.ADMINISTRATION_EVENTS + "}", groupId = CONSUMER_GROUP)
  public void onMessage(@Payload String rawValue) {
    try {
      JsonNode envelope = mapper.readTree(rawValue);
      if (!EVENTS.contains(envelope.path("event_type").asText(null))) {
        return;
      }
      JsonNode payload = envelope.path("payload");
      JsonNode value = firstPresent(payload, "new_value", "value",
          "default_value");
      if (!payload.hasNonNull("param_key") || value == null) {
        LOG.warn("Evento de parámetro incompleto: descartado");
        return;
      }
      String key = payload.get("param_key").asText();
      long version = versionOf(payload);
      if (Par14Thresholds.KEY.equals(key)) {
        if (!par14.update(value, version)) {
          LOG.debug("PAR-14 ignorado (versión vieja o valor inválido)");
        }
      } else if (!cache.update(key, value.asText(), version)) {
        LOG.debug("Parámetro ignorado (ajeno o versión vieja) [{}]", key);
      }
    } catch (Exception malformed) {
      LOG.warn("Mensaje de administration.events ilegible: descartado",
          malformed);
    }
  }

  /** Backoffice publica {@code new_value}; los otros son del contrato viejo.
   * @param payload payload del evento
   * @param names campos a probar, en orden
   * @return el primer campo con valor, o nulo */
  private static JsonNode firstPresent(JsonNode payload, String... names) {
    for (String name : names) {
      if (payload.hasNonNull(name)) {
        return payload.get(name);
      }
    }
    return null;
  }

  /** Backoffice no manda versión: se ordena por {@code changed_at}.
   * @param payload payload del evento
   * @return la versión, o la hora de llegada si no hay ninguna */
  private static long versionOf(JsonNode payload) {
    if (payload.path("version").canConvertToLong()) {
      return payload.get("version").asLong();
    }
    try {
      return Instant.parse(payload.path("changed_at").asText("")).toEpochMilli();
    } catch (DateTimeParseException missing) {
      return System.currentTimeMillis();
    }
  }
}
