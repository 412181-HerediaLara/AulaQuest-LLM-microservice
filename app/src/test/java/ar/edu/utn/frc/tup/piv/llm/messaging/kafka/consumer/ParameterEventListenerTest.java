package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.ParameterCache;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.ParameterCatalog;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.ConsumerSeekAware.ConsumerSeekCallback;

class ParameterEventListenerTest {
  private static final String KEY = ParameterCatalog.CHAT_MAX_MESSAGES_PER_EXERCISE;
  private final ParameterCache cache = new ParameterCache();

  private static final UUID ORG_A = UUID.fromString("aaaaaaaa-0000-4000-8000-00000000000a");
  private static final UUID ORG_B = UUID.fromString("bbbbbbbb-0000-4000-8000-00000000000b");
  private static final UUID COURSE_A = UUID.fromString("cccccccc-0000-4000-8000-00000000000a");
  private static final UUID COURSE_B = UUID.fromString("cccccccc-0000-4000-8000-00000000000b");
  private final CourseOrganizationQueryPort owners = mock(CourseOrganizationQueryPort.class);
  private final Par14Thresholds par14;
  private final ParameterEventListener listener;

  ParameterEventListenerTest() {
    when(owners.find(COURSE_A)).thenReturn(Optional.of(ORG_A));
    when(owners.find(COURSE_B)).thenReturn(Optional.of(ORG_B));
    par14 = new Par14Thresholds(null, owners);
    listener = new ParameterEventListener(cache, par14, new ObjectMapper());
  }

  /** The envelope carries {@code organization_id}; a null one is a platform event. */
  private static String eventFor(UUID organizationId, String key, String value, String changedAt) {
    return "{\"event_type\":\"GLOBAL_CONFIGURATION_CHANGED\",\"organization_id\":"
        + (organizationId == null ? "null" : "\"" + organizationId + "\"")
        + ",\"payload\":{\"param_key\":\"" + key + "\",\"new_value\":" + value
        + ",\"changed_at\":\"" + changedAt + "\"}}";
  }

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

    assertThat(par14.forPlatformRun().dimension()).isEqualTo(9);
    assertThat(par14.forPlatformRun().average()).isEqualByComparingTo("4");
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

    assertThat(par14.forPlatformRun().dimension()).isEqualTo(9);
    assertThat(par14.forPlatformRun().average()).isEqualByComparingTo("4");
  }

  @Test
  void anInvalidPar14DoesNotCreateAFallbackThreshold() {
    listener.onMessage(event("GLOBAL_CONFIGURATION_CHANGED",
        "{\"param_key\":\"PAR-14\",\"value\":{\"promedio\":4},\"version\":3}"));

    assertThatThrownBy(par14::forPlatformRun)
        .isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(((CodedException) error).code()).isEqualTo("SERVICE_UNAVAILABLE"));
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

  @Test
  void anEventForOrganizationAChangesOnlyAAndNeitherBNorThePlatformDefault() {
    listener.onMessage(eventFor(null, KEY, "\"20\"", "2026-10-25T10:00:00Z"));
    listener.onMessage(eventFor(ORG_B, KEY, "\"7\"", "2026-10-25T10:00:00Z"));

    listener.onMessage(eventFor(ORG_A, KEY, "\"40\"", "2026-10-25T11:00:00Z"));

    assertThat(cache.published(ORG_A, KEY)).hasValue(40);
    assertThat(cache.published(ORG_B, KEY)).hasValue(7);
    assertThat(cache.published(null, KEY)).hasValue(20);
  }

  @Test
  void aPlatformEventSetsTheDefaultAndDoesNotOverwriteAnOrganizationOverride() {
    listener.onMessage(eventFor(ORG_A, KEY, "\"40\"", "2026-10-25T10:00:00Z"));

    listener.onMessage(eventFor(null, KEY, "\"25\"", "2026-10-25T11:00:00Z"));

    assertThat(cache.published(ORG_A, KEY)).hasValue(40);
    assertThat(cache.published(ORG_B, KEY)).hasValue(25);
  }

  @Test
  void aRedeliveredOrganizationEventIsIdempotent() {
    String message = eventFor(ORG_A, KEY, "\"40\"", "2026-10-25T10:00:00Z");
    listener.onMessage(message);
    listener.onMessage(message);

    assertThat(cache.published(ORG_A, KEY)).hasValue(40);
    assertThat(cache.published(ORG_B, KEY)).isEmpty();
  }

  @Test
  void anOrganizationPar14EventDoesNotTouchAnotherOrganizationOrThePlatform() {
    listener.onMessage(eventFor(ORG_A, "PAR-14", "\"{\\\"average\\\":4,\\\"dimension\\\":9}\"",
        "2026-10-25T10:00:00Z"));

    assertThat(par14.current(COURSE_A).dimension()).isEqualTo(9);
    assertThatThrownBy(() -> par14.current(COURSE_B))
        .isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(((CodedException) error).code()).isEqualTo("SERVICE_UNAVAILABLE"));
    assertThatThrownBy(par14::forPlatformRun)
        .isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(((CodedException) error).code()).isEqualTo("SERVICE_UNAVAILABLE"));
  }

  @Test
  void aMalformedOrganizationIdIsDiscardedInsteadOfBecomingAPlatformEvent() {
    listener.onMessage("{\"event_type\":\"GLOBAL_CONFIGURATION_CHANGED\",\"organization_id\":\"not-a-uuid\","
        + "\"payload\":{\"param_key\":\"" + KEY + "\",\"new_value\":\"99\"}}");

    assertThat(cache.published(null, KEY)).isEmpty();
    assertThat(cache.published(ORG_A, KEY)).isEmpty();
  }

  @Test
  void anOrganizationDefinitionIsNotAValueAndIsIgnored() {
    listener.onMessage("{\"event_type\":\"PARAMETER_DEFINITION_CREATED\",\"organization_id\":\"" + ORG_A
        + "\",\"payload\":{\"param_key\":\"" + KEY + "\",\"default_value\":\"3\"}}");

    assertThat(cache.published(ORG_A, KEY)).isEmpty();
    assertThat(cache.published(null, KEY)).isEmpty();
  }
}
