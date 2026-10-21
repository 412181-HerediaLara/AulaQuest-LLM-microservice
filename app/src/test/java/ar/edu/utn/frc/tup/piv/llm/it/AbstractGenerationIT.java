package ar.edu.utn.frc.tup.piv.llm.it;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.InMemoryGeneratorMaterialAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.SampleCourseMaterial;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DraftProducerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationRequestStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobRunner;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Base de los ITs del pedido de generación: trabajo encendido y manejado a mano, material de ejemplo
 * en memoria y un generador controlable en lugar del simulado. Los dobles evitan depender del RAG
 * y del generador reales, que llegan con otras historias.
 */
@TestPropertySource(
    properties = {
      "llm.generator.jobs.enabled=true",
      "llm.generator.jobs.poll-delay-ms=3600000"
    })
@Import(AbstractGenerationIT.Config.class)
abstract class AbstractGenerationIT extends AbstractIntegrationIT {

  /**
   * Docente de un curso ante el generador. El generador tiene su propio servicio confiable
   * ({@code llm.generator.trusted-service}, por defecto {@code admin-service}), distinto del de la
   * API administrativa ({@code backoffice-service}): oculta {@code asTeacher} de la base.
   */
  protected static MockHttpServletRequestBuilder asTeacher(
      MockHttpServletRequestBuilder request, UUID courseId) {
    var withTeacher = AbstractIntegrationIT.asTeacher(request, courseId);
    CURSOS_CON_PROFESSOR.add(courseId);
    return withTeacher
        .with(
            servletRequest -> {
              servletRequest.removeHeader("X-Service-Id");
              servletRequest.addHeader("X-Service-Id", "admin-service");
              return servletRequest;
            });
  }

  protected static final UUID COHORT = SampleCourseMaterial.COHORT;
  protected static final String BASE = "/api/llm/v1/courses/" + COHORT + "/generation-requests";

  /** Generador controlable: cuenta los pedidos que recibe y falla cuando el test lo pide. */
  static final class ControllableProducer implements DraftProducerPort {
    final AtomicReference<RuntimeException> failure = new AtomicReference<>();
    private final List<GenerationRequest> produced = new ArrayList<>();

    @Override
    public synchronized void produce(GenerationRequest request) {
      produced.add(request);
      RuntimeException toThrow = failure.get();
      if (toThrow != null) {
        throw toThrow;
      }
    }

    synchronized List<GenerationRequest> produced() {
      return List.copyOf(produced);
    }

    synchronized void reset() {
      produced.clear();
      failure.set(null);
    }
  }

  /** Material de ejemplo y generador controlable en lugar del simulado. */
  @TestConfiguration
  static class Config {
    @Bean
    InMemoryGeneratorMaterialAdapter generatorMaterial() {
      return SampleCourseMaterial.load();
    }

    @Bean
    @Primary
    ControllableProducer controllableProducer() {
      return new ControllableProducer();
    }
  }

  @Autowired protected InMemoryGeneratorMaterialAdapter material;
  @Autowired protected GenerationJobRunner runner;
  @Autowired protected GenerationRequestStore store;
  @Autowired protected ControllableProducer producer;

  @BeforeEach
  void clean() {
    jdbc.update("delete from llm.generation_review_events");
    jdbc.update("delete from llm.generation_draft_questions");
    jdbc.update("delete from llm.generation_drafts");
    jdbc.update("delete from llm.generation_requests");
    producer.reset();
  }

  protected static String requestBody(UUID... documents) {
    StringBuilder docs = new StringBuilder();
    for (UUID document : documents) {
      docs.append(docs.length() == 0 ? "" : ",").append("{\"document_id\":\"").append(document).append("\"}");
    }
    return """
        {"kind":"THEORY","total_questions":10,
         "type_percent":{"MULTIPLE_CHOICE":60,"TRUE_FALSE":20,"OPEN_ANSWER":20},
         "difficulty_percent":{"MEDIUM":100},
         "documents":[%s],"focus_topic":"listas","instructions":"Preguntas cortas"}"""
        .formatted(docs);
  }

  protected static String validBody() {
    return requestBody(SampleCourseMaterial.NOTES.id(), SampleCourseMaterial.GUIDE.id());
  }

  protected MockHttpServletRequestBuilder create(String body, UUID key) {
    return asTeacher(post(BASE), COHORT)
        .header("Idempotency-Key", key.toString())
        .header("X-Request-Id", "req-it-1")
        .header("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01")
        .content(body);
  }

  protected long rows() {
    Long count = jdbc.queryForObject("select count(*) from llm.generation_requests", Long.class);
    return count == null ? 0 : count;
  }

  protected String statusOf(String id) throws Exception {
    return body(mvc.perform(asTeacher(get(BASE + "/" + id), COHORT)).andExpect(status().isOk()))
        .get("status")
        .asText();
  }

  protected String accept(UUID key) throws Exception {
    return body(mvc.perform(create(validBody(), key)).andExpect(status().isAccepted())).get("id").asText();
  }
}
