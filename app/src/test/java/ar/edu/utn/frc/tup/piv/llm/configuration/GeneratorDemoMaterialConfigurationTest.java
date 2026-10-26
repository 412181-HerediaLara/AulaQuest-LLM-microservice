package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.CoverageFragmentSelector;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentCandidates;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ExamPlan;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanSlot;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAssignment;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GeneratorDemoMaterialConfigurationTest {

  private static final String PROPERTY = GeneratorDemoMaterialConfiguration.MATERIAL_PATH_PROPERTY;
  private static final UUID COHORT = UUID.fromString("77777777-7777-7777-7777-777777777777");
  private static final UUID OTHER_COHORT = UUID.fromString("88888888-8888-8888-8888-888888888888");
  private static final UUID FIRST_DOCUMENT = UUID.fromString("a1000000-0000-0000-0000-000000000001");
  private static final UUID SECOND_DOCUMENT = UUID.fromString("a1000000-0000-0000-0000-000000000002");
  private static final UUID THIRD_DOCUMENT = UUID.fromString("a1000000-0000-0000-0000-000000000003");
  private static final UUID FIRST_FRAGMENT = UUID.fromString("f1000000-0000-0000-0000-000000000001");
  private static final String FIRST_FRAGMENT_TEXT =
      "Una variable es un espacio con nombre que guarda un valor de un tipo determinado.";

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(GeneratorDemoMaterialConfiguration.class);

  @TempDir Path tempDir;

  @Test
  void registersTheMaterialWhenThePathIsConfigured() throws IOException {
    Path file = writeSmallMaterial();

    runner
        .withPropertyValues(PROPERTY + "=" + file)
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              GeneratorMaterialPort material = context.getBean(GeneratorMaterialPort.class);
              assertThat(material.activeDocuments(COHORT, List.of(FIRST_DOCUMENT)))
                  .extracting(MaterialDocument::name)
                  .containsExactly("Tema 1.pdf");
              assertThat(material.fragments(COHORT, FIRST_DOCUMENT, 1, 1))
                  .extracting(SourceFragment::id)
                  .containsExactly(FIRST_FRAGMENT);
              assertThat(material.fragments(COHORT, FIRST_DOCUMENT, 1, 1))
                  .extracting(SourceFragment::text)
                  .containsExactly(FIRST_FRAGMENT_TEXT);
            });
  }

  @Test
  void onlyTheFileCohortSeesTheMaterialByDefault() throws IOException {
    GeneratorMaterialPort material = GeneratorDemoMaterialConfiguration.load(writeSmallMaterial());

    assertThat(material.activeDocuments(COHORT)).hasSize(1);
    assertThat(material.activeDocuments(OTHER_COHORT)).isEmpty();
    assertThat(material.activeDocuments(OTHER_COHORT, List.of(FIRST_DOCUMENT))).isEmpty();
  }

  @Test
  void everyCohortSeesTheMaterialWhenSharedAcrossCohorts() throws IOException {
    GeneratorMaterialPort material =
        GeneratorDemoMaterialConfiguration.load(writeSmallMaterial(), true);

    assertThat(material.activeDocuments(OTHER_COHORT))
        .extracting(MaterialDocument::name)
        .containsExactly("Tema 1.pdf");
    assertThat(material.activeDocuments(OTHER_COHORT, List.of(FIRST_DOCUMENT))).hasSize(1);
    assertThat(material.fragments(OTHER_COHORT, FIRST_DOCUMENT, 1, 1))
        .extracting(SourceFragment::id)
        .containsExactly(FIRST_FRAGMENT);
    assertThat(material.usedFragmentIds(OTHER_COHORT)).isEmpty();
  }

  @Test
  void sharesTheMaterialAcrossCohortsOnlyWhenThePropertyIsTrue() throws IOException {
    Path file = writeSmallMaterial();

    runner
        .withPropertyValues(
            PROPERTY + "=" + file, GeneratorDemoMaterialConfiguration.ALL_COHORTS_PROPERTY + "=true")
        .run(
            context ->
                assertThat(context.getBean(GeneratorMaterialPort.class).activeDocuments(OTHER_COHORT))
                    .hasSize(1));
    runner
        .withPropertyValues(PROPERTY + "=" + file)
        .run(
            context ->
                assertThat(context.getBean(GeneratorMaterialPort.class).activeDocuments(OTHER_COHORT))
                    .isEmpty());
  }

  @Test
  void doesNotRegisterTheMaterialWithoutThePath() {
    runner.run(
        context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).doesNotHaveBean(GeneratorMaterialPort.class);
        });
  }

  @Test
  void doesNotRegisterTheMaterialWithABlankPath() {
    runner
        .withPropertyValues(PROPERTY + "=   ")
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context).doesNotHaveBean(GeneratorMaterialPort.class);
            });
  }

  @Test
  void aMissingFileFailsWithAClearMessage() {
    Path missing = tempDir.resolve("no-existe.json");

    assertThatThrownBy(() -> GeneratorDemoMaterialConfiguration.load(missing))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("no existe")
        .hasMessageContaining(missing.toString());
  }

  @Test
  void anInvalidJsonFailsWithAClearMessage() throws IOException {
    Path invalid = tempDir.resolve("invalido.json");
    Files.writeString(invalid, "{ no es json");

    assertThatThrownBy(() -> GeneratorDemoMaterialConfiguration.load(invalid))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("no es un JSON válido")
        .hasMessageContaining(invalid.toString());
  }

  @Test
  void anIncompleteJsonFailsWithAClearMessage() throws IOException {
    Path incomplete = tempDir.resolve("incompleto.json");
    Files.writeString(incomplete, "{\"documents\":[]}");

    assertThatThrownBy(() -> GeneratorDemoMaterialConfiguration.load(incomplete))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("incompleto");
  }

  @Test
  void theRealDemoMaterialCoversFifteenQuestions() {
    GeneratorMaterialPort material = GeneratorDemoMaterialConfiguration.load(repoMaterial());

    List<UUID> documentIds = List.of(FIRST_DOCUMENT, SECOND_DOCUMENT, THIRD_DOCUMENT);
    List<MaterialDocument> documents = material.activeDocuments(COHORT, documentIds);
    assertThat(documents).hasSize(3);

    List<DocumentCandidates> candidates =
        documents.stream()
            .map(
                document ->
                    new DocumentCandidates(
                        document.id(),
                        material.fragments(COHORT, document.id(), 1, document.pageCount())))
            .toList();
    assertThat(candidates.stream().mapToLong(list -> list.fragments().size()).sum())
        .isGreaterThanOrEqualTo(15);

    List<QuestionAssignment> assignments =
        CoverageFragmentSelector.select(candidates, "fundamentos de programación", fifteenPlan(), 42L);

    assertThat(assignments).hasSize(15);
    assertThat(assignments).extracting(assignment -> assignment.fragment().id()).doesNotHaveDuplicates();
    assertThat(assignments)
        .allSatisfy(assignment -> assertThat(assignment.fragment().text()).isNotBlank());
  }

  private Path writeSmallMaterial() throws IOException {
    Path file = tempDir.resolve("material.json");
    Files.writeString(
        file,
        "{\n"
            + "  \"course_cohort_id\": \"77777777-7777-7777-7777-777777777777\",\n"
            + "  \"documents\": [{\n"
            + "    \"id\": \"a1000000-0000-0000-0000-000000000001\",\n"
            + "    \"name\": \"Tema 1.pdf\",\n"
            + "    \"page_count\": 1,\n"
            + "    \"fragments\": [{\n"
            + "      \"id\": \"f1000000-0000-0000-0000-000000000001\",\n"
            + "      \"page_number\": 1,\n"
            + "      \"chunk_index\": 0,\n"
            + "      \"text\": \"" + FIRST_FRAGMENT_TEXT + "\"\n"
            + "    }]\n"
            + "  }]\n"
            + "}\n");
    return file;
  }

  private static ExamPlan fifteenPlan() {
    QuestionType[] types = QuestionType.values();
    Difficulty[] difficulties = Difficulty.values();
    return new ExamPlan(
        IntStream.range(0, 15)
            .mapToObj(
                index ->
                    new PlanSlot(types[index % types.length], difficulties[index % difficulties.length]))
            .toList());
  }

  private static Path repoMaterial() {
    Path directory = Path.of("").toAbsolutePath();
    while (directory != null) {
      Path candidate = directory.resolve("labs").resolve("html").resolve("generador-demo").resolve("material.json");
      if (Files.isRegularFile(candidate)) {
        return candidate;
      }
      directory = directory.getParent();
    }
    throw new IllegalStateException("No se encontró labs/html/generador-demo/material.json");
  }
}
