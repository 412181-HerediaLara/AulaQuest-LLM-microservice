package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ResourceChangedSignals.Pending;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ResourceChangedSignals.Signal;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.yaml.snakeyaml.Yaml;

class ResourceChangedSignalsTest {
  private static final UUID COURSE = UUID.fromString("1c07cc86-2beb-493e-b134-a24ab1823cc0");
  private static final String TRACEPARENT = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

  @AfterEach
  void clear() {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.clearSynchronization();
    }
    MDC.clear();
  }

  @Test
  void withoutATransactionTheCourseSignalIsWrittenAtOnceWithItsTrace() {
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, "req-1");
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, TRACEPARENT);

    ResourceChangedSignals.credits(jdbc, COURSE);

    String key = ResourceChangedSignals.COURSE_AI_CREDITS + ":" + COURSE;
    verify(jdbc).update(contains("o.organization_id is not null"), any(UUID.class), eq("llm.events"), eq(key),
        eq("RESOURCE_CHANGED"), eq("llm-service"), eq("llm.course-ai-credits"), eq(COURSE.toString()),
        eq("course_staff"), eq("req-1"), eq(TRACEPARENT), eq(COURSE.toString()), eq(10), eq("RESOURCE_CHANGED"),
        eq(key));
  }

  @Test
  void anAiCallSignalsThePlatformAndItsCourse() {
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, "bad\nid");

    ResourceChangedSignals.aiCall(jdbc, COURSE);

    verify(jdbc).update(contains("'{}'::jsonb"), any(UUID.class), eq("llm.events"), eq("llm.ai-consumption"),
        eq("RESOURCE_CHANGED"), eq("llm-service"), eq("llm.ai-consumption"), eq("platform_admins"), eq(null),
        eq(null), eq(10), eq("RESOURCE_CHANGED"), eq("llm.ai-consumption"));
    verify(jdbc).update(contains("o.organization_id is not null"), any(UUID.class), eq("llm.events"),
        eq("llm.course-ai-consumption:" + COURSE), eq("RESOURCE_CHANGED"), eq("llm-service"),
        eq("llm.course-ai-consumption"), eq(COURSE.toString()), eq("course_staff"), eq(null), eq(null),
        eq(COURSE.toString()), eq(10), eq("RESOURCE_CHANGED"), eq("llm.course-ai-consumption:" + COURSE));
  }

  @Test
  void aCallWithoutCourseOnlySignalsThePlatform() {
    ResourceChangedSignals.aiCall(jdbc, null);

    verify(jdbc, times(1)).update(anyString(), any(Object[].class));
    verify(jdbc, never()).update(contains("o.organization_id is not null"), any(Object[].class));
  }

  @Test
  void creditsWithoutCourseDoNothing() {
    ResourceChangedSignals.credits(jdbc, null);

    verifyNoInteractions(jdbc);
  }

  @Test
  void insideATransactionTheSignalsWaitForTheCommitAndAreWrittenOnce() {
    TransactionSynchronizationManager.initSynchronization();

    ResourceChangedSignals.credits(jdbc, COURSE);
    ResourceChangedSignals.credits(jdbc, COURSE);
    ResourceChangedSignals.aiCall(jdbc, COURSE);

    verifyNoInteractions(jdbc);
    List<TransactionSynchronization> registered = TransactionSynchronizationManager.getSynchronizations();
    assertThat(registered).hasSize(1);
    Pending pending = (Pending) registered.getFirst();
    assertThat(pending.signals()).containsExactly(
        new Signal(ResourceChangedSignals.COURSE_AI_CREDITS, COURSE),
        new Signal(ResourceChangedSignals.AI_CONSUMPTION, null),
        new Signal(ResourceChangedSignals.COURSE_AI_CONSUMPTION, COURSE));

    pending.beforeCommit(false);

    verify(jdbc, times(3)).update(anyString(), any(Object[].class));
  }

  @Test
  void aFailedSignalNeverReachesTheCaller() {
    when(jdbc.update(anyString(), any(Object[].class))).thenThrow(new QueryTimeoutException("outbox lento"));

    assertThatCode(() -> ResourceChangedSignals.credits(jdbc, COURSE)).doesNotThrowAnyException();
  }

  @Test
  void aReadOnlyTransactionWritesNothing() {
    Pending pending = new Pending(jdbc);
    pending.add(new Signal(ResourceChangedSignals.AI_CONSUMPTION, null));

    pending.beforeCommit(true);

    verifyNoInteractions(jdbc);
  }

  @Test
  void theMessageKeyIsTheResourceAndItsScope() {
    assertThat(new Signal("llm.ai-consumption", null).messageKey()).isEqualTo("llm.ai-consumption");
    assertThat(new Signal("llm.course-ai-credits", COURSE).messageKey())
        .isEqualTo("llm.course-ai-credits:" + COURSE);
  }

  @Test
  void theContractDeclaresTheEmittedResourcesAndAudiences() throws IOException {
    Map<?, ?> document = new Yaml().load(Files.readString(contract()));
    Map<?, ?> schemas = (Map<?, ?>) ((Map<?, ?>) document.get("components")).get("schemas");
    Map<?, ?> schema = (Map<?, ?>) schemas.get("ResourceChangedEvent");
    Map<?, ?> body = (Map<?, ?>) ((List<?>) schema.get("allOf")).get(1);
    Map<?, ?> properties = (Map<?, ?>) body.get("properties");
    assertThat(((Map<?, ?>) properties.get("event_type")).get("const")).isEqualTo(ResourceChangedSignals.EVENT_TYPE);
    Map<?, ?> payload = (Map<?, ?>) ((Map<?, ?>) properties.get("payload")).get("properties");

    assertThat(strings(((Map<?, ?>) payload.get("resource")).get("enum"))).containsExactlyInAnyOrder(
        ResourceChangedSignals.AI_CONSUMPTION, ResourceChangedSignals.COURSE_AI_CONSUMPTION,
        ResourceChangedSignals.COURSE_AI_CREDITS);
    assertThat(strings(((Map<?, ?>) payload.get("audience")).get("enum"))).containsExactlyInAnyOrder(
        ResourceChangedSignals.COURSE_STAFF, ResourceChangedSignals.PLATFORM_ADMINS);
    Map<?, ?> operations = (Map<?, ?>) document.get("operations");
    assertThat(operations.containsKey("publishResourceChanged")).isTrue();
  }

  private static List<String> strings(Object values) {
    return ((List<?>) values).stream().map(Object::toString).toList();
  }

  private static Path contract() {
    Path fromModule = Path.of("..", "docs", "contracts", "llm-service.asyncapi.yaml");
    return Files.exists(fromModule) ? fromModule : Path.of("docs", "contracts", "llm-service.asyncapi.yaml");
  }
}
