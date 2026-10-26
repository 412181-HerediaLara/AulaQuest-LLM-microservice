package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Un request con principal de servicio y un {@code X-User-Id} forjado: el filtro
 * ignora ese header porque solo un principal {@code user} lo usa. El actor no
 * cambia, el sujeto es {@code learnerId} y, sin {@code learnerId}, el header
 * forjado no se convierte en sujeto. */
class ForgedUserIdOnServicePrincipalTest {

  private static final String SERVICE = "practice-service";
  private static final String SCOPE = "llm.evaluation.read";

  private final EvaluationReadAuthorization evaluation =
      new EvaluationReadAuthorization(SERVICE, SCOPE);

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private static void runFilter(String forgedUserId) throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "service");
    request.addHeader(IdentityHeaders.SERVICE_ID, SERVICE);
    request.addHeader(IdentityHeaders.SERVICE_SCOPES, SCOPE);
    request.addHeader(IdentityHeaders.REQUEST_ID, "req-1");
    request.addHeader(IdentityHeaders.TRACEPARENT, "tp-1");
    if (forgedUserId != null) {
      request.addHeader(IdentityHeaders.USER_ID, forgedUserId);
    }
    new GatewayIdentityFilter()
        .doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
  }

  @Test
  void forgedUserIdIsNotCopiedToTheDetailsOfAServicePrincipal() throws Exception {
    runFilter(UUID.randomUUID().toString());

    var details =
        (GatewayCallerDetails) SecurityContextHolder.getContext().getAuthentication().getDetails();
    assertThat(details.authenticatedUser()).isNull();
    assertThat(details.userRoles()).isEmpty();
  }

  @Test
  void forgedUserIdDifferentFromLearnerDoesNotChangeTheResolvedIdentity() throws Exception {
    UUID learner = UUID.randomUUID();
    runFilter(UUID.randomUUID().toString());

    CallerIdentity identity = evaluation.requireLearner(learner);

    assertThat(identity.serviceId()).isEqualTo(SERVICE);
    assertThat(identity.delegatedUserId()).isEqualTo(learner);
    assertThat(identity.requestId()).isEqualTo("req-1");
    assertThat(identity.traceparent()).isEqualTo("tp-1");
  }

  @Test
  void forgedUserIdEqualToLearnerKeepsTheServiceAsActorAndTheLearnerAsSubject() throws Exception {
    UUID learner = UUID.randomUUID();
    runFilter(learner.toString());

    CallerIdentity identity = evaluation.requireLearner(learner);

    assertThat(identity.serviceId()).isEqualTo(SERVICE);
    assertThat(identity.delegatedUserId()).isEqualTo(learner);
    assertThat(identity.requestId()).isEqualTo("req-1");
    assertThat(identity.traceparent()).isEqualTo("tp-1");
  }

  @Test
  void withoutForgedUserIdTheServiceIsTheActorAndTheLearnerTheSubject() throws Exception {
    UUID learner = UUID.randomUUID();
    runFilter(null);

    CallerIdentity identity = evaluation.requireLearner(learner);

    assertThat(identity.serviceId()).isEqualTo(SERVICE);
    assertThat(identity.delegatedUserId()).isEqualTo(learner);
  }

  @Test
  void withoutLearnerIdAForgedUserIdDoesNotBecomeTheSubject() throws Exception {
    runFilter(UUID.randomUUID().toString());
    var rag = new RagGatewayAuthorization(SERVICE, SCOPE);

    assertThatThrownBy(() -> rag.requireLearner(null))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(e.getMessage()).isEqualTo("Identidad delegada ausente");
            });
    assertThat(SecurityContextHolder.getContext().getAuthentication().getName())
        .isEqualTo(SERVICE);
  }
}
