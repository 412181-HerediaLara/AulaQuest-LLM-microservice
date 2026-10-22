package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.InMemoryGeneratorMaterialAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.QuestionDraftProducer;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.SampleCourseMaterial;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.GatewayCoursesMembershipClient;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.QuestionModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.FragmentSelectionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.QuestionGenerationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.QuestionJsonReader;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequestValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;

/**
 * Base de los ITs de la revisión (EP-11·H03·T7). Enciende el productor real con un
 * {@link QuestionModelPort} controlable desde la prueba y un material en memoria con fragmentos
 * suficientes para un parcial de 15 preguntas, del que se puede retirar un documento. El trabajo
 * sigue usando el productor controlable de {@link AbstractGenerationIT} para marcar los pedidos
 * como READY; el borrador lo produce el productor real, invocado por la prueba. También dobla el
 * servicio de cursos para simular un alumno y un servicio caído.
 */
@TestPropertySource(properties = "llm.generator.jobs.producer=real")
@Import(AbstractGenerationReviewIT.ReviewConfig.class)
abstract class AbstractGenerationReviewIT extends AbstractGenerationIT {

  /** Cohorte cuyo servicio de cursos responde 503, para el fallo de servidor. */
  protected static final UUID DOWN_COHORT =
      UUID.fromString("00000000-0000-0000-0000-00000000d0d0");
  /** Alumno activo de cualquier cohorte: nunca es docente. */
  protected static final UUID STUDENT_USER =
      UUID.fromString("00000000-0000-0000-0000-0000000057de");
  /** Documento ampliado para que el plan de 15 preguntas tenga fragmentos suficientes. */
  protected static final UUID EXTRA_DOC =
      UUID.nameUUIDFromBytes("review-extra-doc".getBytes(StandardCharsets.UTF_8));

  /** Plan de 15 preguntas repartidas entre los cuatro tipos. */
  protected static final String BODY_15 =
      """
      {"kind":"THEORY","total_questions":15,
       "type_percent":{"MULTIPLE_CHOICE":40,"TRUE_FALSE":20,"SHORT_ANSWER":20,"OPEN_ANSWER":20},
       "difficulty_percent":{"EASY":20,"MEDIUM":60,"HARD":20},
       "documents":[%s],"focus_topic":"listas","instructions":"Preguntas cortas"}"""
          .formatted(
              "{\"document_id\":\"" + SampleCourseMaterial.NOTES.id() + "\"},"
                  + "{\"document_id\":\""
                  + SampleCourseMaterial.GUIDE.id()
                  + "\"},{\"document_id\":\""
                  + EXTRA_DOC
                  + "\"}");

  /** Modelo controlable: responde el JSON de cada tipo y puede fallar o variar. */
  static final class ScriptedQuestionModel implements QuestionModelPort {
    private final AtomicInteger calls = new AtomicInteger();
    private final List<String> prompts = new CopyOnWriteArrayList<>();
    private volatile Function<String, String> responder = AbstractGenerationReviewIT::validFor;
    private volatile RuntimeException failure;

    @Override
    public ModelInvocationResult ask(String systemPrompt, String userPrompt) {
      prompts.add(userPrompt);
      calls.incrementAndGet();
      RuntimeException toThrow = failure;
      if (toThrow != null) {
        throw toThrow;
      }
      return new ModelInvocationResult(
          responder.apply(userPrompt), "fake", "fake-gen-v1", 10, 5);
    }

    void always(Function<String, String> next) {
      this.responder = next;
    }

    void failWith(RuntimeException next) {
      this.failure = next;
    }

    void reset() {
      this.responder = AbstractGenerationReviewIT::validFor;
      this.failure = null;
      this.calls.set(0);
      this.prompts.clear();
    }

    int calls() {
      return calls.get();
    }

    List<String> prompts() {
      return List.copyOf(prompts);
    }
  }

  /** Dobles de la revisión: modelo real, material ampliado, productor real y cursos controlable. */
  @TestConfiguration
  static class ReviewConfig {
    @Bean
    @Primary
    ScriptedQuestionModel scriptedQuestionModel() {
      return new ScriptedQuestionModel();
    }

    @Bean
    @Primary
    QuestionGenerationService reviewQuestionGenerationService(
        FragmentSelectionService selection,
        ScriptedQuestionModel model,
        QuestionJsonReader reader,
        GenerationRequestValidator validator) {
      return new QuestionGenerationService(selection, model, reader, validator);
    }

    @Bean
    @Primary
    InMemoryGeneratorMaterialAdapter reviewMaterial() {
      InMemoryGeneratorMaterialAdapter loaded = SampleCourseMaterial.load();
      MaterialDocument extra = new MaterialDocument(EXTRA_DOC, "Ampliacion.pdf", 3);
      loaded.addDocument(SampleCourseMaterial.COHORT, extra);
      for (int chunk = 0; chunk < 8; chunk++) {
        loaded.addFragment(
            new SourceFragment(
                UUID.randomUUID(),
                extra.id(),
                extra.name(),
                chunk / 3 + 1,
                chunk,
                "El material ampliado explica la recursion y los arboles binarios. Fragmento "
                    + chunk));
      }
      return loaded;
    }

    @Bean
    @Primary
    CourseMembershipPort reviewCourses(GatewayCoursesMembershipClient real) {
      return (cohort, user, caller) -> {
        if (DOWN_COHORT.equals(cohort)) {
          throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "courses down");
        }
        if (STUDENT_USER.equals(user)) {
          return new CourseMembershipPort.Membership("STUDENT", "ACTIVE");
        }
        return real.membership(cohort, user, caller);
      };
    }
  }

  @Autowired protected ScriptedQuestionModel model;
  @Autowired protected QuestionDraftProducer realProducer;
  @Autowired protected GenerationDraftStore draftStore;

  @BeforeEach
  void resetModel() {
    model.reset();
  }

  /** Base de las rutas del borrador de un pedido del curso-cohorte principal. */
  protected static String draftBase(String requestId) {
    return draftBaseFor(COHORT, requestId);
  }

  /** Base de las rutas del borrador de un pedido para un curso-cohorte concreto. */
  protected static String draftBaseFor(UUID courseCohortId, String requestId) {
    return "/api/llm/v1/courses/" + courseCohortId + "/generation-requests/" + requestId + "/draft";
  }

  /** Acepta un pedido con el cuerpo dado y lo deja READY. */
  protected String readyRequest(String body) throws Exception {
    String requestId =
        body(mvc.perform(create(body, UUID.randomUUID()))).get("id").asText();
    assertThat(runner.runNext()).isTrue();
    return requestId;
  }

  /** Genera la versión 1 del borrador con el productor real (idempotente). */
  protected void generate(String requestId) {
    GenerationRequest request =
        store.find(COHORT, TEACHER, UUID.fromString(requestId)).orElseThrow();
    realProducer.produce(request);
  }

  /** Acepta, marca READY y genera el borrador; devuelve el id del pedido. */
  protected String readyWithDraft(String body) throws Exception {
    String requestId = readyRequest(body);
    generate(requestId);
    return requestId;
  }

  /** GET de la última versión del borrador; falla si no es 2xx. */
  protected JsonNode draftOf(String requestId) throws Exception {
    return json.readTree(
        mvc.perform(asTeacher(get(draftBase(requestId)), COHORT))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  /** GET de una versión concreta del borrador; falla si no es 2xx. */
  protected JsonNode draftVersion(String requestId, int version) throws Exception {
    return json.readTree(
        mvc.perform(
                asTeacher(
                    get(draftBase(requestId)).queryParam("version", String.valueOf(version)),
                    COHORT))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  /** JSON válido para el tipo que pide el prompt. */
  static String validFor(String userPrompt) {
    String statement = "¿Pregunta de revisión suficientemente larga para el esquema?";
    if (userPrompt.contains("Tipo: MULTIPLE_CHOICE")) {
      return "{\"type\":\"MULTIPLE_CHOICE\",\"statement\":\"" + statement
          + "\",\"options\":[\"Alfa\",\"Beta\",\"Gamma\",\"Delta\"],\"correctOptionIndex\":1}";
    }
    if (userPrompt.contains("Tipo: TRUE_FALSE")) {
      return "{\"type\":\"TRUE_FALSE\",\"statement\":\"" + statement + "\",\"correctAnswer\":true}";
    }
    if (userPrompt.contains("Tipo: SHORT_ANSWER")) {
      return "{\"type\":\"SHORT_ANSWER\",\"statement\":\"" + statement
          + "\",\"correctAnswer\":\"" + singleWordOf(userPrompt) + "\"}";
    }
    return "{\"type\":\"OPEN_ANSWER\",\"statement\":\"" + statement
        + "\",\"expectedAnswer\":\"Una respuesta guía suficientemente larga para el esquema.\"}";
  }

  /** Primera palabra con letras del último bloque {@code <fragmento>}, apoyada en el material. */
  private static String singleWordOf(String prompt) {
    int close = prompt.lastIndexOf("</fragmento>");
    int open = close < 0 ? -1 : prompt.lastIndexOf("<fragmento>", close);
    String fragment =
        close < 0 || open < 0
            ? prompt
            : prompt.substring(open + "<fragmento>".length(), close);
    for (String token : fragment.split("\\s+")) {
      String word = token.replaceAll("[^\\p{L}\\p{N}]", "");
      if (word.length() >= 4) {
        return word;
      }
    }
    for (String token : fragment.split("\\s+")) {
      String word = token.replaceAll("[^\\p{L}\\p{N}]", "");
      if (word.length() >= 3) {
        return word;
      }
    }
    return "dato";
  }

  /** Compara los campos esperados sin los identificadores de traza. */
  protected static String bodyWithoutTrace(com.fasterxml.jackson.databind.node.ObjectNode node) {
    node.remove("request_id");
    node.remove("instance");
    node.remove("timestamp");
    return node.toString();
  }

  /** Cohortes y usuarios usados por los ITs de autorización. */
  protected static UUID otherCohort() {
    return UUID.nameUUIDFromBytes("review-other-course".getBytes(StandardCharsets.UTF_8));
  }
}
