package ar.edu.utn.frc.tup.piv.llm.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Pruebas del analizador de contratos snake_case con YAML/JSON mínimos: fijan las reglas de
 * recorrido (violación, exención de path/header, query params, {@code $ref} seguido una sola vez).
 */
class ContractSnakeCaseAnalyzerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @SuppressWarnings("unchecked")
    private static ContractSnakeCaseAnalyzer.FileResult openApi(String yaml) {
        return ContractSnakeCaseAnalyzer.analyzeOpenApi(
                "inline.yaml", (Map<String, Object>) new Yaml().load(yaml));
    }

    private static List<String> names(ContractSnakeCaseAnalyzer.FileResult result) {
        return result.violations().stream().map(ContractSnakeCaseAnalyzer.Violation::name).toList();
    }

    @Test
    void aCamelCaseBodyPropertyIsAViolation() {
        ContractSnakeCaseAnalyzer.FileResult result = openApi("""
                openapi: 3.0.3
                components:
                  schemas:
                    Example:
                      type: object
                      properties:
                        challengeId: {type: string}
                """);

        assertThat(names(result)).containsExactly("challengeId");
        ContractSnakeCaseAnalyzer.Violation violation = result.violations().get(0);
        assertThat(violation.expected()).isEqualTo("challenge_id");
        assertThat(violation.pointer())
                .isEqualTo("#/components/schemas/Example/properties/challengeId");
        assertThat(violation.toString()).isEqualTo(
                "inline.yaml:#/components/schemas/Example/properties/challengeId"
                        + " -> \"challengeId\" expected \"challenge_id\"");
    }

    @Test
    void aSnakeCaseBodyPropertyIsAcceptedAndCounted() {
        ContractSnakeCaseAnalyzer.FileResult result = openApi("""
                openapi: 3.0.3
                components:
                  schemas:
                    Example:
                      type: object
                      properties:
                        challenge_id: {type: string}
                        titulo: {type: string}
                """);

        assertThat(result.violations()).isEmpty();
        assertThat(result.checked()).isEqualTo(2);
    }

    @Test
    void pathAndHeaderParametersAreExemptButQueryParametersAreChecked() {
        ContractSnakeCaseAnalyzer.FileResult result = openApi("""
                openapi: 3.0.3
                components:
                  parameters:
                    CourseId: {name: courseId, in: path, schema: {type: string}}
                    RequestId: {name: X-Request-Id, in: header, schema: {type: string}}
                    Filter: {name: courseCohortId, in: query, schema: {type: string}}
                """);

        assertThat(names(result)).containsExactly("courseCohortId");
    }

    @Test
    void aRequiredNameWithoutAPropertyIsStillChecked() {        ContractSnakeCaseAnalyzer.FileResult result = openApi("""
                openapi: 3.0.3
                components:
                  schemas:
                    Example:
                      type: object
                      required: [missingField]
                      properties:
                        ok: {type: string}
                """);

        assertThat(names(result)).containsExactly("missingField");
    }

    @Test
    void allCapsDataKeysAndChallengeContextAreExempt() {
        ContractSnakeCaseAnalyzer.FileResult result = openApi("""
                openapi: 3.0.3
                components:
                  schemas:
                    Dimensions:
                      type: object
                      required: [AUTONOMY, PROGRESSION]
                      properties:
                        AUTONOMY: {type: integer}
                        PROGRESSION: {type: integer}
                    Case:
                      type: object
                      properties:
                        challengeContext: {type: object}
                        challengeId: {type: string}
                """);

        assertThat(names(result)).containsExactly("challengeId");
        assertThat(ContractSnakeCaseAnalyzer.isDataKey("AUTONOMY")).isTrue();
        assertThat(ContractSnakeCaseAnalyzer.isDataKey("challengeContext")).isTrue();
        assertThat(ContractSnakeCaseAnalyzer.isDataKey("challengeId")).isFalse();
    }

    @Test
    void aReferenceIsFollowedOnlyOnce() {
        ContractSnakeCaseAnalyzer.FileResult result = openApi("""
                openapi: 3.0.3
                components:
                  schemas:
                    Bar:
                      type: object
                      properties:
                        barValue: {type: string}
                    Foo:
                      type: object
                      properties:
                        first: {$ref: '#/components/schemas/Bar'}
                        second: {$ref: '#/components/schemas/Bar'}
                """);

        assertThat(names(result)).containsExactly("barValue");
    }

    @Test
    void inlineRequestBodiesAndNestedSchemasAreVisited() {
        ContractSnakeCaseAnalyzer.FileResult result = openApi("""
                openapi: 3.0.3
                paths:
                  /things:
                    post:
                      requestBody:
                        content:
                          application/json:
                            schema:
                              allOf:
                                - type: object
                                  properties:
                                    thingId: {type: string}
                                - type: object
                                  properties:
                                    items:
                                      type: array
                                      items:
                                        type: object
                                        properties:
                                          nestedField: {type: string}
                      responses:
                        '200':
                          content:
                            application/json:
                              schema:
                                type: object
                                additionalProperties:
                                  type: object
                                  properties:
                                    dynamicValue: {type: string}
                """);

        assertThat(names(result))
                .containsExactlyInAnyOrder("thingId", "nestedField", "dynamicValue");
    }

    @Test
    void jsonExampleKeysAreCheckedRecursively() throws Exception {
        JsonNode example = JSON.readTree(
                "{\"courseCohortId\": \"x\", \"generation\": {\"promptVersion\": \"v\"},"
                        + " \"questions\": [{\"questionId\": \"q\", \"type\": \"OPEN_ANSWER\"}]}");

        ContractSnakeCaseAnalyzer.FileResult result =
                ContractSnakeCaseAnalyzer.analyzeJson("example.json", example);

        assertThat(names(result))
                .containsExactlyInAnyOrder("courseCohortId", "promptVersion", "questionId");
    }
}
