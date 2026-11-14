package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class HelpManualPackageReaderTest {

  private static final long MAX = 1_000_000L;

  private static final byte[] MARKDOWN = "MANUAL DE AYUDA PARA ESTUDIANTES\n".getBytes(StandardCharsets.UTF_8);

  private final HelpManualPackageReader reader = new HelpManualPackageReader(new HelpManualLimits(MAX));

  @Test
  void readsManualAndImages() {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    entries.put("manual.md", MARKDOWN);
    entries.put("img/001.webp", HelpMarkdownFixture.webp(1, 1));
    entries.put("img/a_b-2.png", HelpMarkdownFixture.png(2, 2));

    HelpManualPackage pkg = reader.read(HelpMarkdownFixture.zip(entries));

    assertThat(pkg.markdown()).isEqualTo("MANUAL DE AYUDA PARA ESTUDIANTES\n");
    assertThat(pkg.images()).containsOnlyKeys("img/001.webp", "img/a_b-2.png");
  }

  @Test
  void skipsDirectoryEntriesAndStripsTheBom() throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(out)) {
      zip.putNextEntry(new ZipEntry("img/"));
      zip.closeEntry();
      zip.putNextEntry(new ZipEntry("manual.md"));
      zip.write("﻿Hola".getBytes(StandardCharsets.UTF_8));
      zip.closeEntry();
    }

    HelpManualPackage pkg = reader.read(out.toByteArray(), MAX);

    assertThat(pkg.markdown()).isEqualTo("Hola");
    assertThat(pkg.images()).isEmpty();
  }

  @Test
  void rejectsAnEmptyUpload() {
    assertThatThrownBy(() -> reader.read(new byte[0])).isInstanceOf(HelpPdfValidationException.class);
    assertThatThrownBy(() -> reader.read(null)).isInstanceOf(HelpPdfValidationException.class);
  }

  @Test
  void rejectsAFileOverTheLimitWith413() {
    byte[] zip = HelpMarkdownFixture.zipOfMarkdown("x".repeat(500));

    assertThatThrownBy(() -> reader.read(zip, 100)).isInstanceOf(HelpPdfTooLargeException.class);
  }

  @Test
  void rejectsDecompressedContentOverTheLimit() {
    byte[] bomb = HelpMarkdownFixture.zipOf("manual.md", new byte[2_000_000]);

    assertThat(bomb.length).isLessThan((int) MAX);
    assertThatThrownBy(() -> reader.read(bomb)).isInstanceOf(HelpPdfValidationException.class)
        .isNotInstanceOf(HelpPdfTooLargeException.class).hasMessageContaining("descomprimido");
  }

  @Test
  void countsDataHiddenInADirectoryEntryAgainstTheLimit() throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(out)) {
      zip.putNextEntry(new ZipEntry("img/"));
      zip.write(new byte[2_000_000]);
      zip.closeEntry();
      zip.putNextEntry(new ZipEntry("manual.md"));
      zip.write(MARKDOWN);
      zip.closeEntry();
    }
    byte[] bomb = out.toByteArray();

    assertThat(bomb.length).isLessThan((int) MAX);
    assertThatThrownBy(() -> reader.read(bomb)).isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("descomprimido");
  }

  @Test
  void rejectsMoreThanAThousandEntries() {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    entries.put("manual.md", MARKDOWN);
    for (int i = 0; i < HelpManualPackageReader.MAX_ENTRIES; i++) {
      entries.put("img/" + i + ".png", new byte[0]);
    }

    assertThatThrownBy(() -> reader.read(HelpMarkdownFixture.zip(entries)))
        .isInstanceOf(HelpPdfValidationException.class).hasMessageContaining("1000");
  }

  @Test
  void rejectsSomethingThatIsNotAZip() {
    assertThatThrownBy(() -> reader.read("%PDF-1.7 no soy un zip".getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(HelpPdfValidationException.class).hasMessageContaining("ZIP");
  }

  @Test
  void rejectsATruncatedZip() {
    byte[] noise = new byte[5000];
    new java.util.Random(7).nextBytes(noise);
    byte[] zip = HelpMarkdownFixture.zipOf("manual.md", noise);
    byte[] truncated = java.util.Arrays.copyOf(zip, zip.length / 2);

    assertThatThrownBy(() -> reader.read(truncated)).isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("ZIP");
  }

  @Test
  void rejectsUnsafeEntryNames() {
    for (String name : new String[] {"../x.md", "img/../../x.png", "/manual.md", "img\\001.png", "C:manual.md"}) {
      byte[] zip = HelpMarkdownFixture.zipOf(name, MARKDOWN);

      assertThatThrownBy(() -> reader.read(zip)).as(name).isInstanceOf(HelpPdfValidationException.class)
          .hasMessageContaining("nombre no permitido");
    }
  }

  @Test
  void rejectsAZipWithoutManualMd() {
    byte[] zip = HelpMarkdownFixture.zipOf("img/001.webp", HelpMarkdownFixture.webp(1, 1));

    assertThatThrownBy(() -> reader.read(zip)).isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("manual.md");
  }

  @Test
  void rejectsManualMdThatIsNotUtf8() {
    byte[] zip = HelpMarkdownFixture.zipOf("manual.md", new byte[] {'a', (byte) 0xC3, 0x28, (byte) 0xFF});

    assertThatThrownBy(() -> reader.read(zip)).isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("UTF-8");
  }

  @Test
  void rejectsTheUnconvertedDocsExport() {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    entries.put("manual.md", MARKDOWN);
    entries.put("ManualTESTAlumno.html", "<html></html>".getBytes(StandardCharsets.UTF_8));

    assertThatThrownBy(() -> reader.read(HelpMarkdownFixture.zip(entries)))
        .isInstanceOf(HelpPdfValidationException.class).hasMessageContaining("ManualTESTAlumno.html")
        .hasMessageContaining("sin convertir");
  }

  @Test
  void rejectsEntriesThatAreNeitherTheManualNorAnImage() {
    for (String name : new String[] {"notas.txt", "img/foto.gif", "img/001.webp.exe", "docs/manual.md", "img/sub/001.png",
        "img/" + "a".repeat(41) + ".png", "MANUAL.MD"}) {
      Map<String, byte[]> entries = new LinkedHashMap<>();
      entries.put("manual.md", MARKDOWN);
      entries.put(name, new byte[] {1});

      assertThatThrownBy(() -> reader.read(HelpMarkdownFixture.zip(entries))).as(name)
          .isInstanceOf(HelpPdfValidationException.class).hasMessageContaining(name);
    }
  }

  @Test
  void usesTheConfiguredLimitByDefault() {
    HelpManualPackageReader small = new HelpManualPackageReader(new HelpManualLimits(50));

    assertThatThrownBy(() -> small.read(HelpMarkdownFixture.zipOfMarkdown("hola")))
        .isInstanceOf(HelpPdfTooLargeException.class);
  }
}
