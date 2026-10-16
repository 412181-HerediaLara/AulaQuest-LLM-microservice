package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Corre {@code promtool test rules} sobre las reglas de alerta del RAG (HU #4008, tareas 7618/4011)
 * cuando hay {@code promtool} en el PATH o Docker para usar la imagen de Prometheus, para comprobar
 * que las alertas se **disparan** ante un fallo con un código canónico nuevo y ante un material sin
 * resultado. Si no hay ninguna de las dos herramientas, se omite: la estructura de las reglas la
 * valida igual {@link RagAlertsRulesTest}.
 */
class RagAlertsPromtoolTest {

  @Test
  void alertRulesFireForANewFailureCodeAndForAMissingResult() throws Exception {
    Assumptions.assumeTrue(
        alertRulesToolingAvailable(), "ni promtool ni Docker disponibles; se omite la prueba");
    // Ruta relativa a la raíz del repo: en Windows `bash` puede ser el de WSL, que no entiende
    // `D:\...`; una ruta relativa con `/` sirve igual en Git Bash, WSL y Linux.
    Process process =
        new ProcessBuilder("bash", "scripts/validate-rag-alerts.sh")
            .directory(repoRoot().toFile())
            .redirectErrorStream(true)
            .start();
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    System.out.print(output);
    int exitCode = process.waitFor();
    // El `bash` que se ejecuta puede no ver las herramientas que sí ve la JVM (p. ej. WSL sin
    // Docker): el script termina en 0 con SKIP. Se reporta como omitida, no como validada.
    Assumptions.assumeFalse(
        output.contains("SKIP:"), "el bash usado no tiene promtool ni Docker; se omite la prueba");
    assertThat(exitCode).as("promtool test rules").isZero();
  }

  private static boolean alertRulesToolingAvailable() {
    return commandAvailable("promtool", "--version") || commandAvailable("docker", "info");
  }

  private static boolean commandAvailable(String... command) {
    try {
      Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
      process.getInputStream().readAllBytes();
      return process.waitFor() == 0;
    } catch (IOException notAvailable) {
      return false;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private static Path repoRoot() {
    for (Path directory = Path.of("").toAbsolutePath(); directory != null;
        directory = directory.getParent()) {
      if (Files.exists(directory.resolve("scripts").resolve("validate-rag-alerts.sh"))) {
        return directory;
      }
    }
    throw new IllegalStateException("No se encontró la raíz del repo con el script de alertas");
  }
}
