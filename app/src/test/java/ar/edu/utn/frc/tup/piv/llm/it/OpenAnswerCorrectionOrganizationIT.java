package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort.Ownership;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestGatewayOrganizationFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * El corrector de preguntas abiertas como lo llama Tema 04 desde su barrido: token de servicio,
 * organización en {@code X-Organization-Id} y, cuando se envía, {@code ?organization_id=} como
 * comparación opcional. Cursos se simula: confirma solo a la organización dueña. Cada test usa una
 * cohorte nueva para no heredar el registro de otro.
 *
 * <p>El gateway de laboratorio del perfil {@code test} puede completar {@code organization_id};
 * acá deja pasar el pedido tal cual para cubrir requests cuyo header de organización no incluye
 * ese parámetro opcional.</p>
 *
 * <p>Si Cursos no responde al verificar una cohorte todavía no registrada, la respuesta es
 * {@code 503} con {@code Retry-After}, no el 404 uniforme: Tema 04 toma el 404 como definitivo y
 * reintenta los 5xx en el próximo barrido. Ese 503 tampoco reserva la clave.</p>
 */
@TestPropertySource(properties = "llm.open-answer.enabled=true")
class OpenAnswerCorrectionOrganizationIT extends AbstractIntegrationIT {

  private static final UUID OWNER = UUID.fromString("0a0a0a0a-0000-4000-8000-00000000000a");
  private static final UUID OTHER = UUID.fromString("0b0b0b0b-0000-4000-8000-00000000000b");
  private static final String SERVICE = "theoretical-challenge-service";
  private static final String SCOPE = "llm.open-answer.grade";

  @MockitoBean private CourseOwnershipPort ownership;
  @MockitoBean private TestGatewayOrganizationFilter labGateway;

  private UUID cohort;

  @BeforeEach
  void onlyTheOwnerOwnsTheCohort() throws Exception {
    doAnswer(call -> {
      call.getArgument(2, FilterChain.class)
          .doFilter(call.getArgument(0, ServletRequest.class),
              call.getArgument(1, ServletResponse.class));
      return null;
    }).when(labGateway).doFilter(any(), any(), any());
    cohort = UUID.randomUUID();
    when(ownership.verify(any(), any())).thenReturn(Ownership.NOT_OWNED);
    when(ownership.verify(any(), eq(OWNER))).thenReturn(Ownership.OWNED);
  }

  @Test
  void theOwnerOrganizationGetsTheSuggestionAndRegistersTheCohort() throws Exception {
    mvc.perform(correction(OWNER, UUID.randomUUID()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.needs_review").value(true));

    assertThat(registeredOwners()).containsExactly(OWNER);
  }

  @Test
  void anotherOrganizationGetsTheUniform404WithoutTakingTheKey() throws Exception {
    UUID key = UUID.randomUUID();

    mvc.perform(correction(OTHER, key))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("not_found"))
        .andExpect(jsonPath("$.detail").value("El recurso solicitado no está disponible"));

    assertThat(storedKeys(key)).isZero();
    assertThat(aiCalls()).isZero();
    assertThat(registeredOwners()).isEmpty();

    // La clave quedó libre: el reintento con la organización dueña no da 409 ni 422.
    mvc.perform(correction(OWNER, key)).andExpect(status().isOk());
    assertThat(registeredOwners()).containsExactly(OWNER);
  }

  @Test
  void anotherOrganizationOnARegisteredCohortGetsTheUniform404WithoutAskingCourses()
      throws Exception {
    registerOwner();

    mvc.perform(correction(OTHER, UUID.randomUUID()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("not_found"));

    verify(ownership, never()).verify(any(), any());
  }

  @Test
  void withoutOrganizationQueryAnUnknownCohortGetsTheUniform404() throws Exception {
    UUID key = UUID.randomUUID();

    mvc.perform(correctionWithoutOrganizationQuery(OTHER, key))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("not_found"));

    verify(ownership).verify(cohort, OTHER);
    assertThat(storedKeys(key)).isZero();
    assertThat(registeredOwners()).isEmpty();
  }

  // El query es opcional: el header de la organización dueña sigue definiendo el scope.
  @Test
  void withoutOrganizationQueryARegisteredCohortUsesHeaderOrganization() throws Exception {
    registerOwner();

    mvc.perform(correctionWithoutOrganizationQuery(OWNER, UUID.randomUUID()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.needs_review").value(true));

    verify(ownership, never()).verify(any(), any());
  }

  // ---- Cursos no puede verificar la cohorte ----

  @Test
  void aCoursesOutageAnswers503BeforeTakingTheKeyAndTheRetrySucceeds() throws Exception {
    when(ownership.verify(any(), eq(OWNER)))
        .thenReturn(Ownership.UNAVAILABLE)
        .thenReturn(Ownership.OWNED);
    UUID key = UUID.randomUUID();

    mvc.perform(correction(OWNER, key))
        .andExpect(status().isServiceUnavailable())
        .andExpect(header().string("Retry-After", "30"))
        .andExpect(jsonPath("$.error").value("dependency_unavailable"))
        .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
        .andExpect(jsonPath("$.request_id").value("req-open-answer-org-it"));

    // El 503 llega antes de la idempotencia, de la IA y del registro de la dueña.
    assertThat(storedKeys(key)).isZero();
    assertThat(aiCalls()).isZero();
    assertThat(registeredOwners()).isEmpty();

    // Con Cursos arriba, la misma clave da 200: ni 409 (en curso) ni 422 (reusada).
    mvc.perform(correction(OWNER, key))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.needs_review").value(true));
    assertThat(storedKeys(key)).isEqualTo(1);
    assertThat(registeredOwners()).containsExactly(OWNER);
  }

  @Test
  void aCoursesOutageDoesNotAffectACohortThatIsAlreadyRegistered() throws Exception {
    registerOwner();
    when(ownership.verify(any(), any())).thenReturn(Ownership.UNAVAILABLE);

    mvc.perform(correction(OWNER, UUID.randomUUID()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.needs_review").value(true));

    verify(ownership, never()).verify(any(), any());
  }

  @Test
  void anotherOrganizationOnARegisteredCohortIsStill404WhileCoursesIsDown() throws Exception {
    registerOwner();
    when(ownership.verify(any(), any())).thenReturn(Ownership.UNAVAILABLE);

    mvc.perform(correction(OTHER, UUID.randomUUID()))
        .andExpect(status().isNotFound())
        .andExpect(header().doesNotExist("Retry-After"))
        .andExpect(jsonPath("$.error").value("not_found"));
  }

  private MockHttpServletRequestBuilder correction(UUID organization, UUID key) throws Exception {
    return correction(organization, key, true);
  }

  private MockHttpServletRequestBuilder correctionWithoutOrganizationQuery(
      UUID organization, UUID key) throws Exception {
    return correction(organization, key, false);
  }

  private MockHttpServletRequestBuilder correction(
      UUID organization, UUID key, boolean includeOrganizationQuery) throws Exception {
    MockHttpServletRequestBuilder request = GatewayHeaders.serviceAs(SERVICE, SCOPE)
        .apply(post("/api/llm/v1/courses/" + cohort + "/open-answer-corrections"))
        .header("X-Organization-Id", organization.toString())
        .header("X-Request-Id", "req-open-answer-org-it")
        .header("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01")
        .header("Idempotency-Key", key.toString())
        .contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(json.createObjectNode()
            .put("question_statement", "Explicá qué política sigue una pila.")
            .put("student_answer", "Una pila sigue la política LIFO.")));
    return includeOrganizationQuery
        ? request.queryParam("organization_id", organization.toString())
        : request;
  }

  private void registerOwner() {
    jdbc.update(
        "insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
        cohort, OWNER);
  }

  private List<UUID> registeredOwners() {
    return jdbc.queryForList(
        "select organization_id from llm.course_organizations where course_id = ?",
        UUID.class, cohort);
  }

  private Integer storedKeys(UUID key) {
    return jdbc.queryForObject(
        "select count(*) from llm.idempotency_requests where operation = 'open-answer-correction'"
            + " and caller_service = ? and idempotency_key = ?",
        Integer.class, SERVICE, key);
  }

  private Integer aiCalls() {
    return jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where course_cohort_id = ?", Integer.class, cohort);
  }
}
