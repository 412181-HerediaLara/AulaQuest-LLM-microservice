package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringExpiredException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringFailedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringNotReadyException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringRequestStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AuthoringRequestServiceTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final AuthoringHashes hashes = new AuthoringHashes(mapper);
  private final ChangeSetJsonReader reader = new ChangeSetJsonReader(mapper);
  private final AuthoringRequestStore store = mock(AuthoringRequestStore.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final UUID cohort = UUID.randomUUID();
  private final UUID challenge = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final CallerIdentity actor =
      new CallerIdentity("practical-challenge-service", teacher, "req-1", "trace");
  private AuthoringRequestService service;
  private SnapshotFile file;
  private AuthoringRequestService.Command command;

  @BeforeEach
  void setUp() {
    service = new AuthoringRequestService(store, hashes, reader, guard);
    file = new SnapshotFile("README.md", "# Hola\n", hashes.sha256("# Hola\n"));
    command =
        new AuthoringRequestService.Command(
            challenge,
            "base-1",
            hashes.manifestSha256(List.of(file)),
            "Agregá validaciones",
            List.of(file));
  }

  @Test
  void aCourseWithoutAiIsRejectedBeforeEnqueueing() {
    CourseAiGuard guard = mock(CourseAiGuard.class);
    doThrow(new CourseAiDisabledException(cohort, AiCallDomain.AUTHORING))
        .when(guard)
        .requireAi(cohort, AiCallDomain.AUTHORING);
    var gated = new AuthoringRequestService(store, hashes, reader, guard);

    assertThatThrownBy(() -> gated.request(cohort, command, "key", actor))
        .isInstanceOf(CourseAiDisabledException.class);

    verify(store).findByKey(cohort, teacher, "key");
    verify(store, never()).saveIfAbsent(any());
  }

  @Test
  void createsANewDurableRequest() {
    when(store.findByKey(cohort, teacher, "key")).thenReturn(Optional.empty());
    when(store.saveIfAbsent(any()))
        .thenAnswer(invocation -> {
          AuthoringRequestStore.NewRequest newRequest = invocation.getArgument(0);
          return new AuthoringRequestStore.Saved(
              request(newRequest.payloadSha256(), AuthoringStatus.PENDING, null),
              newRequest.payloadSha256(),
              true);
        });

    var accepted = service.request(cohort, command, "key", actor);

    assertThat(accepted.created()).isTrue();
    assertThat(accepted.request().status()).isEqualTo(AuthoringStatus.PENDING);
    verify(store).saveIfAbsent(any());
  }

  @Test
  void replaysTheSameKeyAndPayloadWithoutCreatingAnotherRequest() {
    String payload = hashes.payloadSha256(
        challenge, "base-1", command.snapshotSha256(), "Agregá validaciones", List.of(file));
    var saved =
        new AuthoringRequestStore.Saved(
            request(payload, AuthoringStatus.GENERATING, null), payload, false);
    when(store.findByKey(cohort, teacher, "key")).thenReturn(Optional.of(saved));
    doThrow(new CourseAiDisabledException(cohort, AiCallDomain.AUTHORING))
        .when(guard)
        .requireAi(cohort, AiCallDomain.AUTHORING);

    var accepted = service.request(cohort, command, "key", actor);

    assertThat(accepted.created()).isFalse();
    verify(store, never()).saveIfAbsent(any());
    verify(guard, never()).requireAi(any(), any());
  }

  @Test
  void reusingTheKeyWithAnotherPayloadIsRejected() {
    var saved =
        new AuthoringRequestStore.Saved(
            request("other", AuthoringStatus.PENDING, null), "other", false);
    when(store.findByKey(cohort, teacher, "key")).thenReturn(Optional.of(saved));

    assertThatThrownBy(() -> service.request(cohort, command, "key", actor))
        .isInstanceOf(IdempotencyKeyReusedException.class);
  }

  @Test
  void rejectsAManifestWhoseHashDoesNotMatch() {
    var wrong =
        new AuthoringRequestService.Command(
            challenge, "base-1", "0".repeat(64), "Agregá validaciones", List.of(file));

    assertThatThrownBy(() -> service.request(cohort, wrong, "key", actor))
        .isInstanceOf(InvalidAuthoringRequestException.class);
  }

  @Test
  void mapsEveryTerminalStatusOfTheChangeSet() {
    UUID id = UUID.randomUUID();
    when(store.find(cohort, teacher, id))
        .thenReturn(Optional.of(request("p", AuthoringStatus.PENDING, null)));
    assertThatThrownBy(() -> service.changeSet(cohort, id, actor))
        .isInstanceOf(AuthoringNotReadyException.class);

    when(store.find(cohort, teacher, id))
        .thenReturn(Optional.of(request("p", AuthoringStatus.EXPIRED, null)));
    assertThatThrownBy(() -> service.changeSet(cohort, id, actor))
        .isInstanceOf(AuthoringExpiredException.class);

    when(store.find(cohort, teacher, id))
        .thenReturn(
            Optional.of(
                request("p", AuthoringStatus.FAILED, new AuthoringFailure("INVALID_CHANGE_SET", "x"))));
    assertThatThrownBy(() -> service.changeSet(cohort, id, actor))
        .isInstanceOfSatisfying(
            AuthoringFailedException.class,
            failure -> assertThat(failure.code()).isEqualTo("INVALID_CHANGE_SET"));
  }

  @Test
  void returnsAStoredReadyChangeSet() {
    UUID id = UUID.randomUUID();
    AuthoringRequest ready = request(id, "p", AuthoringStatus.READY, null);
    AuthoringChangeSet changeSet =
        new AuthoringChangeSet(
            1, id, cohort, challenge, "base-1", command.snapshotSha256(), "Resumen",
            List.of(new AuthoringOperation(
                AuthoringOperationKind.MODIFY, "README.md", file.sha256(), "# Hola 2\n")));
    when(store.find(cohort, teacher, id)).thenReturn(Optional.of(ready));
    when(store.findChangeSet(id))
        .thenReturn(
            Optional.of(
                new AuthoringRequestStore.StoredChangeSet(
                    reader.write(changeSet), hashes.sha256(reader.write(changeSet)), null, "fake",
                    "model")));

    assertThat(service.changeSet(cohort, id, actor).operations()).hasSize(1);
  }

  @Test
  void hidesRequestsThatAreNotOwnedByTheCaller() {
    UUID id = UUID.randomUUID();
    when(store.find(cohort, teacher, id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.status(cohort, id, actor))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(store, never()).findChangeSet(any());
  }

  @Test
  void returnsTheOwnedRequestStatus() {
    UUID id = UUID.randomUUID();
    AuthoringRequest generating = request(id, "p", AuthoringStatus.GENERATING, null);
    when(store.find(cohort, teacher, id)).thenReturn(Optional.of(generating));

    assertThat(service.status(cohort, id, actor).status()).isEqualTo(AuthoringStatus.GENERATING);
  }

  @Test
  void replaysWhenAConcurrentInsertWinsTheRace() {
    String payload =
        hashes.payloadSha256(
            challenge, "base-1", command.snapshotSha256(), "Agregá validaciones", List.of(file));
    when(store.findByKey(cohort, teacher, "key")).thenReturn(Optional.empty());
    when(store.saveIfAbsent(any()))
        .thenReturn(
            new AuthoringRequestStore.Saved(
                request(payload, AuthoringStatus.PENDING, null), payload, false));

    var accepted = service.request(cohort, command, "key", actor);

    assertThat(accepted.created()).isFalse();
  }

  @Test
  void rejectsWhenAConcurrentInsertStoredAnotherPayload() {
    when(store.findByKey(cohort, teacher, "key")).thenReturn(Optional.empty());
    when(store.saveIfAbsent(any()))
        .thenReturn(
            new AuthoringRequestStore.Saved(
                request("other", AuthoringStatus.PENDING, null), "other", false));

    assertThatThrownBy(() -> service.request(cohort, command, "key", actor))
        .isInstanceOf(IdempotencyKeyReusedException.class);
  }

  @Test
  void aReadyRequestWithoutAStoredChangeSetIsAnInvariantViolation() {
    UUID id = UUID.randomUUID();
    when(store.find(cohort, teacher, id))
        .thenReturn(Optional.of(request(id, "p", AuthoringStatus.READY, null)));
    when(store.findChangeSet(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.changeSet(cohort, id, actor))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aFailedRequestWithoutACodeFallsBackToTheGenericCode() {
    UUID id = UUID.randomUUID();
    when(store.find(cohort, teacher, id))
        .thenReturn(Optional.of(request(id, "p", AuthoringStatus.FAILED, null)));

    assertThatThrownBy(() -> service.changeSet(cohort, id, actor))
        .isInstanceOfSatisfying(
            AuthoringFailedException.class,
            failure -> assertThat(failure.code()).isEqualTo("AUTHORING_FAILED"));
  }

  private AuthoringRequest request(String payload, AuthoringStatus status, AuthoringFailure failure) {
    return request(UUID.randomUUID(), payload, status, failure);
  }

  private AuthoringRequest request(
      UUID id, String payload, AuthoringStatus status, AuthoringFailure failure) {
    Instant now = Instant.now();
    return new AuthoringRequest(
        id, cohort, challenge, teacher, "key", payload, "base-1",
        command.snapshotSha256(), "Agregá validaciones", List.of(file), status, 0, now, null,
        null, null, "req-1", "trace", failure, now, now, null);
  }
}
