package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Condiciones de registro del servicio de toxicidad. Leen las propiedades del
 * entorno en vez de interpolarlas en una expresión SpEL: una key o una URL con
 * una comilla simple rompería la expresión y tumbaría el arranque. */
final class ToxicityOnnxConditions {
  /** Prefijo de las propiedades del servicio. */
  private static final String PREFIX = "llm.moderation.classifiers.onnx-toxicity.";

  private ToxicityOnnxConditions() { }

  private static boolean enabled(Environment env) {
    return Boolean.parseBoolean(env.getProperty(PREFIX + "enabled", "false").trim());
  }

  private static boolean hasKey(Environment env) {
    return !env.getProperty(PREFIX + "api-key", "").isBlank();
  }

  private static boolean safeUrl(Environment env) {
    return ToxicityOnnxSettings.isSafeUrl(env.getProperty(PREFIX + "base-url", ""));
  }

  /** Encendido, con key y con URL segura: se registra el clasificador. */
  static final class Registrable implements Condition {
    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
      Environment env = context.getEnvironment();
      return enabled(env) && hasKey(env) && safeUrl(env);
    }
  }

  /** Encendido pero sin key: solo se avisa. */
  static final class MissingKey implements Condition {
    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
      Environment env = context.getEnvironment();
      return enabled(env) && !hasKey(env);
    }
  }

  /** Encendido y con key pero con URL insegura: solo se avisa. */
  static final class UnsafeUrl implements Condition {
    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
      Environment env = context.getEnvironment();
      return enabled(env) && hasKey(env) && !safeUrl(env);
    }
  }
}
