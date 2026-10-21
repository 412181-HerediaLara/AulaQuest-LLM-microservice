package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseAiSetupController.SetupRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseProviderCredentialController.CreateCourseCredential;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiSetupService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class CourseAiSetupControllerTest {

  private final CourseAiSetupService setup = mock(CourseAiSetupService.class);
  private final VerificationIdempotencyPort idempotency = mock(VerificationIdempotencyPort.class);
  private final ObjectMapper mapper = new ObjectMapper();
  private final CourseAiSetupController controller =
      new CourseAiSetupController(
          setup,
          mock(GoldenSetAuthorization.class),
          mock(CourseAuthorization.class),
          idempotency,
          mapper);

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void aReplayedKeyWithAnotherSecretIsTheReusedKeyConflict() {
    UUID teacher = UUID.randomUUID();
    var auth =
        new UsernamePasswordAuthenticationToken(
            teacher.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_DOCENTE")));
    auth.setDetails(new GatewayCallerDetails(null, "req-1", "tp-1", Set.of(), Set.of("DOCENTE")));
    SecurityContextHolder.getContext().setAuthentication(auth);
    UUID credentialId = UUID.randomUUID();
    when(idempotency.replay(anyString(), any(), any(), anyString()))
        .thenReturn(Optional.of(mapper.createObjectNode().put("credential_id", credentialId.toString())));
    when(setup.savedKeyMatches(eq(credentialId), eq(teacher), any())).thenReturn(false);
    var request =
        new SetupRequest(
            null,
            new CreateCourseCredential("openai", "API", Map.of(), Map.of("api_key", "k")),
            "gpt-5",
            null,
            List.of("TUTOR"));

    assertThatThrownBy(
            () -> controller.apply(UUID.randomUUID(), request, UUID.randomUUID()))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(e.code()).isEqualTo("LLM_IDEMPOTENCY_KEY_REUSED");
              assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(422);
              assertThat(e.getMessage()).isEqualTo("La Idempotency-Key fue usada con otro payload");
            });
  }
}
