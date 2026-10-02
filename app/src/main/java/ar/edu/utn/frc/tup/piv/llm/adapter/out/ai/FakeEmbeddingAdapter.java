package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Mismo espíritu que {@code FakeModelAdapter} para el puerto de embeddings
 * (EP-09): nunca llama a un proveedor real. Determinístico (hash SHA-256 del
 * texto, repetido hasta llenar 768 dimensiones y normalizado) para que dos
 * textos iguales den siempre el mismo vector — útil para probar la búsqueda por
 * similitud sin depender de una API externa. El proveedor real es
 * `provider-onnx-local` (ADR-023), al que despacha {@link
 * DeploymentEmbeddingAdapter} según el despliegue asignado. Solo existe con
 * los perfiles de laboratorio y prueba (mismo criterio que el proveedor fake
 * del SPI): fuera de ellos, {@code EmbeddingPortProductionGuard} impide
 * arrancar si este adaptador quedara como puerto de embeddings. */
@Component
@Profile({"dev", "test"})
public class FakeEmbeddingAdapter implements EmbeddingPort {
  /** Dimensiones generadas por esta instancia. */
  private final int dimensions;
  /** Clave de proveedor reportada por este adaptador falso. */
  private static final String PROVIDER_KEY = "fake";

  /** Nombre de modelo reportado por este adaptador falso. */
  private static final String MODEL_NAME = "fake-embedding-768";

  /** Dimensiones del vector generado. */
  private static final int DIMENSIONS = 768;

  /** Máscara para tratar un byte como valor sin signo. */
  private static final int BYTE_MASK = 0xFF;

  /** Valor máximo de un byte sin signo, usado para normalizar a [-1, 1]. */
  private static final float MAX_UNSIGNED_BYTE = 255f;

  /** Crea el adaptador con la dimensión de embedding configurada. */
  public FakeEmbeddingAdapter() {
    this.dimensions = DIMENSIONS;
  }

  /** Genera un embedding determinístico (hash SHA-256 del texto) sin llamar a
   * ningún proveedor real.
   * @param text texto a vectorizar.
   * @return el embedding generado, con proveedor y modelo "fake". */
  @Override
  public EmbeddingResult embed(String text) {
    return new EmbeddingResult(vectorize(text), PROVIDER_KEY, MODEL_NAME);
  }

  /** Genera embeddings determinísticos para varios textos.
   * @param texts textos a vectorizar, o {@code null}.
   * @return un embedding por texto; vacía si {@code texts} es {@code null} */
  @Override
  public List<EmbeddingResult> embedBatch(List<String> texts) {
    if (texts == null) {
      return List.of();
    }
    return texts.stream().map(this::embed).collect(Collectors.toList());
  }

  private float[] vectorize(String text) {
    if (text == null || text.isBlank()) {
      return new float[0];
    }
    byte[] seed = sha256(text);
    float[] vector = new float[dimensions];
    double sumSquares = 0;
    for (int i = 0; i < dimensions; i++) {
      int seedByte = seed[i % seed.length] & BYTE_MASK;
      float value = ((seedByte / MAX_UNSIGNED_BYTE) * 2f) - 1f;
      vector[i] = value;
      sumSquares += (double) value * value;
    }
    float norm = (float) Math.sqrt(sumSquares);
    if (norm > 0) {
      for (int i = 0; i < dimensions; i++) {
        vector[i] /= norm;
      }
    }
    return vector;
  }

  private byte[] sha256(String text) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  /** @return la clave de proveedor "fake". */
  @Override
  public String provider() {
    return PROVIDER_KEY;
  }

  /** @return el nombre de modelo "fake-embedding-768". */
  @Override
  public String model() {
    return MODEL_NAME;
  }
}
