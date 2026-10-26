package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.ParameterCache;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.ParameterCatalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Set;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.ConsumerSeekAware.ConsumerSeekCallback;

class ParameterEventListenerTest {
  private static final String KEY = ParameterCatalog.CHAT_MAX_MESSAGES_PER_EXERCISE;
  private final ParameterCache cache = new ParameterCache();
  private final Par14Thresholds par14 = new Par14Thresholds();
  private final ParameterEventListener listener = new ParameterEventListener(cache, par14, new ObjectMapper());

  private static String event(String type, String payload) {
    return "{\"event_type\":\"" + type + "\",\"payload\":" + payload + "}";
  }

  /** El payload tal como lo publica Backoffice (contratos-kafka v8 4.10). */
  private static String real(String key, String newValue, String changedAt) {
    return event("GLOBAL_CONFIGURATION_CHANGED", "{\"param_key\":\"" + key
        + "\",\"old_value\":null,\"new_value\":" + newValue
        + ",\"changed_by\":\"usr-1\",\"changed_at\":\"" + changedAt + "\"}");
  }

  @Test
  void theRealBackofficePayloadUpdatesAnIntegerParameter() {
    listener.onMessage(real(KEY, "\"25\"", "2026-10-25T10:00:00Z"));

    assertThat(cache.integer(KEY)).isEqualTo(25);
  }

  @Test
  void theRealBackofficePayloadUpdatesPar14FromItsJsonText() {
    listener.onMessage(real("PAR-14", "\"{\\\"average\\\":4,\\\"dimension\\\":9}\"",
        "2026-10-25T10:00:00Z"));

    assertThat(par14.current().dimension()).isEqualTo(9);
    assertThat(par14.current().average()).isEqualByComparingTo("4");
  }

  @Test
  void anOlderChangedAtDoesNotOverwriteANewerOne() {
    listener.onMessage(real(KEY, "\"30\"", "2026-10-25T10:00:00Z"));
    listener.onMessage(real(KEY, "\"8\"", "2026-10-25T09:00:00Z"));

    assertThat(cache.integer(KEY)).isEqualTo(30);
  }

  @Test
  void aPayloadWithoutChangedAtStillAppliesAndNullNewValueIsDiscarded() {
    listener.onMessage(event("GLOBAL_CONFIGURATION_CHANGED",
        "{\"param_key\":\"" + KEY + "\",\"new_value\":\"12\"}"));
    assertThat(cache.integer(KEY)).isEqualTo(12);

    listener.onMessage(real(KEY, "null", "2026-10-25T10:00:00Z"));
    assertThat(cache.integer(KEY)).isEqualTo(12);
  }

  @Test
  void anIntegerVersionDoesNotCompeteWithChangedAtWhenBackofficeAddsIt() {
    listener.onMessage(real(KEY, "\"30\"", "2026-10-25T10:00:00Z"));
    listener.onMessage(event("GLOBAL_CONFIGURATION_CHANGED", "{\"param_key\":\"" + KEY
        + "\",\"new_value\":\"40\",\"value\":\"40\",\"version\":3,\"changed_at\":\"2026-10-25T11:00:00Z\"}"));

    assertThat(cache.integer(KEY)).isEqualTo(40);
  }

  @Test
  void withoutChangedAtTheEnvelopeTimestampOrdersSoAReplayKeepsTheNewestValue() {
    String older = "{\"event_type\":\"GLOBAL_CONFIGURATION_CHANGED\",\"timestamp\":\"2026-10-25T09:00:00Z\","
        + "\"payload\":{\"param_key\":\"" + KEY + "\",\"new_value\":\"10\"}}";
    String newer = real(KEY, "\"30\"", "2026-10-25T10:00:00Z");

    for (int pass = 0; pass < 2; pass++) {
      listener.onMessage(older);
      listener.onMessage(newer);
    }

    assertThat(cache.integer(KEY)).isEqualTo(30);
  }

  @Test
  void par14GoesToTheCalibrationThresholdsNotToTheCache() {
    listener.onMessage(event("GLOBAL_CONFIGURATION_CHANGED",
        "{\"param_key\":\"PAR-14\",\"value\":{\"average\":4,\"dimension\":9},\"version\":3}"));

    assertThat(par14.current().dimension()).isEqualTo(9);
    assertThat(par14.current().average()).isEqualByComparingTo("4");
  }

  @Test
  void anInvalidPar14KeepsTheUsualThresholds() {
    listener.onMessage(event("GLOBAL_CONFIGURATION_CHANGED",
        "{\"param_key\":\"PAR-14\",\"value\":{\"promedio\":4},\"version\":3}"));

    assertThat(par14.current().dimension()).isEqualTo(10);
  }

  @Test
  void assignedPartitionsAreReplayedFromTheBeginningToRebuildTheCache() {
    var callback = mock(ConsumerSeekCallback.class);
    var partition = new TopicPartition("administration.events", 0);

    listener.onPartitionsAssigned(Map.of(partition, 42L), callback);

    verify(callback).seekToBeginning(Set.of(partition));
  }

  @Test
  void aGlobalConfigurationChangeUpdatesTheValue() {
    listener.onMessage(event("GLOBAL_CONFIGURATION_CHANGED", "{\"param_key\":\"" + KEY + "\",\"value\":20,\"version\":2}"));

    assertThat(cache.integer(KEY)).isEqualTo(20);
  }

  @Test
  void aDefinitionCreatedFallsBackToItsDefaultValue() {
    listener.onMessage(event("PARAMETER_DEFINITION_CREATED",
        "{\"param_key\":\"" + KEY + "\",\"default_value\":\"12\",\"version\":1}"));

    assertThat(cache.integer(KEY)).isEqualTo(12);
  }

  @Test
  void anOutOfOrderOlderVersionDoesNotOverwrite() {
    listener.onMessage(event("GLOBAL_CONFIGURATION_CHANGED", "{\"param_key\":\"" + KEY + "\",\"value\":30,\"version\":5}"));
    listener.onMessage(event("GLOBAL_CONFIGURATION_CHANGED", "{\"param_key\":\"" + KEY + "\",\"value\":8,\"version\":4}"));

    assertThat(cache.integer(KEY)).isEqualTo(30);
  }

  @Test
  void foreignEventsAndUnknownKeysAreIgnoredWithoutFailing() {
    assertThatCode(() -> {
      listener.onMessage(event("SOMETHING_ELSE", "{\"param_key\":\"" + KEY + "\",\"value\":99,\"version\":9}"));
      listener.onMessage(event("GLOBAL_CONFIGURATION_CHANGED", "{\"param_key\":\"PAR-02\",\"value\":1,\"version\":1}"));
      listener.onMessage(event("GLOBAL_CONFIGURATION_CHANGED", "{\"param_key\":\"t07.nope\",\"value\":1,\"version\":1}"));
    }).doesNotThrowAnyException();

    assertThat(cache.integer(KEY)).isEqualTo(15);
  }

  @Test
  void brokenOrIncompleteMessagesAreDiscardedWithoutFailing() {
    assertThatCode(() -> {
      listener.onMessage("{not json");
      listener.onMessage("");
      listener.onMessage(event("GLOBAL_CONFIGURATION_CHANGED", "{\"value\":1,\"version\":1}"));
      listener.onMessage(event("GLOBAL_CONFIGURATION_CHANGED", "{\"param_key\":\"" + KEY + "\",\"version\":1}"));
    }).doesNotThrowAnyException();

    assertThat(cache.integer(KEY)).isEqualTo(15);
  }
}
