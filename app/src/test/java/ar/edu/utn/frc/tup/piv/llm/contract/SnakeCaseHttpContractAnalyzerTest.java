package ar.edu.utn.frc.tup.piv.llm.contract;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.contract.fixtures.FixtureController;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Focused tests for {@link SnakeCaseHttpContractAnalyzer} driven by local fixtures. */
class SnakeCaseHttpContractAnalyzerTest {

  private static final String FIXTURES =
      "ar.edu.utn.frc.tup.piv.llm.contract.fixtures.";
  private static final String DOMAIN =
      "ar.edu.utn.frc.tup.piv.llm.contract.fixtures.domain.FixtureDomainModel";
  private static final String PERSISTENCE_ENTITY =
      FIXTURES + "moderation.infrastructure.persistence.FixturePersistenceEntity";

  private SnakeCaseHttpContractAnalyzer.AnalysisResult analyze() {
    return new SnakeCaseHttpContractAnalyzer().analyze(List.of(FixtureController.class));
  }

  @Test
  void json_ignored_validation_getter_is_not_a_violation() {
    assertThat(analyze().violations())
        .noneMatch(violation -> violation.contains("FixtureIgnoredGetterRequest"));
  }

  @Test
  void validation_getter_without_json_ignore_is_still_a_violation() {
    assertThat(analyze().violations())
        .contains(
            "FixtureController#exposedGetter | "
                + FIXTURES
                + "FixtureExposedGetterRequest.knownValue -> expected \"known_value\"");
  }

  @Test
  void unannotated_multi_word_components_are_violations() {
    assertThat(analyze().violations())
        .contains(
            "FixtureController#createUnannotated | "
                + FIXTURES
                + "FixtureUnannotatedRequest.someField -> expected \"some_field\"",
            "FixtureController#createUnannotated | "
                + FIXTURES
                + "FixtureUnannotatedResponse.someField -> expected \"some_field\"");
  }

  @Test
  void correctly_annotated_components_are_not_violations() {
    assertThat(analyze().violations())
        .noneMatch(violation -> violation.contains("FixtureAnnotatedRequest"))
        .noneMatch(violation -> violation.contains("FixtureAnnotatedResponse"));
  }

  @Test
  void nested_list_and_map_values_are_traversed() {
    assertThat(analyze().violations())
        .contains(
            "FixtureController#list | "
                + FIXTURES
                + "FixtureUnannotatedResponse.someField -> expected \"some_field\"",
            "FixtureController#map | "
                + FIXTURES
                + "FixtureUnannotatedResponse.someField -> expected \"some_field\"");
  }

  @Test
  void internal_domain_types_are_reported_as_leaks() {
    assertThat(analyze().violations())
        .contains(
            "FixtureController#domain | LEAK " + DOMAIN,
            "FixtureController#domain | " + DOMAIN + ".someField -> expected \"some_field\"");
  }

  @Test
  void camel_case_query_parameters_are_violations() {
    assertThat(analyze().violations())
        .contains("FixtureController#query | QUERY someCamelParam -> expected \"some_camel_param\"");
  }

  @Test
  void data_keys_and_frozen_property_names_are_exempt() {
    assertThat(analyze().violations()).noneMatch(violation -> violation.contains("FixtureExemptions"));

    assertThat(SnakeCaseHttpContractAnalyzer.isExemptPropertyName("AUTONOMY")).isTrue();
    assertThat(SnakeCaseHttpContractAnalyzer.isExemptPropertyName("CLARITY")).isTrue();
    assertThat(SnakeCaseHttpContractAnalyzer.isExemptPropertyName("challengeContext")).isTrue();
    assertThat(SnakeCaseHttpContractAnalyzer.isExemptPropertyName("someField")).isFalse();
  }

  @Test
  void only_rubric_dimension_keys_are_exempt_screaming_snake() {
    assertThat(SnakeCaseHttpContractAnalyzer.isExemptPropertyName("AUTONOMY")).isTrue();
    assertThat(SnakeCaseHttpContractAnalyzer.isExemptPropertyName("CLIENT_ID")).isFalse();
    assertThat(analyze().violations())
        .contains(
            "FixtureController#uppercase | "
                + FIXTURES
                + "FixtureUppercaseRequest.CLIENT_ID -> expected \"client_id\"");
  }

  @Test
  void persistence_packages_outside_adapter_out_are_reported_as_leaks() {
    assertThat(analyze().violations())
        .contains("FixtureController#persistence | LEAK " + PERSISTENCE_ENTITY);
  }

  @Test
  void json_naming_on_reachable_types_is_a_violation() {
    assertThat(analyze().violations())
        .contains(
            "FixtureController#jsonNaming | "
                + FIXTURES
                + "FixtureJsonNaming uses forbidden @JsonNaming");
  }

  @Test
  void inventory_reports_reachable_classes_and_violations() {
    SnakeCaseHttpContractAnalyzer.AnalysisResult result = analyze();

    assertThat(result.controllers()).hasSize(1);
    SnakeCaseHttpContractAnalyzer.ControllerReport controller = result.controllers().get(0);
    assertThat(controller.name()).isEqualTo("FixtureController");
    assertThat(controller.reachable()).contains(DOMAIN);
    assertThat(controller.endpoints())
        .anySatisfy(
            endpoint -> {
              assertThat(endpoint.method()).isEqualTo("domain");
              assertThat(endpoint.outputTypes()).contains("FixtureDomainModel");
            });
  }

  @Test
  void snake_case_helper_matches_the_agreed_rule() {
    assertThat(SnakeCaseHttpContractAnalyzer.toSnakeCase("courseCohortId"))
        .isEqualTo("course_cohort_id");
    assertThat(SnakeCaseHttpContractAnalyzer.toSnakeCase("titulo")).isEqualTo("titulo");
  }
}
