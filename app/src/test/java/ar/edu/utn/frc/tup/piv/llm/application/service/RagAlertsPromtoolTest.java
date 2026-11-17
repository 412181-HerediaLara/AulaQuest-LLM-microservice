package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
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

  /** Código que el script devuelve al omitirse (convención de los test runners: 77 = skip). */
  private static final int SKIPPED_EXIT_CODE = 77;

  @Test
  void alertRulesFireForANewFailureCodeAndForAMissingResult() throws Exception {
    Assumptions.assumeTrue(
        alertRulesToolingAvailable(), "ni promtool ni Docker disponibles; se omite la prueba");
    // En Windows, `bash` puede resolverse al lanzador de WSL sin ninguna distro instalada (queda
    // en System32 antes que Git Bash en el PATH): ese `bash` falla con cualquier script y no dice
    // nada de las reglas, así que se omite en vez de reportar una falla ajena al código.
    Assumptions.assumeTrue(
        commandAvailable("bash", "-c", "exit 0"), "no hay un bash que pueda ejecutar el script");
    // Ruta relativa a la raíz del repo: en Windows `bash` puede ser el de WSL, que no entiende
    // `D:\...`; una ruta relativa con `/` sirve igual en Git Bash, WSL y Linux.
    // El código de omisión va como argumento y no como variable de entorno: el `bash` de WSL no
    // recibe las variables de Windows salvo que estén en WSLENV.
    Process process =
        new ProcessBuilder(
                "bash", "scripts/validate-rag-alerts.sh", "--skip-exit-code=" + SKIPPED_EXIT_CODE)
            .directory(repoRoot().toFile())
            .inheritIO()
            .start();
    int exitCode = process.waitFor();
    // El `bash` que se ejecuta puede no ver las herramientas que sí ve la JVM (p. ej. WSL sin
    // Docker): se reporta como omitida, no como validada.
    Assumptions.assumeFalse(
        exitCode == SKIPPED_EXIT_CODE, "el bash usado no tiene promtool ni Docker; se omite");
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
