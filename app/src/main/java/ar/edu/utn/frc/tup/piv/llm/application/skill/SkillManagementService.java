package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillAttachment;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillStateMachine;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Application orchestration for immutable, sanitized skill versions. */
@Service
public class SkillManagementService implements SkillManagementUseCase {
  /** Default visibility for compatibility projections. */
  private static final String DEFAULT_VISIBILITY = "PUBLIC";
  /** Largo máximo de la clave, con margen bajo el VARCHAR(64) para el sufijo. */
  private static final int MAX_KEY_LENGTH = 56;
  /** Último sufijo numérico probado al derivar una clave libre. */
  private static final int MAX_KEY_SUFFIX = 99;
  /** Clave usada cuando el nombre no aporta caracteres alfanuméricos. */
  private static final String FALLBACK_KEY = "skill";
  /** Largo del sufijo aleatorio de una clave tomada por otra organización. */
  private static final int HIDDEN_SUFFIX_LENGTH = 6;
  /** Mensaje de conflicto por clave repetida. */
  private static final String KEY_EXISTS = "La clave de skill ya existe";
  /** Immutable version persistence. */
  private final SkillVersionPort skillVersions;
  /** Declarative Markdown policy. */
  private final SkillMarkdownSanitizer sanitizer;
  /** Topes de contexto por skill y por sección completa. */
  private final SkillContextLimits limits;
  /** Skills activas por curso, para medir la sección al adjuntar; null omite
   * esa medición (solo en construcción sin Spring). */
  private final EvaluatorSkillDirectivePort directives;

  /** Construye con los topes por defecto y sin medir adjuntos por curso.
   * @param versionsParam version persistence port
   * @param sanitizerParam policy-bound Markdown sanitizer */
  public SkillManagementService(SkillVersionPort versionsParam,
      SkillMarkdownSanitizer sanitizerParam) {
    this(versionsParam, sanitizerParam, SkillContextLimits.DEFAULTS, null);
  }

  /** @param versionsParam version persistence port
   * @param sanitizerParam policy-bound Markdown sanitizer
   * @param limitsParam topes de contexto de las skills
   * @param directivesParam skills activas por curso, para medir la sección */
  @Autowired
  public SkillManagementService(SkillVersionPort versionsParam,
      SkillMarkdownSanitizer sanitizerParam, SkillContextLimits limitsParam,
      EvaluatorSkillDirectivePort directivesParam) {
    this.skillVersions = versionsParam;
    this.sanitizer = sanitizerParam;
    this.limits = Objects.requireNonNull(limitsParam, "limitsParam");
    this.directives = directivesParam;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public Result create(CreateCommand command) {
    requireCommand(command);
    limits.requireSkillFits(command.name(), command.contentMarkdown());
    String key = availableKey(command);
    var content = sanitizer.sanitize(command.contentMarkdown());
    UUID artifactId = UUID.randomUUID();
    SkillArtifact artifact = new SkillArtifact(artifactId, key, "MARKDOWN", Instant.now());
    SkillArtifact savedArtifact = skillVersions.saveArtifact(artifact);
    skillVersions.updateMetadata(key, new SkillVersionPort.SkillMetadata(
        command.name(), command.description(), command.visibility()));
    SkillVersion version = new SkillVersion(
        UUID.randomUUID(), savedArtifact.artifactId(), 1, content.markdown(), content.contentHash(),
        SkillState.AVAILABLE, command.actorId(), Instant.now(), Instant.now(), null);
    SkillVersion saved = skillVersions.saveVersion(version);
    return result(saved, key, command.name(), command.description(), command.courseId());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public Result createVersion(CreateVersionCommand command) {
    if (command == null || blank(command.skillKey()) || blank(command.contentMarkdown())) {
      throw new SkillRequestInvalidException("Los datos de versión son obligatorios");
    }
    SkillArtifact artifact = skillVersions.findArtifact(command.skillKey().trim())
        .orElseThrow(() -> new SkillNotFoundException("SKILL_NOT_FOUND"));
    String key = artifact.skillKey();
    skillVersions.lockVersionFamily(key);
    int expected = skillVersions.findLatestVersion(key).map(SkillVersion::versionNumber)
        .orElse(command.versionNumber() == null ? 0 : command.versionNumber() - 1);
    int number = command.versionNumber() == null ? expected + 1 : command.versionNumber();
    if (number <= expected) {
      throw new SkillVersionConflictException("La versión solicitada ya existe");
    }
    SkillVersionPort.SkillMetadata metadata = skillVersions.findMetadata(key)
        .orElse(new SkillVersionPort.SkillMetadata(key, "", DEFAULT_VISIBILITY));
    limits.requireSkillFits(valueOr(metadata.name(), key), command.contentMarkdown());
    var content = sanitizer.sanitize(command.contentMarkdown());
    SkillVersion version = new SkillVersion(
        UUID.randomUUID(), artifact.artifactId(), number, content.markdown(), content.contentHash(),
        SkillState.AVAILABLE, command.actorId(), Instant.now(), Instant.now(), null);
    SkillVersion saved = skillVersions.saveVersion(version);
    String name = metadata.name();
    String description = metadata.description();
    boolean recalibration = skillVersions.hasCalibratedAttachment(artifact.artifactId());
    return result(saved, key, name, description, command.courseId())
        .withRecalibrationRequired(recalibration);
  }

  /** {@inheritDoc} */
  @Override
  public Result updateMetadata(UpdateMetadataCommand command) {
    if (command == null || blank(command.skillKey())) {
      throw new SkillRequestInvalidException("La clave de skill es obligatoria");
    }
    ResultState current = latest(command.skillKey())
        .orElseThrow(() -> new SkillNotFoundException("SKILL_NOT_FOUND"));
    if (command.ifMatch() != null && !command.ifMatch().isBlank()
        && !command.ifMatch().equals(Integer.toString(current.result().version()))) {
      throw new SkillVersionConflictException("La versión de metadata está desactualizada");
    }
    String name = valueOr(command.name(), current.name());
    String description = valueOr(command.description(), current.description());
    String visibility = command.visibility() == null ? DEFAULT_VISIBILITY : command.visibility();
    skillVersions.updateMetadata(command.skillKey().trim(),
        new SkillVersionPort.SkillMetadata(name, description, visibility));
    return result(toVersion(current.result()), current.result().skillKey(),
        name, description,
        current.result().courseId());
  }

  /** {@inheritDoc} */
  @Override
  public Result transition(TransitionCommand command) {
    if (command == null || command.skillVersionId() == null || command.target() == null) {
      throw new SkillRequestInvalidException("La transición es obligatoria");
    }
    ResultState current = findState(command.skillVersionId());
    SkillState next = SkillStateMachine.transition(current.result().state(), command.target());
    SkillVersion transitioned = skillVersions.transition(new SkillVersionPort.TransitionData(
        command.skillVersionId(), next, command.actorId(), command.reason(), command.requestId(),
        command.traceparent()))
        .orElse(null);
    if (transitioned != null) {
      current = new ResultState(result(transitioned, current.result().skillKey(), current.name(),
          current.description(), current.result().courseId()), current.name(), current.description());
    }
    return new Result(current.result().skillVersionId(), current.result().artifactId(),
        current.result().skillKey(), current.name(), current.description(), current.result().version(),
        current.result().contentMarkdown(), current.result().contentHash(), next, current.result().courseId(),
        false);
  }

  /** {@inheritDoc} */
  @Override
  public Result content(UUID skillVersionId) {
    if (skillVersionId == null) {
      throw new SkillNotFoundException("SKILL_VERSION_NOT_FOUND");
    }
    return findState(skillVersionId).result();
  }

  /** {@inheritDoc} */
  @Override
  public List<Result> attach(AttachmentCommand command) {
    if (command == null || command.courseId() == null || command.skillVersionIds() == null
        || command.skillVersionIds().isEmpty()) {
      throw new SkillRequestInvalidException("El curso y las versiones son obligatorios");
    }
    List<SkillAttachment> saved = new ArrayList<>();
    List<SkillPromptSection.Entry> incoming = new ArrayList<>();
    for (int index = 0; index < command.skillVersionIds().size(); index++) {
      ResultState current = findState(command.skillVersionIds().get(index));
      if (!SkillStateMachine.canAttach(current.result().state())) {
        throw new SkillSemanticValidationException("La versión no está disponible para asociar");
      }
      incoming.add(new SkillPromptSection.Entry(current.name(), current.result().contentMarkdown()));
      saved.add(new SkillAttachment(UUID.randomUUID(), command.courseId(), command.challengeId(),
          current.result().skillVersionId(), true, index, Instant.now(), null));
    }
    requireCourseSectionFits(command, incoming);
    saved.forEach(skillVersions::saveAttachment);
    return saved.stream().map(item -> content(item.skillVersionId())).toList();
  }

  /** Returns all versions known to this application instance for a family.
   * @param skillKey compatibility key
   * @return versions in ascending order
   */
  @Override
  public List<Result> versions(String skillKey) {
    return skillVersions.findVersions(skillKey).stream()
        .map(version -> {
          var metadata = skillVersions.findMetadata(skillKey).orElse(
              new SkillVersionPort.SkillMetadata(skillKey, "", DEFAULT_VISIBILITY));
          return result(version, skillKey, metadata.name(), metadata.description(), null);
        })
        .sorted(Comparator.comparingInt(Result::version))
        .toList();
  }

  /** {@inheritDoc} */
  @Override
  public void favorite(FavoriteCommand command) {
    requireFavorite(command);
    Result current = content(command.skillVersionId());
    if (!SkillStateMachine.canUse(current.state())) {
      throw new SkillVersionConflictException("La versión no puede marcarse como favorita");
    }
    if (command.requestId() == null && command.traceparent() == null) {
      skillVersions.addFavorite(command.userId(), command.skillVersionId(), false);
    } else {
      skillVersions.addFavorite(command.userId(), command.skillVersionId(), false,
          command.requestId(), command.traceparent());
    }
  }

  /** {@inheritDoc} */
  @Override
  public void unfavorite(FavoriteCommand command) {
    requireFavorite(command);
    content(command.skillVersionId());
    skillVersions.removeFavorite(command.userId(), command.skillVersionId());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void migrateFavorite(FavoriteMigrationCommand command) {
    if (command == null || blank(command.skillKey()) || command.userId() == null
        || command.fromSkillVersionId() == null || command.toSkillVersionId() == null) {
      throw new SkillRequestInvalidException("Los datos de migración son obligatorios");
    }
    Result from = content(command.fromSkillVersionId());
    Result to = content(command.toSkillVersionId());
    if (!from.skillKey().equals(command.skillKey()) || !to.skillKey().equals(command.skillKey())
        || !SkillStateMachine.canUse(to.state())) {
      throw new SkillVersionConflictException("Las versiones de favorito no son compatibles");
    }
    skillVersions.removeFavorite(command.userId(), from.skillVersionId());
    skillVersions.addFavorite(command.userId(), to.skillVersionId(), true);
  }

  /** {@inheritDoc} */
  @Override
  public Result replace(ReplacementCommand command) {
    if (command == null || command.failedRunId() == null || command.oldSkillVersionId() == null
        || command.replacementSkillVersionId() == null || command.actorId() == null) {
      throw new SkillRequestInvalidException("Los datos de reemplazo son obligatorios");
    }
    Result oldVersion = content(command.oldSkillVersionId());
    Result replacement = content(command.replacementSkillVersionId());
    if (!SkillStateMachine.canReplace(oldVersion.state())
        || !SkillStateMachine.canUse(replacement.state())) {
      throw new SkillSemanticValidationException("El reemplazo no está disponible");
    }
    skillVersions.saveReplacement(new SkillVersionPort.SkillReplacement(
        command.failedRunId(), command.oldSkillVersionId(), command.replacementSkillVersionId(),
        command.actorId()));
    return replacement;
  }

  private ResultState findState(UUID id) {
    SkillVersion version = skillVersions.findVersion(id)
        .orElseThrow(() -> new SkillNotFoundException("SKILL_VERSION_NOT_FOUND"));
    String key = skillVersions.findArtifactByVersion(id).map(SkillArtifact::skillKey)
        .orElse("version-" + version.skillVersionId());
    SkillVersionPort.SkillMetadata metadata = skillVersions.findMetadata(key)
        .orElse(new SkillVersionPort.SkillMetadata(key, "", DEFAULT_VISIBILITY));
    Result result = result(version, key, metadata.name(), metadata.description(), null);
    return new ResultState(result, result.name(), result.description());
  }

  private java.util.Optional<ResultState> latest(String key) {
    return skillVersions.findLatestVersion(key).map(version -> {
      SkillVersionPort.SkillMetadata metadata = skillVersions.findMetadata(key)
          .orElse(new SkillVersionPort.SkillMetadata(key, "", DEFAULT_VISIBILITY));
      Result result = result(version, key, metadata.name(), metadata.description(), null);
      return new ResultState(result, metadata.name(), metadata.description());
    });
  }

  private static void requireFavorite(FavoriteCommand command) {
    if (command == null || command.userId() == null || command.skillVersionId() == null) {
      throw new SkillRequestInvalidException("El usuario y la versión son obligatorios");
    }
  }

  private static Result result(SkillVersion version, String key, String name, String description,
      UUID courseId) {
    return Result.from(version, key, valueOr(name, key), valueOr(description, ""), courseId);
  }

  /** Mide la sección que quedaría en el prompt del evaluador: las skills ya
   * activas del curso más las que se adjuntan. Solo aplica a adjuntos del
   * curso, no a los de un desafío.
   * @param command adjunto pedido
   * @param incoming skills que se adjuntan, en orden
   * @throws SkillContextLimitException si la sección supera el tope total */
  private void requireCourseSectionFits(AttachmentCommand command,
      List<SkillPromptSection.Entry> incoming) {
    if (command.challengeId() != null || directives == null) {
      return;
    }
    List<SkillPromptSection.Entry> total = new ArrayList<>(directives
        .findActiveDirectives(command.courseId()).stream()
        .map(skill -> new SkillPromptSection.Entry(skill.name(), skill.systemInstruction()))
        .toList());
    total.addAll(incoming);
    limits.requireSectionFits(total);
  }

  private static void requireCommand(CreateCommand command) {
    if (command == null || blank(command.name()) || blank(command.contentMarkdown())) {
      throw new SkillRequestInvalidException("Nombre y contenido son obligatorios");
    }
  }

  /** Clave explícita repetida: conflicto; derivada del nombre: sufijo numérico.
   * @param command comando de alta
   * @return clave libre para el nuevo artefacto */
  private String availableKey(CreateCommand command) {
    String base = normalizedKey(command.skillKey(), command.name());
    if (skillVersions.findArtifact(base).isEmpty()) {
      // La clave es única en todo el servicio: si es de otra organización no
      // se dice que existe, se genera una libre que no revela nada.
      return skillVersions.keyInUse(base) ? hiddenKey(base) : base;
    }
    if (!blank(command.skillKey())) {
      throw new SkillVersionConflictException(KEY_EXISTS);
    }
    for (int suffix = 2; suffix <= MAX_KEY_SUFFIX; suffix++) {
      String candidate = base + "-" + suffix;
      if (skillVersions.findArtifact(candidate).isEmpty()) {
        return candidate;
      }
    }
    throw new SkillVersionConflictException(KEY_EXISTS);
  }

  /** @param base clave tomada por otra organización
   * @return la clave con un sufijo aleatorio libre */
  private String hiddenKey(String base) {
    String stem = base.length() > MAX_KEY_LENGTH - HIDDEN_SUFFIX_LENGTH - 1
        ? base.substring(0, MAX_KEY_LENGTH - HIDDEN_SUFFIX_LENGTH - 1) : base;
    String candidate;
    do {
      candidate = stem + "-" + UUID.randomUUID().toString().substring(0, HIDDEN_SUFFIX_LENGTH);
    } while (skillVersions.keyInUse(candidate));
    return candidate;
  }

  /** Minúsculas ASCII sin acentos, con guiones y largo acotado a la columna.
   * @param key clave explícita, o vacía para derivarla del nombre
   * @param name nombre de la skill
   * @return clave normalizada */
  private static String normalizedKey(String key, String name) {
    String source = blank(key) ? name : key;
    String ascii = java.text.Normalizer.normalize(source.trim(), java.text.Normalizer.Form.NFD)
        .replaceAll("\\p{M}+", "");
    String slug = ascii.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
        .replaceAll("^-|-$", "");
    if (slug.length() > MAX_KEY_LENGTH) {
      slug = slug.substring(0, MAX_KEY_LENGTH).replaceAll("-$", "");
    }
    return slug.isEmpty() ? FALLBACK_KEY : slug;
  }

  private static String valueOr(String value, String fallback) {
    return value == null ? fallback : value;
  }

  private static SkillVersion toVersion(Result result) {
    return new SkillVersion(result.skillVersionId(), result.artifactId(), result.version(),
        result.contentMarkdown(), result.contentHash(), result.state(), null, Instant.EPOCH,
        Instant.EPOCH, null);
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }

  private record ResultState(Result result, String name, String description) {
  }

  /** Safe client input error. */
  public static final class SkillRequestInvalidException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    /** @param message safe validation message */
    public SkillRequestInvalidException(String message) {
      super(message);
    }
    /** @param message safe validation message
     * @param cause original internal cause */
    public SkillRequestInvalidException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  /** Safe missing-resource error. */
  public static final class SkillNotFoundException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    /** @param code safe not-found code */
    public SkillNotFoundException(String code) {
      super(code);
    }
  }

  /** Safe optimistic/lifecycle conflict. */
  public static final class SkillVersionConflictException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    /** @param message safe conflict message */
    public SkillVersionConflictException(String message) {
      super(message);
    }
  }

  /** Safe semantic validation error. */
  public static final class SkillSemanticValidationException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    /** @param message safe validation message */
    public SkillSemanticValidationException(String message) {
      super(message);
    }
  }

  /** Downstream Courses/Gateway failure; never grants access on timeout. */
  public static final class SkillDependencyException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    /** @param message safe dependency message */
    public SkillDependencyException(String message) {
      super(message);
    }
    /** @param message safe dependency message
     * @param cause original downstream cause */
    public SkillDependencyException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  /** Course authorization failure with a stable skill-specific code. */
  public static final class SkillForbiddenException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    /** @param message safe authorization message */
    public SkillForbiddenException(String message) {
      super(message);
    }
    /** @param message safe authorization message
     * @param cause original authorization cause */
    public SkillForbiddenException(String message, Throwable cause) {
      super(message, cause);
    }
  }
}
