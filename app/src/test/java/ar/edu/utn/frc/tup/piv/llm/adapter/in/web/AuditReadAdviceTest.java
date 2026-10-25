package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerMapping;

class AuditReadAdviceTest {
  private final AuditLoggingPort audit = mock(AuditLoggingPort.class);
  private final AuditReadAdvice advice = new AuditReadAdvice(audit, new ObjectMapper());
  private final UUID user = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();

  @AfterEach
  void clearIdentity() {
    SecurityContextHolder.clearContext();
  }

  private MethodParameter method() throws Exception {
    return new MethodParameter(CourseAgentController.class.getMethod("get", UUID.class), -1);
  }

  private ServletServerHttpRequest request(String verb, Map<String, String> variables) {
    var request = new MockHttpServletRequest(verb, "/api/llm/courses/" + course + "/agent");
    request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, variables);
    request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/llm/courses/{courseId}/agent");
    return new ServletServerHttpRequest(request);
  }

  private void identity(boolean human) {
    var auth = UsernamePasswordAuthenticationToken.authenticated(
        human ? user.toString() : "backoffice-service", null, List.of());
    auth.setDetails(new GatewayCallerDetails(user.toString(), "req-1", "trace-1", Set.of("TEACHER")));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void recordsTrustedActorResourceAndTraceWithoutResponseContent(boolean human) throws Exception {
    identity(human);
    var body = Map.of("private-content", "not-for-audit");
    var response = new ServletServerHttpResponse(new MockHttpServletResponse());
    assertThat(advice.supports(method(), MappingJackson2HttpMessageConverter.class)).isTrue();

    assertThat(advice.beforeBodyWrite(body, method(), MediaType.APPLICATION_JSON,
        MappingJackson2HttpMessageConverter.class, request("GET", Map.of("courseId", course.toString())), response))
        .isSameAs(body);

    var actor = ArgumentCaptor.forClass(CallerIdentity.class);
    var details = ArgumentCaptor.forClass(String.class);
    verify(audit).record(eq("audit.read"), eq("CourseAgentController"), eq(course), actor.capture(), details.capture());
    assertThat(actor.getValue().delegatedUserId()).isEqualTo(user);
    assertThat(actor.getValue().user()).isEqualTo(human);
    assertThat(actor.getValue().requestId()).isEqualTo("req-1");
    assertThat(actor.getValue().traceparent()).isEqualTo("trace-1");
    assertThat(details.getValue()).contains(course.toString()).doesNotContain("private-content", "not-for-audit");
  }

  @Test
  void anAuditFailureStopsTheResponseBeforeSerialization() throws Exception {
    identity(true);
    doThrow(new DataAccessResourceFailureException("storage unavailable"))
        .when(audit).record(anyString(), anyString(), any(), any(), anyString());
    assertThatThrownBy(() -> advice.beforeBodyWrite(Map.of("secret", "hidden"), method(),
        MediaType.APPLICATION_JSON, MappingJackson2HttpMessageConverter.class,
        request("GET", Map.of()), new ServletServerHttpResponse(new MockHttpServletResponse())))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class);
  }

  @Test
  void ignoresErrorsEmptyResponsesAndMutations() throws Exception {
    var response = new ServletServerHttpResponse(new MockHttpServletResponse());
    var parameter = method();
    var converter = MappingJackson2HttpMessageConverter.class;
    advice.beforeBodyWrite(null, parameter, MediaType.APPLICATION_JSON, converter, request("GET", Map.of()), response);
    advice.beforeBodyWrite(ProblemDetail.forStatus(403), parameter, MediaType.APPLICATION_JSON,
        converter, request("GET", Map.of()), response);
    advice.beforeBodyWrite(Map.of(), parameter, MediaType.APPLICATION_JSON, converter, request("PUT", Map.of()), response);
    assertThat(advice.supports(new MethodParameter(CourseAgentController.class.getMethod(
        "put", UUID.class, CourseAgentController.Change.class), -1), converter)).isFalse();
    verifyNoInteractions(audit);
  }

  @ParameterizedTest
  @ValueSource(strings = {"versionId", "runId", "draftId"})
  void individualReadsUseTheRequestedResource(String key) throws Exception {
    identity(false);
    UUID version = UUID.randomUUID();
    advice.beforeBodyWrite(Map.of(), method(), MediaType.APPLICATION_JSON,
        MappingJackson2HttpMessageConverter.class,
        request("GET", Map.of("courseId", course.toString(), key, version.toString())),
        new ServletServerHttpResponse(new MockHttpServletResponse()));
    verify(audit).record(eq("audit.read"), eq("CourseAgentController"), eq(version), any(), anyString());
  }
  @Test
  void httpAuditFailureReturnsProblemDetailWithoutTheProtectedBody() throws Exception {
    identity(true);
    var controller = mock(CourseAgentController.class);
    org.mockito.Mockito.when(controller.get(course)).thenReturn(
        new CourseAgentController.Setting(true, true, null, null, user.toString()));
    var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .setControllerAdvice(advice, new ApiExceptionHandler()).build();
    mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
        "/api/llm/courses/{courseId}/agent", course))
        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

    doThrow(new DataAccessResourceFailureException("storage unavailable"))
        .when(audit).record(anyString(), anyString(), any(), any(), anyString());
    var result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
        "/api/llm/courses/{courseId}/agent", course))
        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isServiceUnavailable())
        .andReturn().getResponse();
    assertThat(result.getContentType()).contains("application/problem+json");
    assertThat(result.getContentAsString()).doesNotContain("updated_by", user.toString(), "storage unavailable");
  }

}
