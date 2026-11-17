package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.TutorProfileService;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.AnswerLength;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.Depth;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.TeachingStyle;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.Tone;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Perfil del profesor del cuaderno (SDD 19, F9): cómo quiere el alumno que le
 * explique el agente. {@code /profile} es su predeterminado en el curso y
 * {@code /conversations/{id}/profile} el de una conversación, que hereda el
 * predeterminado mientras no tenga uno propio. Solo el alumno activo del
 * curso, por sí mismo. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook")
public class NotebookProfileController {
  /** Permiso para leer el perfil. */
  private static final String READ = "llm.conversation.read";
  /** Permiso para cambiar el perfil. */
  private static final String WRITE = "llm.conversation.write";
  /** Ruta del perfil predeterminado. */
  private static final String DEFAULT_PATH = "/profile";
  /** Ruta del perfil de una conversación. */
  private static final String CONVERSATION_PATH = "/conversations/{conversationId}/profile";

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Perfiles del profesor. */
  private final TutorProfileService profiles;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param profilesParam perfiles del profesor */
  public NotebookProfileController(NotebookAccess accessParam, TutorProfileService profilesParam) {
    this.access = accessParam;
    this.profiles = profilesParam;
  }

  /** @param courseId cohorte
   * @param conversationId conversación; sin ella, el predeterminado
   * @return el perfil que se aplica ahí, de dónde sale y el catálogo */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping({DEFAULT_PATH, CONVERSATION_PATH})
  public ProfileView get(@PathVariable UUID courseId,
      @PathVariable(required = false) UUID conversationId) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    return ProfileView.of(profiles.effective(courseId, student, conversationId));
  }

  /** @param courseId cohorte
   * @param conversationId conversación; sin ella, el predeterminado
   * @param request perfil nuevo
   * @return el perfil guardado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PutMapping({DEFAULT_PATH, CONVERSATION_PATH})
  public ProfileView save(@PathVariable UUID courseId,
      @PathVariable(required = false) UUID conversationId, @Valid @RequestBody ProfileRequest request) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    return ProfileView.of(profiles.save(courseId, student, conversationId, request.change()));
  }

  /** @param courseId cohorte
   * @param conversationId conversación; sin ella, el predeterminado
   * @return 204: vuelve a heredar, o al perfil del sistema */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @DeleteMapping({DEFAULT_PATH, CONVERSATION_PATH})
  public ResponseEntity<Void> reset(@PathVariable UUID courseId,
      @PathVariable(required = false) UUID conversationId) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    profiles.reset(courseId, student, conversationId);
    return ResponseEntity.noContent().build();
  }

  // Perfil que manda el alumno. `//` y no Javadoc: PMD CommentSize topa el
  // Javadoc en 6 líneas.
  // - display_name: nombre del agente; letras, números, espacios y . ' -
  // - tone, teaching_style, depth, answer_length: opciones del catálogo; sin
  //   el campo, la opción por defecto.
  // - instructions: indicaciones libres.
  // - save_as_default: el perfil de una conversación queda además como
  //   predeterminado; en /profile no cambia nada.
  public record ProfileRequest(
      @JsonProperty("display_name")
      @Size(max = TutorProfile.MAX_NAME_CHARS, message = "display_name admite hasta 40 caracteres")
      @Pattern(regexp = "[\\p{L}\\p{N} .'-]*", message = "display_name solo admite letras, números y espacios")
      String displayName,
      @Pattern(regexp = "(?i)friendly|formal|encouraging|direct", message = "tone no está en el catálogo")
      String tone,
      @JsonProperty("teaching_style")
      @Pattern(regexp = "(?i)step_by_step|examples|analogies|socratic",
          message = "teaching_style no está en el catálogo")
      String teachingStyle,
      @Pattern(regexp = "(?i)basic|intermediate|advanced", message = "depth no está en el catálogo")
      String depth,
      @JsonProperty("answer_length")
      @Pattern(regexp = "(?i)brief|normal", message = "answer_length no está en el catálogo")
      String answerLength,
      @Size(max = TutorProfile.MAX_INSTRUCTIONS_CHARS, message = "instructions admite hasta 300 caracteres")
      String instructions,
      @JsonProperty("save_as_default") Boolean saveAsDefault) {
    /** @return el perfil como lo recibe el servicio */
    TutorProfileService.Change change() {
      var profile = TutorProfile.of(TutorProfile.option(Tone.class, tone).orElse(null),
          TutorProfile.option(TeachingStyle.class, teachingStyle).orElse(null),
          TutorProfile.option(Depth.class, depth).orElse(null),
          TutorProfile.option(AnswerLength.class, answerLength).orElse(null)).withText(displayName, instructions);
      return new TutorProfileService.Change(profile, Boolean.TRUE.equals(saveAsDefault));
    }
  }

  // Perfil que se aplica. source: conversation, default o system. options y
  // limits: lo que la pantalla necesita para armar el formulario.
  public record ProfileView(
      @JsonProperty("display_name") String displayName,
      String tone,
      @JsonProperty("teaching_style") String teachingStyle,
      String depth,
      @JsonProperty("answer_length") String answerLength,
      String instructions,
      String source,
      OptionsView options,
      LimitsView limits) {
    /** @param effective perfil que se aplica y de dónde sale
     * @return cómo lo ve el alumno */
    static ProfileView of(TutorProfileService.Effective effective) {
      TutorProfile profile = effective.profile();
      return new ProfileView(profile.displayName(), TutorProfile.wire(profile.tone()),
          TutorProfile.wire(profile.teachingStyle()), TutorProfile.wire(profile.depth()),
          TutorProfile.wire(profile.answerLength()), profile.instructions(), effective.source().wire(),
          OptionsView.CATALOG, LimitsView.CURRENT);
    }
  }

  /** @param tone tratos posibles
   * @param teachingStyle formas de explicar posibles
   * @param depth niveles de detalle posibles
   * @param answerLength extensiones posibles */
  public record OptionsView(
      List<String> tone,
      @JsonProperty("teaching_style") List<String> teachingStyle,
      List<String> depth,
      @JsonProperty("answer_length") List<String> answerLength) {
    /** Catálogo completo. */
    static final OptionsView CATALOG = new OptionsView(wires(Tone.values()), wires(TeachingStyle.values()),
        wires(Depth.values()), wires(AnswerLength.values()));

    private static List<String> wires(Enum<?>... options) {
      return Arrays.stream(options).map(TutorProfile::wire).toList();
    }
  }

  /** @param maxNameChars largo máximo del nombre
   * @param maxInstructionsChars largo máximo de las indicaciones */
  public record LimitsView(
      @JsonProperty("max_name_chars") int maxNameChars,
      @JsonProperty("max_instructions_chars") int maxInstructionsChars) {
    /** Límites vigentes. */
    static final LimitsView CURRENT =
        new LimitsView(TutorProfile.MAX_NAME_CHARS, TutorProfile.MAX_INSTRUCTIONS_CHARS);
  }
}
