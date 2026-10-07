package ar.edu.utn.frc.tup.piv.llm.moderation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * INT-02: el YAML de moderación firmado con chat no cambia sin que nadie se entere. El contrato
 * ({@code CONTRATO-MODERACION-LLM-CHAT.md}, Anexo F) guarda el SHA-256 del YAML y la versión. Si el YAML cambia, este
 * test falla hasta que se suba la versión y se actualice el hash en el mismo cambio, que es cuando hay que avisarle a
 * chat por escrito (sección 10 del contrato).
 *
 * <p>El AsyncAPI no se hashea entero: lo comparten todos los eventos de {@code llm.events} y cualquier cambio ajeno
 * rompería este test. Sus eventos de moderación los cubre {@code ModerationEventsAsyncApiContractTest}.
 */
class ModerationContractHashTest {

    private static final String YAML = "llm-service-v1-moderacion.openapi.yaml";
    private static final String CONTRACT_DOC = "CONTRATO-MODERACION-LLM-CHAT.md";
    private static final Pattern RECORDED = Pattern.compile(
            "`" + Pattern.quote(YAML) + "`\\s*\\|\\s*([0-9]+\\.[0-9]+\\.[0-9]+)\\s*\\|\\s*`([0-9a-f]{64})`");
    private static final Pattern YAML_VERSION = Pattern.compile("(?m)^\\s{2}version:\\s*([0-9]+\\.[0-9]+\\.[0-9]+)\\s*$");

    private static Path contractsDir() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path candidate = dir.resolve("docs").resolve("contracts");
            if (Files.exists(candidate.resolve(YAML))) {
                return candidate;
            }
        }
        throw new IllegalStateException("No se encontró docs/contracts/" + YAML);
    }

    /** Saltos de línea LF: el mismo archivo da el mismo hash en Windows (CRLF) y en CI (LF). */
    static String sha256(String text) {
        try {
            byte[] bytes = text.replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** @return mensaje de error si el YAML no coincide con lo registrado, o {@code null} si coincide */
    static String mismatch(String yaml, String recordedVersion, String recordedHash) {
        Matcher version = YAML_VERSION.matcher(yaml);
        String actualVersion = version.find() ? version.group(1) : "?";
        String actualHash = sha256(yaml);
        if (actualVersion.equals(recordedVersion) && actualHash.equals(recordedHash)) {
            return null;
        }
        return "El contrato " + YAML + " cambió (versión " + actualVersion + ", sha256 " + actualHash + ") y el "
                + CONTRACT_DOC + " (Anexo F) registra la versión " + recordedVersion + " con sha256 " + recordedHash
                + ". Subí la versión del YAML, actualizá el Anexo F en el mismo cambio y avisale a chat por escrito.";
    }

    private static Matcher recorded() throws IOException {
        String doc = Files.readString(contractsDir().resolve(CONTRACT_DOC), StandardCharsets.UTF_8);
        Matcher matcher = RECORDED.matcher(doc);
        assertThat(matcher.find()).as("el Anexo F de %s registra la versión y el sha256 de %s", CONTRACT_DOC, YAML).isTrue();
        return matcher;
    }

    @Test
    void theModerationYamlMatchesTheHashRecordedInTheContract() throws IOException {
        Matcher recorded = recorded();
        String yaml = Files.readString(contractsDir().resolve(YAML), StandardCharsets.UTF_8);

        assertThat(mismatch(yaml, recorded.group(1), recorded.group(2))).isNull();
    }

    /** Must fail if the check stops detecting a change: one edited character in the YAML is enough to break it. */
    @Test
    void aChangedYamlIsDetected() throws IOException {
        Matcher recorded = recorded();
        String yaml = Files.readString(contractsDir().resolve(YAML), StandardCharsets.UTF_8);

        assertThat(mismatch(yaml + "# cambio sin versionar\n", recorded.group(1), recorded.group(2)))
                .contains("cambió", "Anexo F", "avisale a chat");
    }

    @Test
    void theHashIgnoresLineEndings() {
        assertThat(sha256("a\r\nb\r\n")).isEqualTo(sha256("a\nb\n"));
        assertThat(sha256("a\nb\n")).isNotEqualTo(sha256("a\nc\n"));
    }
}
