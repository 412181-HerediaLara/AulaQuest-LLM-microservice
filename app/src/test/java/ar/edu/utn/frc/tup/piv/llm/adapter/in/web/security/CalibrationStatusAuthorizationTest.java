package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Quién puede leer el estado de calibración de un curso como servicio (issue #158). */
class CalibrationStatusAuthorizationTest {
  private static final String SCOPE = "llm.calibration.read";

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private static void caller(String service, String authority) {
    var auth =
        new UsernamePasswordAuthenticationToken(
            service, null, List.of(new SimpleGrantedAuthority(authority)));
    auth.setDetails(GatewayCallerDetails.empty());
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @Test
  void theConfiguredServiceIsRecognizedAndPassesWithTheScope() {
    caller("course-service", SCOPE);
    var authorization = new CalibrationStatusAuthorization("course-service", SCOPE);

    assertThat(authorization.isCaller()).isTrue();
    assertThat(authorization.require().serviceId()).isEqualTo("course-service");
    assertThat(authorization.require().delegatedUserId()).isNull();
  }

  @Test
  void theConfiguredServiceWithoutTheScopeIsA401() {
    caller("course-service", "llm.evaluation.read");
    var authorization = new CalibrationStatusAuthorization("course-service", SCOPE);

    assertThat(authorization.isCaller()).isTrue();
    assertThatThrownBy(authorization::require)
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(LlmErrorCode.statusOf(error)).isEqualTo(HttpStatus.UNAUTHORIZED));
  }

  @Test
  void anotherServiceOrNoCallerIsNotRecognized() {
    var authorization = new CalibrationStatusAuthorization("course-service", SCOPE);

    assertThat(authorization.isCaller()).isFalse();
    caller("backoffice-service", SCOPE);
    assertThat(authorization.isCaller()).isFalse();
  }

  /** Sin servicio configurado la lectura queda deshabilitada: nadie es reconocido. */
  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"  "})
  void withoutAConfiguredServiceNobodyIsRecognized(String trustedService) {
    caller("course-service", SCOPE);

    assertThat(new CalibrationStatusAuthorization(trustedService, SCOPE).isCaller()).isFalse();
  }
}
