package ar.edu.utn.frc.tup.piv.llm.domain.inference;

/** Datos técnicos de la llamada al modelo, sin contenido.
 * @param model modelo que respondió, o {@code null} si no se conoce
 * @param usage tokens, o {@code null} si el proveedor no los informó
 * @param finish por qué terminó la generación, o {@code null} si se ignora
 * @param credential con qué key se generó, o {@code null} si no se sabe */
public record ModelRun(Model model, Usage usage, FinishReason finish, Credential credential) {

  /** Run without credential information.
   * @param modelParam model that answered, or {@code null}
   * @param usageParam tokens, or {@code null}
   * @param finishParam why the generation ended, or {@code null} */
  public ModelRun(Model modelParam, Usage usageParam, FinishReason finishParam) {
    this(modelParam, usageParam, finishParam, null);
  }

  /** @param credentialParam which key generated
   * @return the same run saying which key generated */
  public ModelRun withCredential(Credential credentialParam) {
    return new ModelRun(model, usage, finish, credentialParam);
  }

  /** Which key generated and, when the organization did because the teacher
   * key could not, why.
   * @param scope the teacher key (PERSONAL) or the organization key
   *     (ORGANIZATION)
   * @param fallbackReason why the organization graded instead of the teacher
   *     key; only with ORGANIZATION */
  public record Credential(Scope scope, FallbackReason fallbackReason) {
    /** Validates that a fallback reason only comes with the organization key. */
    public Credential {
      if (scope == null) {
        throw new IllegalArgumentException("a credential use needs its scope");
      }
      if (fallbackReason != null && scope != Scope.ORGANIZATION) {
        throw new IllegalArgumentException("only the organization key falls back");
      }
    }

    /** @return the teacher key graded */
    public static Credential personal() {
      return new Credential(Scope.PERSONAL, null);
    }

    /** @param reason why the teacher key did not grade, or {@code null} if it
     *     is not a fallback
     * @return the organization key graded */
    public static Credential organization(FallbackReason reason) {
      return new Credential(Scope.ORGANIZATION, reason);
    }
  }

  /** Whose key generated. */
  public enum Scope {
    /** The key of the teacher who activated it in the course. */
    PERSONAL,
    /** The key of the organization. */
    ORGANIZATION
  }

  /** Why the organization key graded instead of the teacher key. */
  public enum FallbackReason {
    /** The provider rejected the teacher key call (invalid key, access
     * denied, rejected request). */
    TEACHER_KEY_REJECTED,
    /** The teacher key call could not be served (provider down, rate limited, budget). */
    TEACHER_KEY_UNAVAILABLE,
    /** The teacher key is suspended (no balance or repeated failures). */
    TEACHER_KEY_SUSPENDED,
    /** The teacher key model is outside the list the organization admits for grading. */
    TEACHER_KEY_NOT_ALLOWED,
    /** The course has no teacher key activated for grading. */
    NO_TEACHER_KEY
  }

  /** @param provider proveedor
   * @param modelId modelo
   * @param configurationVersion versión de la configuración vigente */
  public record Model(String provider, String modelId, String configurationVersion) { }

  /** @param inputTokens tokens de entrada
   * @param outputTokens tokens de salida
   * @param providerReported si los informó el proveedor (si no, se estimaron) */
  public record Usage(int inputTokens, int outputTokens, boolean providerReported) { }

  /** Por qué terminó la generación. */
  public enum FinishReason {
    /** Terminó sola. */
    STOP,
    /** Se cortó por el límite de salida. */
    LENGTH,
    /** Lo cortó un filtro de contenido. */
    CONTENT_FILTER,
    /** Terminó con error. */
    ERROR
  }
}
