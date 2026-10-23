package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringRequestStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringHashes;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringRequestService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ChangeSetJsonReader;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Gate de IA del copiloto de authoring contra Postgres real: un curso sin IA
 * rechaza el pedido al admitir y no deja fila en {@code authoring_requests}.
 */
class AuthoringCourseAiGateIT extends AbstractIntegrationIT {

  @Autowired AuthoringRequestStore store;
  @Autowired AuthoringHashes hashes;
  @Autowired ChangeSetJsonReader reader;

  @Test
  void aCourseWithoutAiCreatesNoRequestRow() {
    UUID cohort = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    String key = "it-no-ai-" + UUID.randomUUID();
    CourseAiGuard guard = mock(CourseAiGuard.class);
    doThrow(new CourseAiDisabledException(cohort, AiCallDomain.AUTHORING))
        .when(guard)
        .requireAi(cohort, AiCallDomain.AUTHORING);
    var service = new AuthoringRequestService(store, hashes, reader, guard);
    SnapshotFile file = new SnapshotFile("README.md", "# Hola\n", hashes.sha256("# Hola\n"));
    var command = new AuthoringRequestService.Command(
        challenge,
        "base-1",
        hashes.manifestSha256(List.of(file)),
        "Agregá validaciones",
        List.of(file));
    var actor = new CallerIdentity(
        "practical-challenge-service", teacher, "req-it", "trace-it");

    assertThatThrownBy(() -> service.request(cohort, command, key, actor))
        .isInstanceOf(CourseAiDisabledException.class);

    assertThat(store.findByKey(cohort, teacher, key)).isEmpty();
  }
}
