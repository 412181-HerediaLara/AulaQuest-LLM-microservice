package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotSkillCatalog;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El paquete del ensayo se arma como la entrega, sin guardar nada. */
class CopilotRehearsalSetupTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-19T12:00:00Z");
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final CopilotSkillCatalog catalog = mock(CopilotSkillCatalog.class);
  private final SkillVersionPort versions = mock(SkillVersionPort.class);
  private final CourseEvaluatorRulesPort rules = mock(CourseEvaluatorRulesPort.class);
  private final CopilotRehearsalSetup setup = new CopilotRehearsalSetup(catalog, versions,
      new SkillMarkdownSanitizer(SkillMarkdownSanitizer.defaultPolicy(4096)), rules);

  @Test
  void elCatalogoUsaLaUltimaVersionAvailableYLasEnLineaVanSanitizadas() {
    var older = version(1, "# v1", SkillState.AVAILABLE);
    var newest = version(2, "# v2", SkillState.AVAILABLE);
    var draft = version(3, "# borrador", SkillState.UNDER_REVIEW);
    when(versions.findVersions("tutoria")).thenReturn(List.of(older, newest, draft));
    when(versions.findVersionWithMetadata(newest.skillVersionId())).thenReturn(Optional.of(
        new SkillVersionPort.SkillVersionWithMetadata(newest, "Tutoría", null, null, null)));
    var rule = new FrozenRule(UUID.randomUUID(), "claridad", "Premiar la precisión");
    when(rules.currentRulesFor(COURSE)).thenReturn(List.of(rule));
    ObjectNode bundle = MAPPER.createObjectNode();
    var skills = bundle.putArray("skills");
    skills.addObject().put("key", "tutoria");
    skills.addObject().put("name", "Propia").put("markdown", "# Propia\nNo des la solución.");

    var extras = setup.of(session(bundle, null, SkillsDecision.USE));

    assertThat(extras.skills()).hasSize(2);
    assertThat(extras.skills().get(0).versionNumber()).isEqualTo(2);
    assertThat(extras.skills().get(0).displayName()).isEqualTo("Tutoría");
    assertThat(extras.skills().get(0).contentMarkdown()).isEqualTo("# v2");
    assertThat(extras.skills().get(1).displayName()).isEqualTo("Propia");
    assertThat(extras.skills().get(1).versionId()).isNull();
    assertThat(extras.rules()).containsExactly(rule);
  }

  @Test
  void skipYInheritEnCursoNoLlevanSkills() {
    ObjectNode bundle = MAPPER.createObjectNode();
    bundle.putArray("skills").addObject().put("key", "tutoria");

    assertThat(setup.of(session(bundle, null, SkillsDecision.SKIP)).skills()).isEmpty();
    assertThat(setup.of(session(bundle, null, SkillsDecision.INHERIT)).skills()).isEmpty();
  }

  @Test
  void inheritEnDesafioLlevaLasSkillsQueRigen() {
    when(catalog.governing(COURSE, CHALLENGE)).thenReturn(List.of(
        new EvaluatorSkillDirective("rigente", "Rigente", "# Rige")));

    var extras = setup.of(session(MAPPER.createObjectNode(), CHALLENGE, SkillsDecision.INHERIT));

    assertThat(extras.challengeId()).isEqualTo(CHALLENGE);
    assertThat(extras.skills()).extracting(skill -> skill.skillKey()).containsExactly("rigente");
    assertThat(extras.skills().get(0).contentMarkdown()).isEqualTo("# Rige");
  }

  @Test
  void unaSkillDeCatalogoSinVersionPublicadaNoSePuedeEnsayar() {
    when(versions.findVersions("nueva")).thenReturn(List.of(version(1, "# x", SkillState.UNDER_REVIEW)));
    ObjectNode bundle = MAPPER.createObjectNode();
    bundle.putArray("skills").addObject().put("key", "nueva");

    assertThatThrownBy(() -> setup.of(session(bundle, null, SkillsDecision.USE)))
        .isInstanceOf(CopilotRehearsalSetup.SetupException.class);
  }

  private static SkillVersion version(int number, String markdown, SkillState state) {
    return new SkillVersion(UUID.randomUUID(), UUID.randomUUID(), number, markdown, "hash-" + number, state,
        UUID.randomUUID(), NOW, NOW, null);
  }

  private static CopilotSession session(ObjectNode bundle, UUID challenge, SkillsDecision decision) {
    var meta = new CopilotDraftMeta(List.of(), decision, false, false, List.of());
    return new CopilotSession(UUID.randomUUID(), TestOrganization.ID, COURSE, challenge, UUID.randomUUID(),
        CopilotStage.REHEARSAL, bundle, CopilotDraftJson.toJson(meta, null, List.of()), 1, 1, NOW, NOW,
        NOW.plusSeconds(60));
  }
}
