package ar.edu.utn.frc.tup.piv.llm.domain.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HelpDomainTest {

  private static final HelpSectionRef SECTION =
      new HelpSectionRef(12, "Monitoreo", "12.2", "Configurar umbrales", HelpBlockType.PROCEDIMIENTO);

  @Test
  void helpAudienceFromNameParsesValidNamesCaseInsensitively() {
    assertThat(HelpAudience.fromName("student")).isEqualTo(HelpAudience.STUDENT);
    assertThat(HelpAudience.fromName("PROFESSOR")).isEqualTo(HelpAudience.PROFESSOR);
    assertThat(HelpAudience.fromName("Gestor")).isEqualTo(HelpAudience.GESTOR);
    assertThat(HelpAudience.fromName("admin ")).isEqualTo(HelpAudience.ADMIN);
  }

  @Test
  void helpAudienceFromNameRejectsInvalidOrBlank() {
    assertThatThrownBy(() -> HelpAudience.fromName(null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> HelpAudience.fromName("   "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> HelpAudience.fromName("INVALID"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void helpAudienceTryParseHandlesValidAndInvalid() {
    assertThat(HelpAudience.tryParse("student")).contains(HelpAudience.STUDENT);
    assertThat(HelpAudience.tryParse("invalid")).isEmpty();
    assertThat(HelpAudience.tryParse(null)).isEmpty();
    assertThat(HelpAudience.tryParse("")).isEmpty();
  }

  @Test
  void helpScopeFromNameHandlesValidAndInvalid() {
    assertThat(HelpScope.fromName("platform")).isEqualTo(HelpScope.PLATFORM);
    assertThat(HelpScope.fromName("organization")).isEqualTo(HelpScope.ORGANIZATION);
    assertThatThrownBy(() -> HelpScope.fromName(null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> HelpScope.fromName(""))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void helpManualStatusFromNameHandlesValidAndInvalid() {
    assertThat(HelpManualStatus.fromName("active")).isEqualTo(HelpManualStatus.ACTIVE);
    assertThat(HelpManualStatus.fromName("indexing")).isEqualTo(HelpManualStatus.INDEXING);
    assertThat(HelpManualStatus.fromName("retired")).isEqualTo(HelpManualStatus.RETIRED);
    assertThat(HelpManualStatus.fromName("failed")).isEqualTo(HelpManualStatus.FAILED);
    assertThatThrownBy(() -> HelpManualStatus.fromName(null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void helpManualValidatesPlatformScopeInvariants() {
    UUID orgId = UUID.randomUUID();
    UUID userId = UUID.randomUUID();

    // Plataforma con organizationId debe fallar
    assertThatThrownBy(() -> new HelpManual(
        UUID.randomUUID(), HelpScope.PLATFORM, orgId, HelpAudience.STUDENT, 1,
        HelpManualStatus.INDEXING, "manual.pdf", 100, 1, 0, new byte[] {1, 2}, null, userId, Instant.now(), null, HelpSourceFormat.PDF, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("organizationId");

    // Organización sin organizationId debe fallar
    assertThatThrownBy(() -> new HelpManual(
        UUID.randomUUID(), HelpScope.ORGANIZATION, null, HelpAudience.STUDENT, 1,
        HelpManualStatus.INDEXING, "manual.pdf", 100, 1, 0, new byte[] {1, 2}, null, userId, Instant.now(), null, HelpSourceFormat.PDF, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("organizationId");

    // Version < 1 debe fallar
    assertThatThrownBy(() -> new HelpManual(
        UUID.randomUUID(), HelpScope.PLATFORM, null, HelpAudience.STUDENT, 0,
        HelpManualStatus.INDEXING, "manual.pdf", 100, 1, 0, new byte[] {1, 2}, null, userId, Instant.now(), null, HelpSourceFormat.PDF, null))
        .isInstanceOf(IllegalArgumentException.class);

    // fileSizeBytes < 0 debe fallar
    assertThatThrownBy(() -> new HelpManual(
        UUID.randomUUID(), HelpScope.PLATFORM, null, HelpAudience.STUDENT, 1,
        HelpManualStatus.INDEXING, "manual.pdf", -1, 1, 0, new byte[] {1, 2}, null, userId, Instant.now(), null, HelpSourceFormat.PDF, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void helpManualWithStatusCreatesUpdatedCopy() {
    UUID id = UUID.randomUUID();
    UUID userId = UUID.randomUUID();
    Instant now = Instant.now();
    var manual = new HelpManual(
        id, HelpScope.PLATFORM, null, HelpAudience.STUDENT, 1,
        HelpManualStatus.INDEXING, "manual.pdf", 100, 5, 10, new byte[] {1}, null, userId, now, null, HelpSourceFormat.PDF, null);

    Instant activatedAt = now.plusSeconds(5);
    var active = manual.withStatus(HelpManualStatus.ACTIVE, null, activatedAt);
    assertThat(active.status()).isEqualTo(HelpManualStatus.ACTIVE);
    assertThat(active.activatedAt()).isEqualTo(activatedAt);
    assertThat(active.id()).isEqualTo(id);
    assertThat(active.pageCount()).isEqualTo(5);
    assertThat(active.chunkCount()).isEqualTo(10);
  }

  @Test
  void helpManualChunkValidatesInvariantsAndSupportsWithEmbedding() {
    UUID manualId = UUID.randomUUID();
    UUID chunkId = UUID.randomUUID();

    assertThatThrownBy(() -> new HelpManualChunk(chunkId, manualId, -1, 0, "content", SECTION, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new HelpManualChunk(chunkId, manualId, 0, 0, "content", SECTION, null).pageNumber()).isZero();
    assertThatThrownBy(() -> new HelpManualChunk(chunkId, manualId, 1, -1, "content", SECTION, null))
        .isInstanceOf(IllegalArgumentException.class);

    var chunk = new HelpManualChunk(chunkId, manualId, 1, 0, "Texto explicativo", SECTION, null);
    assertThat(chunk.embedding()).isNull();

    float[] vector = new float[] {0.1f, 0.2f};
    var embedded = chunk.withEmbedding(vector);
    assertThat(embedded.embedding()).isEqualTo(vector);
    assertThat(embedded.content()).isEqualTo("Texto explicativo");
  }

  @Test
  void helpChatSessionValidatesInvariantsAndTouch() {
    UUID orgId = UUID.randomUUID();
    UUID userId = UUID.randomUUID();
    UUID sessionId = UUID.randomUUID();
    Instant now = Instant.now();
    Instant expiresAt = now.plus(30, ChronoUnit.MINUTES);

    assertThatThrownBy(() -> new HelpChatSession(sessionId, null, userId, HelpAudience.STUDENT, now, now, expiresAt, null, null, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new HelpChatSession(sessionId, orgId, null, HelpAudience.STUDENT, now, now, expiresAt, null, null, null))
        .isInstanceOf(NullPointerException.class);

    var session = new HelpChatSession(sessionId, orgId, userId, HelpAudience.STUDENT, now, now, expiresAt, null, null, null);
    assertThat(session.isExpired(now.plus(10, ChronoUnit.MINUTES))).isFalse();
    assertThat(session.isExpired(now.plus(35, ChronoUnit.MINUTES))).isTrue();

    Instant newActivity = now.plusSeconds(60);
    Instant newExpiry = newActivity.plus(30, ChronoUnit.MINUTES);
    var touched = session.touch(newActivity, newExpiry);
    assertThat(touched.lastActivityAt()).isEqualTo(newActivity);
    assertThat(touched.expiresAt()).isEqualTo(newExpiry);
  }

  @Test
  void helpChatMessageValidatesRoleAndFactories() {
    UUID sessionId = UUID.randomUUID();

    assertThatThrownBy(() -> new HelpChatMessage(UUID.randomUUID(), sessionId, "invalid_role", "hola", Instant.now()))
        .isInstanceOf(IllegalArgumentException.class);

    var userMsg = HelpChatMessage.user(sessionId, "¿Cómo creo un curso?");
    assertThat(userMsg.role()).isEqualTo("user");
    assertThat(userMsg.content()).isEqualTo("¿Cómo creo un curso?");
    assertThat(userMsg.sessionId()).isEqualTo(sessionId);

    var assistantMsg = HelpChatMessage.assistant(sessionId, "Para crear un curso...");
    assertThat(assistantMsg.role()).isEqualTo("assistant");
    assertThat(assistantMsg.content()).isEqualTo("Para crear un curso...");
  }

  @Test
  void domainExceptionsConstructors() {
    UUID id = UUID.randomUUID();
    var e1 = new HelpManualNotFoundException(id);
    assertThat(e1.getMessage()).contains(id.toString());
    var e1b = new HelpManualNotFoundException("custom");
    assertThat(e1b.getMessage()).isEqualTo("custom");

    var e2 = new HelpChatSessionNotFoundException(id);
    assertThat(e2.getMessage()).contains(id.toString());
    var e2b = new HelpChatSessionNotFoundException("custom");
    assertThat(e2b.getMessage()).isEqualTo("custom");

    var e3 = new HelpPdfValidationException("pdf invalido");
    assertThat(e3.getMessage()).isEqualTo("pdf invalido");

    var e4 = new HelpPdfExtractionException("sin texto");
    assertThat(e4.getMessage()).isEqualTo("sin texto");
    var e4b = new HelpPdfExtractionException("sin texto", new RuntimeException());
    assertThat(e4b.getCause()).isNotNull();

    var e5 = new HelpAudienceForbiddenException("sin permiso");
    assertThat(e5.getMessage()).isEqualTo("sin permiso");
  }
}
