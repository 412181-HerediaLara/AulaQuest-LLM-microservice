package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.util.Locale;

/**
 * Fake del clasificador de moderación para pruebas (H04-01, D2).
 *
 * <p>Determinista por contenido por defecto (insulto → BLOCK, saludo → ALLOW) y permite fijar
 * respuestas por constructor cuando el test necesita simular proveedores caídos, scores en borde o
 * categorías específicas. Mismo espíritu que {@code FakeModelAdapter} del repo.
 */
public class FakeClassifier implements ModerationClassifierPort {

    private static final String PROVIDER = "fake";
    private final ClassificationResult fixed;

    public FakeClassifier() {
        this(null);
    }

    /** @param fixed si no es null, siempre devuelve esta respuesta (para escenarios inyectables). */
    public FakeClassifier(ClassificationResult fixed) {
        this.fixed = fixed;
    }

    @Override
    public ClassificationResult classify(ClassificationRequest request) {
        if (fixed != null) {
            return fixed;
        }
        String text = request == null || request.candidate() == null ? "" : request.candidate();
        String normalized = text.toLowerCase(Locale.ROOT);
        if (normalized.contains("pelotudo") || normalized.contains("forro")) {
            return ClassificationResult.block("OFFENSIVE", 0.9, PROVIDER);
        }
        if (normalized.contains("te voy a") || normalized.contains("cuidate a la salida")) {
            return ClassificationResult.block("THREAT", 0.93, PROVIDER);
        }
        return ClassificationResult.allow(PROVIDER);
    }
}