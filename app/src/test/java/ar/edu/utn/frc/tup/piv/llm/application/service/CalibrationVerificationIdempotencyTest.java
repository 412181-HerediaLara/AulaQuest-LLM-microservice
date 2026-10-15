package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationVerificationIdempotencyTest {
  private final IdempotencyRepository repository = mock(IdempotencyRepository.class);
  private final CalibrationVerificationIdempotency service =
      new CalibrationVerificationIdempotency(repository, new ObjectMapper());

  @Test
  void delegatesReplayCompletionReleaseAndConvertsStoredJson() {
    var actor = new CallerIdentity("admin-service", UUID.randomUUID(), "req-1", null);
    UUID key = UUID.randomUUID();
    UUID resource = UUID.randomUUID();
    var response = new StoredResponse("ok");
    var json = new ObjectMapper().valueToTree(response);
    when(repository.replay("operation", actor, key, "hash")).thenReturn(Optional.of(json));

    assertThat(service.replay("operation", actor, key, "hash")).contains(json);
    assertThat(service.convert(json, StoredResponse.class)).isEqualTo(response);
    service.complete("operation", actor, key, resource, response);
    service.release("operation", actor, key);

    verify(repository).complete(eq("operation"), eq(actor), eq(key), eq(resource), any());
    verify(repository).release("operation", actor, key);
  }

  private record StoredResponse(String status) { }
}
