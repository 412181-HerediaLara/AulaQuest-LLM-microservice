package ar.edu.utn.frc.tup.piv.llm.contract;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.contract.ContractSnakeCaseAnalyzer.FileResult;
import ar.edu.utn.frc.tup.piv.llm.contract.ContractSnakeCaseAnalyzer.Violation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Guía de la migración a snake_case: falla mientras algún nombre de propiedad de body (claves bajo
 * {@code properties[]}) o de query param de los contratos HTTP de {@code llm-service}, o alguna clave
 * del ejemplo JSON, no viaje en snake_case. No reescribe los contratos: solo los revisa y deja el
 * inventario en {@code app/target/snake-guard/contracts.md}.
 *
 * <p>El evento (AsyncAPI) no se recorre en esta ronda por decisión del usuario; el analizador sí
 * acepta un tercer archivo cuando la migración de eventos se retome.
 */
class ContractSnakeCaseTest {

    private static final String OPENAPI = "docs/contracts/llm-service.openapi.yaml";
    private static final String MODERACION = "docs/contracts/llm-service-v1-moderacion.openapi.yaml";
    private static final String EXAMPLE =
            "app/src/test/resources/contract-example/theory-question-set.example.json";

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void contractsUseSnakeCaseWireNames() throws IOException {
        Path root = repoRoot();
        List<FileResult> results = List.of(
                analyzeOpenApi(root, root.resolve(OPENAPI)),
                analyzeOpenApi(root, root.resolve(MODERACION)),
                analyzeJson(root.resolve(EXAMPLE)));

        writeReport(root, results);
        results.forEach(result -> System.out.printf(
                "[snake-guard] %s: %d propiedades, %d violaciones%n",
                result.source(), result.checked(), result.violations().size()));

        List<Violation> violations = results.stream()
                .flatMap(result -> result.violations().stream())
                .toList();
        violations.forEach(violation -> System.out.println("[snake-guard] " + violation));

        String detail = violations.stream()
                .map(Violation::toString)
                .collect(Collectors.joining(System.lineSeparator()));
        assertThat(violations)
                .as("Los contratos HTTP deben viajar en snake_case. Violaciones:%n%s", detail)
                .isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static FileResult analyzeOpenApi(Path root, Path file) throws IOException {
        Map<String, Object> document;
        try (InputStream in = Files.newInputStream(file)) {
            document = (Map<String, Object>) new Yaml().load(in);
        }
        return ContractSnakeCaseAnalyzer.analyzeOpenApi(relative(root, file), document);
    }

    private static FileResult analyzeJson(Path file) throws IOException {
        JsonNode example = JSON.readTree(Files.readAllBytes(file));
        return ContractSnakeCaseAnalyzer.analyzeJson(
                file.getFileName().toString(), example);
    }

    private static void writeReport(Path root, List<FileResult> results) throws IOException {
        Path report = root.resolve("app/target/snake-guard/contracts.md");
        Files.createDirectories(report.getParent());
        Files.writeString(report, ContractSnakeCaseAnalyzer.renderMarkdown(results),
                StandardCharsets.UTF_8);
    }

    private static String relative(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    /** Sube desde el directorio de trabajo hasta encontrar la raíz del repo (sirve desde `app/` o la raíz). */
    private static Path repoRoot() {
        for (Path directory = Path.of("").toAbsolutePath(); directory != null; directory = directory.getParent()) {
            if (Files.exists(directory.resolve(OPENAPI))) {
                return directory;
            }
        }
        throw new IllegalStateException("No se encontró la raíz del repo a partir de " + Path.of("").toAbsolutePath());
    }
}
