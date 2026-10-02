package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

class ModerationAuthorizationTest {

  private ModerationCourseAuthorization authorization;

  @BeforeEach
  void setUp() {
    authorization = new ModerationCourseAuthorization();
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  /** Simula lo que {@code GatewayIdentityFilter} deja en el SecurityContext
   * para un request real con {@code X-Principal-Type: user}. */
  private static void authenticateAsUser(String userId, String role, String... teacherCourseIds) {
    List<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("ROLE_" + role));
    var token = UsernamePasswordAuthenticationToken.authenticated(userId, null, authorities);
    token.setDetails(
        new GatewayCallerDetails(null, null, null, Set.of(teacherCourseIds), Set.of(role)));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  private String createTeacherJwt(String sub, String courseId) {
    String header =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    String payload =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(
                String.format(
                        "{\"sub\":\"%s\",\"roles\":[\"TEACHER\"],\"courses\":[\"%s\"]}",
                        sub, courseId)
                    .getBytes(StandardCharsets.UTF_8));
    return header + "." + payload + ".mock-sig";
  }

  @Test
  void allowsTeacherWithAssignedCourseViaSecurityContext() {
    authenticateAsUser("prof-10", "TEACHER", "curso-42", "curso-100");

    authorization.requireTeacherCourse("curso-42", new HttpHeaders());
    assertThat(authorization.resolveUserId(new HttpHeaders())).isEqualTo("prof-10");
  }

  @Test
  void allowsTeacherWithAssignedCourseViaUnsignedJwtOnlyWhenTrustFlagIsOn() {
    authorization.setTrustUnsignedBearer(true);
    String jwt = createTeacherJwt("prof-10", "curso-42");
    HttpHeaders headers = new HttpHeaders();
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + jwt);

    authorization.requireTeacherCourse("curso-42", headers);
    assertThat(authorization.resolveUserId(headers)).isEqualTo("prof-10");
  }

  @Test
  void ignoresUnsignedJwtWhenTrustFlagIsOff() {
    String jwt = createTeacherJwt("prof-10", "curso-42");
    HttpHeaders headers = new HttpHeaders();
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + jwt);

    assertThat(authorization.resolveUserId(headers)).isNull();
    assertThatThrownBy(() -> authorization.requireTeacherCourse("curso-42", headers))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(
            ex ->
                assertThat(((ResponseStatusException) ex).getStatusCode())
                    .isEqualTo(HttpStatus.UNAUTHORIZED));
  }

  @Test
  void rejectsWith403WhenTeacherDoesNotBelongToCourse() {
    authenticateAsUser("prof-20", "TEACHER", "curso-99");

    assertThatThrownBy(() -> authorization.requireTeacherCourse("curso-42", new HttpHeaders()))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(
            ex -> {
              ResponseStatusException rse = (ResponseStatusException) ex;
              assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(rse.getReason()).isEqualTo("No sos docente del curso curso-42");
            });
  }

  @Test
  void rejectsWith403WhenUserIsNotTeacher() {
    authenticateAsUser("student-01", "STUDENT", "curso-42");

    assertThatThrownBy(() -> authorization.requireTeacherCourse("curso-42", new HttpHeaders()))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(
            ex -> {
              ResponseStatusException rse = (ResponseStatusException) ex;
              assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(rse.getReason()).isEqualTo("No sos docente del curso curso-42");
            });
  }

    private static String jwt(String payloadJson) {
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        return header + "." + payload + ".mock-sig";
    }

    private static HttpStatus statusOf(Runnable call) {
        try {
            call.run();
            return HttpStatus.OK;
        } catch (ResponseStatusException e) {
            return HttpStatus.valueOf(e.getStatusCode().value());
        }
    }

    @Test
    void rejectsWith400WhenCourseIdIsBlank() {
        assertThat(statusOf(() -> authorization.requireTeacherCourse(" ", new HttpHeaders())))
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(statusOf(() -> authorization.requireTeacherCourse(null, new HttpHeaders())))
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void workbenchModeSkipsTheTeacherCheck() {
        org.springframework.test.util.ReflectionTestUtils.setField(authorization, "workbench", true);

        authorization.requireTeacherCourse("curso-42", new HttpHeaders());
    }

    @Test
    void usesSpringSecurityIdentityAndAuthorities() {
        authenticateAsUser("prof-30", "DOCENTE", "curso-42");

        authorization.requireTeacherCourse("curso-42", new HttpHeaders());
        assertThat(authorization.resolveUserId(new HttpHeaders())).isEqualTo("prof-30");
    }

    @Test
    void anonymousSpringUserIsNotAnIdentity() {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "anonymousUser", null, java.util.List.of()));

        assertThat(authorization.resolveUserId(new HttpHeaders())).isNull();
    }

    @Test
    void acceptsATeacherRoleAmongSeveralRolesAndCourses() {
        var token = UsernamePasswordAuthenticationToken.authenticated("prof-40", null,
                List.<GrantedAuthority>of(new SimpleGrantedAuthority("ROLE_STUDENT"), new SimpleGrantedAuthority("ROLE_PROFESSOR")));
        token.setDetails(new GatewayCallerDetails(
                null, null, null, Set.of("curso-7", "curso-42"), Set.of("STUDENT", "PROFESSOR")));
        SecurityContextHolder.getContext().setAuthentication(token);

        authorization.requireTeacherCourse("curso-42", new HttpHeaders());
    }

    @Test
    void acceptsCoursesAsTextClaimAndSingleCourseClaim() {
        authorization.setTrustUnsignedBearer(true);
        HttpHeaders asText = new HttpHeaders();
        asText.set(HttpHeaders.AUTHORIZATION, "Bearer " + jwt("{\"sub\":\"prof-50\",\"roles\":\"TEACHER\",\"course_ids\":\"curso-1, curso-42\"}"));
        HttpHeaders single = new HttpHeaders();
        single.set(HttpHeaders.AUTHORIZATION, "Bearer " + jwt("{\"sub\":\"prof-51\",\"roles\":[\"TEACHER\"],\"course_id\":\"curso-42\"}"));

        authorization.requireTeacherCourse("curso-42", asText);
        authorization.requireTeacherCourse("curso-42", single);
    }

    @Test
    void malformedTokenGivesNoIdentity() {
        authorization.setTrustUnsignedBearer(true);
        HttpHeaders notBase64 = new HttpHeaders();
        notBase64.set(HttpHeaders.AUTHORIZATION, "Bearer header.%%%not-base64%%%.sig");
        HttpHeaders notJson = new HttpHeaders();
        notJson.set(HttpHeaders.AUTHORIZATION, "Bearer header." + Base64.getUrlEncoder().encodeToString("not json".getBytes(StandardCharsets.UTF_8)) + ".sig");

        assertThat(authorization.resolveUserId(notBase64)).isNull();
        assertThat(statusOf(() -> authorization.requireTeacherCourse("curso-42", notJson))).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void teacherWithoutCourseClaimsIsForbidden() {
        authorization.setTrustUnsignedBearer(true);
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + jwt("{\"sub\":\"prof-60\",\"roles\":[\"TEACHER\"]}"));

        assertThat(statusOf(() -> authorization.requireTeacherCourse("curso-42", headers))).isEqualTo(HttpStatus.FORBIDDEN);
    }

  @Test
  void rejectsWith401WhenNotAuthenticated() {
    HttpHeaders headers = new HttpHeaders();

    assertThatThrownBy(() -> authorization.requireTeacherCourse("curso-42", headers))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(
            ex -> {
              ResponseStatusException rse = (ResponseStatusException) ex;
              assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            });
  }
}
