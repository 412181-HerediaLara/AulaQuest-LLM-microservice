package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationCandidateDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Valida el borde HTTP sin depender de un clasificador o una cuenta externa. */
class ModerationBoundaryRegressionTest {
  private static final String PATH = "/api/llm/moderation/v1/decisions";
  private static final String SCOPE = "llm.moderation.decide";
  private static final String KEY = "synthetic-message-451";
  private static final String SENTINEL = "synthetic-private-candidate";
  private final ObjectMapper json = new ObjectMapper();
  private final ModerationCandidateDecisionUseCase useCase = mock(ModerationCandidateDecisionUseCase.class);
  private final ModerationDecisionUseCase legacy = mock(ModerationDecisionUseCase.class);
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    when(useCase.decideCandidate(any())).thenReturn(ModerationDecision.allow(KEY,
        new ModerationDecision.ClassifierRun(ModerationReasonCode.CLEAN, "fixture", 15L), "fixture-hash", "BAJA"));
    mvc = MockMvcBuilders.standaloneSetup(new ModerationDecisionController(
            new ModerationGatewayAuthorization("chat-service", SCOPE, false), useCase, legacy))
        .addFilters(new GatewayIdentityFilter())
        .setControllerAdvice(new ApiExceptionHandler())
        .build();
  }

  @AfterEach
  void cleanup() {
    SecurityContextHolder.clearContext();
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 1000, 4095, 4096})
  void candidateWithinTheLimitReachesClassificationUnchanged(int size) throws Exception {
    String candidate = "a".repeat(size);
    mvc.perform(request(SCOPE).content(valid().put("candidate", candidate).toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.decision").value("ALLOW"));

    assertThat(command().candidate()).hasSize(size).isEqualTo(candidate);
    verifyNoInteractions(legacy);
  }

  @ParameterizedTest
  @ValueSource(ints = {4097, 8192, 100000})
  void oversizedCandidateIsRejectedBeforeAnyClassifierCall(int size) throws Exception {
    reject(valid().put("candidate", "a".repeat(size)));
  }

  @Test
  void supplementaryCharactersCountAsTwoUtf16UnitsAtTheBoundary() throws Exception {
    String candidate = "🧪".repeat(2048);
    mvc.perform(request(SCOPE).content(valid().put("candidate", candidate).toString()))
        .andExpect(status().isOk());

    assertThat(command().candidate()).isEqualTo(candidate);
  }

  @Test
  void oneMoreSupplementaryCharacterExceedsTheDeclaredLength() throws Exception {
    reject(valid().put("candidate", "🧪".repeat(2049)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"idempotency_key", "sender_id", "course_cohort_id"})
  void identifiersAcceptExactly255Characters(String field) throws Exception {
    mvc.perform(request(SCOPE).content(valid().put(field, "x".repeat(255)).toString()))
        .andExpect(status().isOk());

    var command = command();
    String value = switch (field) {
      case "idempotency_key" -> command.messageId();
      case "sender_id" -> command.senderId();
      default -> command.courseId();
    };
    assertThat(value).hasSize(255);
  }

  @ParameterizedTest
  @ValueSource(strings = {"idempotency_key", "sender_id", "course_cohort_id"})
  void identifiersLongerThan255CharactersDoNotReachTheApplication(String field) throws Exception {
    reject(valid().put(field, "x".repeat(256)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"idempotency_key", "sender_id", "candidate"})
  void requiredFieldsRejectExplicitNull(String field) throws Exception {
    reject(valid().putNull(field));
  }

  @Test
  void allThreeDistinctRelativePositionsAreAccepted() throws Exception {
    var body = valid();
    body.putArray("context")
        .add(context(-2, "inicio"))
        .add(context(-1, "¿qué querías decir?"))
        .add(context(1, "aclaración posterior"));

    mvc.perform(request(SCOPE).content(body.toString())).andExpect(status().isOk());

    assertThat(command().context()).extracting(ContextMessage::position).containsExactly(-2, -1, 1);
  }

  @ParameterizedTest
  @ValueSource(ints = {-2, -1, 1})
  void repeatingAnyRelativePositionInvalidatesTheWholeRequest(int position) throws Exception {
    var body = valid();
    body.putArray("context").add(context(position, "primero")).add(context(position, "segundo"));

    reject(body);
  }

  @ParameterizedTest
  @ValueSource(ints = {Integer.MIN_VALUE, -3, 0, 2, 100, Integer.MAX_VALUE})
  void outOfContractPositionsAreRejected(int position) throws Exception {
    var body = valid();
    body.putArray("context").add(context(position, "texto"));

    reject(body);
  }

  @Test
  void nullContextItemsAreRejectedInsteadOfDroppingContext() throws Exception {
    var body = valid();
    body.putArray("context").add(context(-1, "presente")).addNull();

    reject(body);
  }

  @Test
  void contextAccepts512CharactersAndPreservesThem() throws Exception {
    var body = valid();
    body.putArray("context").add(context(-1, "é".repeat(512)));

    mvc.perform(request(SCOPE).content(body.toString())).andExpect(status().isOk());

    assertThat(command().context()).singleElement().extracting(ContextMessage::text).isEqualTo("é".repeat(512));
  }

  @Test
  void contextRejects513Characters() throws Exception {
    var body = valid();
    body.putArray("context").add(context(-1, "é".repeat(513)));

    reject(body);
  }

  @ParameterizedTest
  @ValueSource(strings = {"HIGH", "BLOCK", "ALLOW", "999"})
  void aClientSuppliedSeverityCannotInfluenceTheClassifierCommand(String severity) throws Exception {
    mvc.perform(request(SCOPE).content(valid().put("severity", severity).toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.severity").value("LOW"));

    assertThat(command().contextFlags()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"llm.tutor.interact", "llm.moderation.decide.extra", "LLM.MODERATION.DECIDE", "MS"})
  void unrelatedOrLookalikeScopesCannotInvokeModeration(String scope) throws Exception {
    mvc.perform(request(scope).content(valid().toString()))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

    verifyNoInteractions(useCase, legacy);
  }

  @ParameterizedTest(name = "Contingencia {0} se expone como {1}")
  @MethodSource("pendingReasons")
  void pendingDecisionsDoNotLookLikeAnAllowOrRevealProviderText(String reason, String publicDiagnostic)
      throws Exception {
    when(useCase.decideCandidate(any())).thenReturn(ModerationDecision.pending(KEY,
        new ModerationDecision.ClassifierRun(ModerationReasonCode.ENGINE_UNAVAILABLE, "private-provider", 15L),
        "fixture-hash", reason));

    mvc.perform(request(SCOPE).content(valid().toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.decision").value("PENDING"))
        .andExpect(content().string(containsString(publicDiagnostic)))
        .andExpect(content().string(not(containsString("private-provider"))))
        .andExpect(content().string(not(containsString(SENTINEL))));
  }

  static Stream<Arguments> pendingReasons() {
    return Stream.of(
        Arguments.of("NO_AI", "NO_AI"),
        Arguments.of("TIMEOUT", "TIMEOUT"),
        Arguments.of("QUOTA_EXHAUSTED", "QUOTA_EXHAUSTED"),
        Arguments.of("CIRCUIT_OPEN", "CIRCUIT_OPEN"),
        Arguments.of("INVALID_MODEL_RESPONSE", "INVALID_MODEL_RESPONSE"),
        Arguments.of("CONTEXTUAL_UNAVAILABLE", "PROVIDER_UNAVAILABLE"),
        Arguments.of("UNKNOWN", "COURSE_AI_MODE_UNKNOWN"),
        Arguments.of("provider detail that is not public", "TECHNICAL_FAILURE"));
  }

  private void reject(ObjectNode body) throws Exception {
    mvc.perform(request(SCOPE).content(body.toString()))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(content().string(not(containsString(SENTINEL))));
    verifyNoInteractions(useCase, legacy);
  }

  private ModerationDecisionCommand command() {
    var captor = ArgumentCaptor.forClass(ModerationDecisionCommand.class);
    verify(useCase).decideCandidate(captor.capture());
    return captor.getValue();
  }

  private ObjectNode valid() {
    return json.createObjectNode()
        .put("idempotency_key", KEY)
        .put("sender_id", "fixture-student")
        .put("course_cohort_id", "fixture-cohort")
        .put("candidate", SENTINEL);
  }

  private ObjectNode context(int position, String text) {
    return json.createObjectNode().put("position", position).put("sender_id", "fixture-peer").put("text", text);
  }

  private MockHttpServletRequestBuilder request(String scope) {
    return post(PATH)
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "chat-service")
        .header("X-Service-Scopes", scope)
        .header("X-Request-Id", "moderation-boundary-451")
        .contentType(MediaType.APPLICATION_JSON);
  }
}
