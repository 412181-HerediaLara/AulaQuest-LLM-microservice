package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.harness.HarnessCheckpoint.RunRecord;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Variant;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Pruebas puras del checkpoint y del parseo de variantes del arnés (WS-J). */
class HarnessCheckpointTest {

  @TempDir
  Path dir;

  @Test
  void retomaDespuesDeReabrirElArchivo() throws IOException {
    Path file = dir.resolve("checkpoint.json");
    HarnessCheckpoint first = HarnessCheckpoint.load(file);
    first.add(run("k1", 1, "PASSED", null, 10));
    first.add(run("k1", 2, "FAILED_VERDICT", "PAR14_NOT_MET", 20));

    HarnessCheckpoint reopened = HarnessCheckpoint.load(file);

    assertThat(reopened.countFor("k1")).isEqualTo(2);
    assertThat(reopened.countFor("otra")).isZero();
    assertThat(reopened.totalCalls()).isEqualTo(30);
    assertThat(reopened.runs()).extracting(RunRecord::category)
        .containsExactly("PASSED", "FAILED_VERDICT");
  }

  @Test
  void cuentaLaRachaDe429DesdeLaUltimaCorrida() throws IOException {
    HarnessCheckpoint checkpoint = HarnessCheckpoint.load(dir.resolve("racha.json"));
    checkpoint.add(run("k", 1, "FAILED_TECHNICAL", HarnessCheckpoint.RATE_LIMIT_CODE, 1));
    checkpoint.add(run("k", 2, "PASSED", null, 1));
    assertThat(checkpoint.trailingRateLimits()).isZero();

    checkpoint.add(run("k", 3, "FAILED_TECHNICAL", HarnessCheckpoint.RATE_LIMIT_CODE, 1));
    checkpoint.add(run("k", 4, "FAILED_TECHNICAL", HarnessCheckpoint.RATE_LIMIT_CODE, 1));
    assertThat(checkpoint.trailingRateLimits()).isEqualTo(2);
  }

  @Test
  void variantAllDevuelveConSkillsYSinSkills() {
    assertThat(HarnessSettings.parseVariants("all")).containsExactly(new Variant(true), new Variant(false));
  }

  @Test
  void variantExplicitaSeparaPorPuntoYComa() {
    List<Variant> variants = HarnessSettings.parseVariants("skills=no; anclas=si,skills=si");
    assertThat(variants).containsExactly(new Variant(false), new Variant(true));
  }

  @Test
  void laVarianteAceptaLasOpcionesDelGeneradorSinTocarLasSkills() {
    String raw = "skills=no,rehearsal=1,targets=exact";

    assertThat(HarnessSettings.parseVariants(raw)).containsExactly(new Variant(false));
    var options = HarnessSettings.GeneratorOptions.parse(raw);
    assertThat(options.rehearsalRepetitions()).isEqualTo(1);
    assertThat(options.targetMode()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetMode.EXACT);
    assertThat(options.isDefault()).isFalse();
    assertThat(options.tag()).isEqualTo("#rehearsal1-EXACT");
    assertThat(options.label()).isEqualTo("rehearsal-repetitions=1, target-mode=EXACT");
  }

  @Test
  void sinOpcionesLaVarianteDejaLasDelGeneradorPorDefectoYLaClaveIgual() {
    var options = HarnessSettings.GeneratorOptions.parse("skills=no");

    assertThat(options).isEqualTo(HarnessSettings.GeneratorOptions.defaults());
    assertThat(options.rehearsalRepetitions()).isEqualTo(3);
    assertThat(options.targetMode()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetMode.LEVELS);
    assertThat(options.isDefault()).isTrue();
    assertThat(options.tag()).isEmpty();
    assertThat(HarnessSettings.GeneratorOptions.parse("all").isDefault()).isTrue();
  }

  @Test
  void lasOpcionesDelGeneradorSePuedenPasarPorPropiedadDelServicio() {
    System.setProperty(HarnessSettings.GeneratorOptions.REHEARSAL_PROPERTY, "2");
    System.setProperty(HarnessSettings.GeneratorOptions.MODE_PROPERTY, "LEVELS");
    try {
      var options = HarnessSettings.GeneratorOptions.fromSystemProperties("skills=no");
      assertThat(options.rehearsalRepetitions()).isEqualTo(2);
      assertThat(options.targetMode()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetMode.LEVELS);
      // Lo escrito en la variante manda sobre la propiedad.
      assertThat(HarnessSettings.GeneratorOptions.fromSystemProperties("skills=no,rehearsal=4,targets=exact"))
          .isEqualTo(new HarnessSettings.GeneratorOptions(4,
              ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetMode.EXACT));
    } finally {
      System.clearProperty(HarnessSettings.GeneratorOptions.REHEARSAL_PROPERTY);
      System.clearProperty(HarnessSettings.GeneratorOptions.MODE_PROPERTY);
    }
  }

  @Test
  void lasOpcionesDelGeneradorFueraDeRangoOContradictoriasFallan() {
    assertThatThrownBy(() -> HarnessSettings.GeneratorOptions.parse("skills=no,rehearsal=6"))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("entre 1 y 5");
    assertThatThrownBy(() -> HarnessSettings.GeneratorOptions.parse("skills=no,targets=raro"))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("EXACT o LEVELS");
    assertThatThrownBy(() -> HarnessSettings.GeneratorOptions.parse("skills=si,rehearsal=3;skills=no,rehearsal=2"))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("vale para toda la tanda");
  }

  @Test
  void noHayVarianteSinAnclas() {
    assertThatThrownBy(() -> HarnessSettings.parseVariants("anclas=no,skills=si"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("anclas son obligatorias");
  }

  @Test
  void laReferenciaSeGuardaEnElCheckpointYSusLlamadasCuentanEnElTope() throws IOException {
    Path file = dir.resolve("refs.json");
    HarnessCheckpoint first = HarnessCheckpoint.load(file);
    first.addReference(new HarnessCheckpoint.ReferenceRecord("k#s", 1, 7, 100,
        List.of(java.util.Map.of("a", 50)), "2026-11-16T00:00:00Z"));
    first.add(run("k", 1, "PASSED", null, 10));

    HarnessCheckpoint reopened = HarnessCheckpoint.load(file);

    assertThat(reopened.referencesFor("k#s")).hasSize(1);
    assertThat(reopened.referencesFor("otra")).isEmpty();
    assertThat(reopened.totalCalls()).isEqualTo(17);
    assertThat(reopened.countFor("k")).isEqualTo(1);
  }

  @Test
  void cargaElFormatoAnteriorDeSoloCorridas() throws IOException {
    Path file = dir.resolve("viejo.json");
    java.nio.file.Files.writeString(file, "[{\"key\":\"k\",\"index\":1,\"category\":\"PASSED\","
        + "\"calls\":4,\"tokens\":0,\"durationMs\":1,\"noise\":false}]");

    HarnessCheckpoint loaded = HarnessCheckpoint.load(file);

    assertThat(loaded.countFor("k")).isEqualTo(1);
    assertThat(loaded.references()).isEmpty();
  }

  @Test
  void variantMalFormadaFallaConMensajeClaro() {
    assertThatThrownBy(() -> HarnessSettings.parseVariants("skills=talvez"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("harness.variant");
  }

  private static RunRecord run(String key, int index, String category, String code, long calls) {
    return new RunRecord(key, index, category, code, 1, calls, 0, "stop", "", false, "2026-11-16T00:00:00Z", "set", "");
  }

  @Test
  void elCheckpointConLlamadasGastadasCortaAntesDelSetQueNoEntra() throws IOException {
    HarnessCheckpoint checkpoint = HarnessCheckpoint.load(dir.resolve("tope.json"));
    checkpoint.add(run("k", 1, "PASSED", null, 40));
    var budget = new HarnessBudget(5, 2, 1, 5);
    long max = budget.setReserve() + 30;

    assertThat(HarnessBudget.fits(0, budget.setReserve(), max)).isTrue();
    assertThat(HarnessBudget.fits(checkpoint.totalCalls(), budget.setReserve(), max)).isFalse();
  }

  @Test
  void conLasLlamadasDeUnSetYaGeneradoSoloReservaLaCalibracion() throws IOException {
    HarnessCheckpoint checkpoint = HarnessCheckpoint.load(dir.resolve("tope2.json"));
    checkpoint.add(run("k", 1, "PASSED", null, 40));
    var budget = new HarnessBudget(5, 2, 1, 5);
    long max = checkpoint.totalCalls() + budget.calibrationReserve();

    assertThat(HarnessBudget.fits(checkpoint.totalCalls(), budget.calibrationReserve(), max)).isTrue();
    assertThat(HarnessBudget.fits(checkpoint.totalCalls() + 1, budget.calibrationReserve(), max)).isFalse();
  }
}
