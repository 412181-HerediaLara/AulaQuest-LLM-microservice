package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.kafka.annotation.KafkaListener;

/** LLM-004: los cinco consumidores de notificaciones leen {@code llm.events},
 * donde publica {@code EvaluationOutcomeRecorder}, y no el tópico inexistente
 * {@code evaluation-events}. Arrancan desde {@code latest} para que el primer
 * deploy con estos grupos no relea el historial de {@code llm.events}. */
class NotificationListenersTopicTest {

  @ParameterizedTest
  @ValueSource(classes = {
      IncidentNotificationListener.class,
      RetryExhaustedNotificationListener.class,
      ScoreModifierAppliedListener.class,
      ScoreResolvedNotificationListener.class,
      SkillIncidentCloneListener.class})
  void listensToLlmEventsFromLatestWithItsOwnGroup(Class<?> listenerType) {
    KafkaListener listener = kafkaListenerOf(listenerType);

    assertThat(listener.topics()).containsExactly(KafkaTopics.LLM_EVENTS);
    assertThat(listener.properties()).contains("auto.offset.reset=latest");
    assertThat(listener.groupId()).isNotBlank().startsWith("llm-service-");
    assertThat(listener.containerFactory())
        .isEqualTo("f5NotificationKafkaListenerContainerFactory");
  }

  @Test
  void everyNotificationListenerKeepsADistinctConsumerGroup() {
    List<String> groups = List.of(
        IncidentNotificationListener.CONSUMER_GROUP,
        RetryExhaustedNotificationListener.CONSUMER_GROUP,
        ScoreModifierAppliedListener.CONSUMER_GROUP,
        ScoreResolvedNotificationListener.CONSUMER_GROUP,
        SkillIncidentCloneListener.CONSUMER_GROUP);

    assertThat(groups).doesNotHaveDuplicates();
  }

  private static KafkaListener kafkaListenerOf(Class<?> listenerType) {
    List<KafkaListener> found = Arrays.stream(listenerType.getDeclaredMethods())
        .map((Method method) -> method.getAnnotation(KafkaListener.class))
        .filter(annotation -> annotation != null)
        .toList();
    assertThat(found).hasSize(1);
    return found.get(0);
  }
}
