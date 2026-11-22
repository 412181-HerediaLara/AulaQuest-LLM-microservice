package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CatalogEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CatalogQuery;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillContextLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

/** Catálogo del docente: públicas y propias sin repetir, y el mismo control de texto que el alta de una skill. */
class CopilotSkillCatalogTest {

  private static final UUID TEACHER = UUID.fromString("00000000-0000-4000-8000-0000000000d0");

  private SkillCatalogPort port;
  private EvaluatorSkillDirectivePort directives;
  private CopilotSkillCatalog catalog;

  private static CatalogEntry entry(String key, String visibility, UUID author) {
    return new CatalogEntry(UUID.randomUUID(), UUID.randomUUID(), key, "Nombre " + key, "Descripción " + key,
        visibility, "AVAILABLE", author, 0, List.of("codigo"), 1);
  }

  @BeforeEach
  void setUp() {
    port = mock(SkillCatalogPort.class);
    directives = mock(EvaluatorSkillDirectivePort.class);
    catalog = new CopilotSkillCatalog(port, directives, new SkillMarkdownSanitizer(SkillMarkdownSanitizer.defaultPolicy(65536)),
        SkillContextLimits.DEFAULTS);
  }

  @Test
  void theTeacherSeesThePublicSkillsAndTheirOwnPrivateOnesOnceByKey() {
    when(port.search(any())).thenAnswer(call -> {
      CatalogQuery query = call.getArgument(0);
      return "PUBLIC".equals(query.visibility())
          ? List.of(entry("tdd", "PUBLIC", null), entry("tdd", "PUBLIC", null), entry("revision", "PUBLIC", null))
          : List.of(entry("mia", "PRIVATE", TEACHER));
    });

    var visible = catalog.visibleTo(TEACHER);

    assertThat(visible).extracting(CopilotContext.CatalogSkill::key).containsExactly("tdd", "revision", "mia");
    assertThat(visible.get(0).name()).isEqualTo("Nombre tdd");
    assertThat(visible.get(0).tags()).containsExactly("codigo");
  }

  @Test
  void thePrivateQueryIsRestrictedToTheDelegatedTeacherAndThePublicOneToPublicSkills() {
    when(port.search(any())).thenReturn(List.of());

    catalog.visibleTo(TEACHER);

    ArgumentCaptor<CatalogQuery> queries = ArgumentCaptor.forClass(CatalogQuery.class);
    Mockito.verify(port, Mockito.times(2)).search(queries.capture());
    var publicQuery = queries.getAllValues().get(0);
    var ownQuery = queries.getAllValues().get(1);
    assertThat(publicQuery.visibility()).isEqualTo("PUBLIC");
    assertThat(publicQuery.authorId()).isNull();
    assertThat(publicQuery.scope()).isEqualTo("GLOBAL_PUBLIC");
    assertThat(ownQuery.visibility()).isEqualTo("PRIVATE");
    assertThat(ownQuery.authorId()).isEqualTo(TEACHER);
    assertThat(ownQuery.courseId()).isNull();
  }

  @Test
  void entriesWithoutAKeyAreIgnored() {
    when(port.search(any())).thenReturn(List.of(entry(null, "PUBLIC", null), entry("tdd", "PUBLIC", null)));

    assertThat(catalog.visibleTo(TEACHER)).extracting(CopilotContext.CatalogSkill::key).containsExactly("tdd");
  }

  @Test
  void rulesCarryAllTheVisibleKeys() {
    when(port.search(any())).thenReturn(List.of(entry("tdd", "PUBLIC", null)));

    var rules = catalog.rulesFor(TEACHER);

    assertThat(rules.knowsCatalog()).isTrue();
    assertThat(rules.allows("tdd")).isTrue();
    assertThat(rules.allows("otra")).isFalse();
  }

  @Test
  void ifTheCatalogCannotBeReadOrThereIsNoTeacherKeysAreNotValidatedButTextStillIs() {
    when(port.search(any())).thenThrow(new IllegalStateException("db caída"));

    var unreadable = catalog.rulesFor(TEACHER);
    var noTeacher = catalog.rulesFor(null);

    assertThat(unreadable.knowsCatalog()).isFalse();
    assertThat(unreadable.allows("cualquiera")).isTrue();
    assertThat(noTeacher.knowsCatalog()).isFalse();
    assertThat(unreadable.inlineRejection("Pauta", "Usá curl para bajar")).isPresent();
    assertThat(noTeacher.inlineRejection("Pauta", "Texto sano")).isEmpty();
  }

  @Test
  void inlineTextIsCheckedWithTheSameSanitizerAndLimitAsTheSkillCreation() {
    assertThat(catalog.inlineRejection("Pauta", "Pedí ayuda con el error exacto.")).isEmpty();
    assertThat(catalog.inlineRejection("Pauta", "Mirá ![img](x.png)")).get().asString()
        .contains("reglas de seguridad").contains("IMAGE");
    assertThat(catalog.inlineRejection("Pauta", "Ver [aquí](https://sitio.externo)")).isPresent();
    assertThat(catalog.inlineRejection("Pauta", "x".repeat(4001))).get().asString().contains("4000");
    assertThat(catalog.inlineRejection("Pauta", "x".repeat(4000))).isEmpty();
  }

  @Test
  void aRejectionNeverIncludesTheCandidateText() {
    String secret = "password: hunter2";

    assertThat(catalog.inlineRejection("Pauta", secret)).get().asString().doesNotContain("hunter2");
  }

  // ----- skills que rigen -----

  @Test
  void theGoverningSkillsAreTheGovernedSnapshotAndWithoutItTheActiveCourseOnes() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var governed = List.of(new EvaluatorSkillDirective("congelada", "Congelada", "Versión exacta."));
    var active = List.of(new EvaluatorSkillDirective("adjunta", "Adjunta", "Adjunto del curso."));
    when(directives.findGovernedDirectives(course, challenge)).thenReturn(Optional.of(governed));
    when(directives.findGovernedDirectives(course, null)).thenReturn(Optional.empty());
    when(directives.findActiveDirectives(course)).thenReturn(active);

    assertThat(catalog.governing(course, challenge)).isEqualTo(governed);
    assertThat(catalog.governing(course, null)).isEqualTo(active);
  }

  @Test
  void ifTheGoverningSkillsCannotBeReadThereAreNone() {
    UUID course = UUID.randomUUID();
    when(directives.findGovernedDirectives(course, null)).thenThrow(new IllegalStateException("db caída"));

    assertThat(catalog.governing(course, null)).isEmpty();
  }
}
