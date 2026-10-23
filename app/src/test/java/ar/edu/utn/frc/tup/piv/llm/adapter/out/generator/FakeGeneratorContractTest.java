package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.generator.QuestionJsonReader;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.QuestionPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.AnswerGrounding;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidQuestionException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanSlot;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAssignment;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Prueba cruzada independiente del modelo {@code fake-generator}: arma el prompt como lo hace
 * {@code QuestionGenerationService} (sistema + usuario concatenados por el adaptador del gateway),
 * invoca al {@code FakeProviderAdapter} real y valida la respuesta con {@link QuestionJsonReader} y
 * {@link AnswerGrounding}, los mismos componentes que usan el productor y la regeneración. Usa los
 * fragmentos reales de {@code labs/html/generador-demo/material.json}, no fixtures propios.
 */
class FakeGeneratorContractTest {

  /** Documento del material de la demo, resuelto desde el directorio del módulo {@code app}. */
  private static final Path MATERIAL =
      Path.of("..", "labs", "html", "generador-demo", "material.json");

  /** Nivel fijo del plan; la dificultad la impone el plan, no el modelo. */
  private static final Difficulty DIFFICULTY = Difficulty.MEDIUM;

  /** Capacidad de salida por defecto del runtime, igual que {@code LangChain4jModelAdapter}. */
  private static final int MAX_OUTPUT_TOKENS = 512;

  /** Invocaciones sobre el mismo fragmento: una generación y tres regeneraciones. */
  private static final int GENERATION_AND_REGENERATIONS = 4;

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final FakeProviderAdapter adapter = new FakeProviderAdapter(new ObjectMapper());
  private final QuestionJsonReader reader =
      new QuestionJsonReader(new ObjectMapper(), GeneratorLimits.defaults());
  private final ProviderCredentialMaterial credential =
      new ProviderCredentialMaterial("fake", Map.of(), Map.of());
  private final InferenceSettings settings =
      new InferenceSettings("test", null, null, null, null, false, MAX_OUTPUT_TOKENS);

  @Test
  void everyQuestionTypeIsReadableForEveryDemoFragment() throws IOException {
    List<SourceFragment> fragments = materialFragments();
    assertThat(fragments).isNotEmpty();

    List<String> failures = new ArrayList<>();
    for (QuestionType type : QuestionType.values()) {
      for (SourceFragment source : fragments) {
        String failure = failureOf(type, source);
        if (!Objects.equals(failure, expectedFailure(type, source))) {
          failures.add(type + " / " + source.id() + " -> " + failure);
        }
      }
    }

    assertThat(failures).isEmpty();
  }

  @Test
  void aNumericQuestionFromAFragmentWithNumbersIsGrounded() {
    SourceFragment source =
        new SourceFragment(
            UUID.randomUUID(), UUID.randomUUID(), "Redes", 1, 0,
            "El puerto por defecto de HTTP es el 80 y el de HTTPS es el 443.");

    assertThat(failureOf(QuestionType.NUMERIC, source)).isNull();
    assertThat(failureOf(QuestionType.CLOZE, source)).isNull();
  }

  /** La numérica tiene que salir del fragmento: sin números no queda respaldada.
   * @param type tipo pedido del plan
   * @param source fragmento asignado
   * @return el motivo esperado, o {@code null} si la pregunta tiene que pasar */
  private static String expectedFailure(QuestionType type, SourceFragment source) {
    boolean withoutNumbers = source.text().chars().noneMatch(Character::isDigit);
    return type == QuestionType.NUMERIC && withoutNumbers
        ? "sin respaldo: [expectedValue debe aparecer en el fragmento fuente]"
        : null;
  }

  @Test
  void fourInvocationsOnTheSameFragmentStayValid() throws IOException {
    SourceFragment source = materialFragments().get(0);

    List<String> failures = new ArrayList<>();
    for (QuestionType type : QuestionType.values()) {
      for (int invocation = 1; invocation <= GENERATION_AND_REGENERATIONS; invocation++) {
        String failure = failureOf(type, source);
        if (!Objects.equals(failure, expectedFailure(type, source))) {
          failures.add(type + " invocation " + invocation + " -> " + failure);
        }
      }
    }

    assertThat(failures).isEmpty();
  }

  /** Arma el prompt igual que el productor: sistema y usuario, concatenados como el gateway.
   * @param type tipo pedido del plan
   * @param source fragmento asignado
   * @return el prompt neutro que recibe el proveedor */
  private String prompt(QuestionType type, SourceFragment source) {
    PlanSlot slot = new PlanSlot(type, DIFFICULTY);
    QuestionAssignment assignment = new QuestionAssignment(slot, source);
    return QuestionPrompt.system()
        + "\n\n"
        + QuestionPrompt.user(assignment, null, null, List.of(), reader.choiceOptions());
  }

  /** Invoca al modelo simulado y valida la respuesta con el lector real.
   * @param type tipo pedido del plan
   * @param source fragmento asignado
   * @return {@code null} si la respuesta pasó el lector y el respaldo; el motivo si no */
  private String failureOf(QuestionType type, SourceFragment source) {
    PlanSlot slot = new PlanSlot(type, DIFFICULTY);
    String reply =
        adapter
            .invoke(
                credential,
                new ProviderInvocation(
                    FakeProviderAdapter.GENERATOR_MODEL_ID,
                    prompt(type, source),
                    settings,
                    Duration.ofSeconds(1)))
            .text();
    try {
      GeneratedQuestion question = reader.read(reply, slot, source);
      List<String> grounding = AnswerGrounding.errorsOf(question);
      return grounding.isEmpty() ? null : "sin respaldo: " + grounding;
    } catch (InvalidQuestionException | ProviderException exception) {
      return exception.getMessage();
    }
  }

  /** Lee los documentos y fragmentos reales del material de la demo.
   * @return todos los fragmentos con su documento
   * @throws IOException si el material no se puede leer */
  private static List<SourceFragment> materialFragments() throws IOException {
    JsonNode root =
        MAPPER.readTree(
            Files.readString(MATERIAL, StandardCharsets.UTF_8));
    List<SourceFragment> fragments = new ArrayList<>();
    for (JsonNode document : root.path("documents")) {
      UUID documentId = UUID.fromString(document.path("id").asText());
      String documentName = document.path("name").asText();
      for (JsonNode fragment : document.path("fragments")) {
        fragments.add(
            new SourceFragment(
                UUID.fromString(fragment.path("id").asText()),
                documentId,
                documentName,
                fragment.path("page_number").asInt(),
                fragment.path("chunk_index").asInt(),
                fragment.path("text").asText()));
      }
    }
    return fragments;
  }
}
