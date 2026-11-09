package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class EvaluatorModelEventsTest {
  private final UUID organization = UUID.randomUUID();

  @Test
  void subscribeRegistersEmittersAndBroadcastDropsBrokenOnes() throws Exception {
    var events = new EvaluatorModelEvents();
    assertThat(events.subscribe(organization)).isNotNull();
    assertThat(events.subscribe(null)).isNotNull();

    SseEmitter healthy = mock(SseEmitter.class);
    SseEmitter broken = mock(SseEmitter.class);
    doThrow(new IOException("closed")).when(broken).send(any(SseEmitter.SseEventBuilder.class));
    var subscribers = subscribers(events);
    var healthySubscriber = new EvaluatorModelEvents.Subscriber(healthy, organization);
    var brokenSubscriber = new EvaluatorModelEvents.Subscriber(broken, organization);
    subscribers.add(healthySubscriber);
    subscribers.add(brokenSubscriber);

    events.activeModelChanged(organization, "payload");

    assertThat(subscribers).contains(healthySubscriber).doesNotContain(brokenSubscriber);
    verify(healthy).send(any(SseEmitter.SseEventBuilder.class));
  }

  // The event carries the key's name: another organization, or a subscriber
  // without one, never receives it.
  @Test
  void onlyTheActivatingOrganizationHearsTheChange() throws Exception {
    var events = new EvaluatorModelEvents();
    SseEmitter foreign = mock(SseEmitter.class);
    SseEmitter unscoped = mock(SseEmitter.class);
    var subscribers = subscribers(events);
    subscribers.add(new EvaluatorModelEvents.Subscriber(foreign, UUID.randomUUID()));
    subscribers.add(new EvaluatorModelEvents.Subscriber(unscoped, null));

    events.activeModelChanged(organization, "payload");
    events.activeModelChanged(null, "payload");

    verify(foreign, never()).send(any(SseEmitter.SseEventBuilder.class));
    verify(unscoped, never()).send(any(SseEmitter.SseEventBuilder.class));
    assertThat(subscribers).hasSize(2);
  }

  @SuppressWarnings("unchecked")
  private static Set<EvaluatorModelEvents.Subscriber> subscribers(EvaluatorModelEvents events) throws Exception {
    Field field = EvaluatorModelEvents.class.getDeclaredField("subscribers");
    field.setAccessible(true);
    return (Set<EvaluatorModelEvents.Subscriber>) field.get(events);
  }
}
