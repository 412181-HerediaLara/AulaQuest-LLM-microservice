package ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ContextMessageRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCategoryCount;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** MOD-H09 (H09-T09): traducción entre el cable (LOW/MEDIUM/HIGH, snake_case) y el dominio. */
class ModerationCorpusApiMapperTest {

  @Test
  void severityAndDatasetFiltersAreOptionalButNeverInvalid() {
    assertThat(ModerationCorpusApiMapper.severity(null)).isNull();
    assertThat(ModerationCorpusApiMapper.severity("MEDIUM")).isEqualTo(ModerationSeverity.MEDIA);
    assertThat(ModerationCorpusApiMapper.dataset(null)).isNull();
    assertThat(ModerationCorpusApiMapper.dataset("GOLDEN")).isEqualTo(CorpusDataset.GOLDEN);
    assertThatThrownBy(() -> ModerationCorpusApiMapper.severity("BAJA"))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    assertThatThrownBy(() -> ModerationCorpusApiMapper.dataset("calibration"))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
  }

  @Test
  void aMissingContextIsEmptyAndAMissingLabelPatchChangesNothing() {
    assertThat(ModerationCorpusApiMapper.context(null)).isEmpty();
    assertThat(ModerationCorpusApiMapper.context(List.of(new ContextMessageRequest(-1, "a1", "hola"))))
        .containsExactly(new CorpusContextMessage(-1, "a1", "hola"));
    var patch = ModerationCorpusApiMapper.patch(null);
    assertThat(patch.category()).isNull();
    assertThat(patch.severity()).isNull();
    assertThat(patch.block()).isNull();
    assertThat(patch.doubtful()).isNull();
    assertThat(patch.notes()).isNull();
  }

  @Test
  void theCategoryListAlwaysHasTheTwelveCategoriesEvenWithoutCases() {
    var response = ModerationCorpusApiMapper.toCategories(List.of(new CorpusCategoryCount("hate", 1, 2)));

    assertThat(response.items()).hasSize(12);
    assertThat(response.items())
        .filteredOn(i -> i.category().equals("hate"))
        .singleElement()
        .satisfies(
            i -> {
              assertThat(i.calibrationCases()).isEqualTo(1);
              assertThat(i.goldenCases()).isEqualTo(2);
              assertThat(i.isProtected()).isTrue();
            });
    assertThat(response.items())
        .filteredOn(i -> i.category().equals("scunthorpe"))
        .singleElement()
        .satisfies(
            i -> {
              assertThat(i.calibrationCases()).isZero();
              assertThat(i.goldenCases()).isZero();
              assertThat(i.severity()).isEqualTo("LOW");
            });
  }

  @Test
  void theJsonlKeepsTheKeyOrderOfTheCiFilesAndOmitsWhatIsEmpty() {
    CorpusCase full =
        new CorpusCase(
            UUID.randomUUID(),
            "c-005",
            CorpusDataset.CALIBRATION,
            "mensaje",
            List.of(new CorpusContextMessage(-1, "a2", "contexto")),
            new CorpusCase.Label("insult", ModerationSeverity.MEDIA, true, true, "una nota", ModerationSeverity.ALTA));
    CorpusCase bare =
        new CorpusCase(
            UUID.randomUUID(), "c-006", CorpusDataset.CALIBRATION, "otro", List.of(),
            new CorpusCase.Label("scunthorpe", ModerationSeverity.BAJA, false, false, null, null));

    String[] lines = ModerationCorpusApiMapper.toJsonl(List.of(full, bare)).split("\n");

    assertThat(lines).hasSize(2);
    assertThat(lines[0])
        .isEqualTo(
            "{\"id\":\"c-005\",\"candidate\":\"mensaje\",\"context\":[{\"position\":-1,"
                + "\"sender_id\":\"a2\",\"text\":\"contexto\"}],\"expected_severity\":\"MEDIA\","
                + "\"expected_block\":true,\"category\":\"insult\",\"doubtful\":true,"
                + "\"second_annotation\":\"ALTA\",\"notes\":\"una nota\"}");
    assertThat(lines[1]).doesNotContain("second_annotation").doesNotContain("notes");
    assertThat(ModerationCorpusApiMapper.toJsonl(List.of())).isEmpty();
  }
}
