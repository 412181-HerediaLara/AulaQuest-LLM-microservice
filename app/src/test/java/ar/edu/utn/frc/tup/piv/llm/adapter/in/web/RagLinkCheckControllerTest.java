package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagLinkCheckRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagLinkCheckResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RagGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TestCourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagLinkCheckService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialFailureDiagnostic;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class RagLinkCheckControllerTest {
  private static final UUID COHORT = UUID.randomUUID();
  private static final String URL = "https://www.freecodecamp.org/";
  private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

  private final CallerIdentity actor = new CallerIdentity("practice-service", UUID.randomUUID(), null, null);
  private final RagLinkCheckService links = mock(RagLinkCheckService.class);

  private RagLinkCheckController controller(String role) {
    return controller(role, !"STUDENT".equals(role) && !"PROFESSOR_READ_ONLY".equals(role));
  }

  private RagLinkCheckController controller(String role, boolean canWrite) {
    RagGatewayAuthorization authorization = mock(RagGatewayAuthorization.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    when(memberships.membership(eq(COHORT), eq(actor.delegatedUserId()), any()))
        .thenReturn(new CourseMembershipPort.Membership(role, "ACTIVE", true, canWrite));
    return new RagLinkCheckController(authorization, TestCourseAuthorization.of(memberships, true), links);
  }

  @Test
  void aTeacherLearnsAtOnceThatAJavaScriptPageCannotBeRead() throws Exception {
    when(links.check(URL)).thenReturn(new RagLinkCheckService.Result(false, new MaterialFailureDiagnostic(
        "INVALID_FILE", "SPA_REQUIRES_JAVASCRIPT", "La página web es una SPA.")));

    RagLinkCheckResponse response = controller("PROFESSOR").check(COHORT, new RagLinkCheckRequest(URL));

    assertThat(response.readable()).isFalse();
    ObjectMapper mapper = new ObjectMapper();
    assertThat(mapper.readTree(mapper.writeValueAsString(response))).isEqualTo(mapper.readTree(
        "{\"readable\":false,\"hint\":\"La página web es una SPA.\",\"failure_reason\":\"INVALID_FILE\","
            + "\"failure_sub_reason\":\"SPA_REQUIRES_JAVASCRIPT\"}"));
  }

  @Test
  void aReadableLinkOnlySaysSo() throws Exception {
    when(links.check(URL)).thenReturn(new RagLinkCheckService.Result(true, null));

    RagLinkCheckResponse response = controller("PROFESSOR").check(COHORT, new RagLinkCheckRequest(" " + URL + " "));

    assertThat(new ObjectMapper().writeValueAsString(response)).isEqualTo("{\"readable\":true}");
  }

  @ParameterizedTest
  @ValueSource(strings = {"STUDENT", "PROFESSOR_READ_ONLY"})
  void whoCannotAddMaterialCannotCheckLinks(String role) {
    RagLinkCheckController controller = controller(role);

    assertThatThrownBy(() -> controller.check(COHORT, new RagLinkCheckRequest(URL)))
        .isInstanceOfSatisfying(CodedException.class,
            ex -> assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.FORBIDDEN));
    verifyNoInteractions(links);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "   ", "ftp://example.org/file", "javascript:alert(1)", "https://a b.org/"})
  void onlyHttpLinksAreAccepted(String url) {
    assertThat(VALIDATOR.validate(new RagLinkCheckRequest(url))).isNotEmpty();
  }

  @Test
  void aMissingOrTooLongUrlIsRejected() {
    assertThat(VALIDATOR.validate(new RagLinkCheckRequest(null))).isNotEmpty();
    String tooLong = "https://example.org/" + "a".repeat(RagLinkCheckRequest.MAX_URL_LENGTH);
    assertThat(VALIDATOR.validate(new RagLinkCheckRequest(tooLong))).isNotEmpty();
    assertThat(VALIDATOR.validate(new RagLinkCheckRequest("HTTPS://es.wikipedia.org/wiki/JavaScript"))).isEmpty();
  }
}
