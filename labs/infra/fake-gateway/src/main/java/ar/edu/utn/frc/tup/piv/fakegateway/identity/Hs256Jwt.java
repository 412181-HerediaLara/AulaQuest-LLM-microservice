package ar.edu.utn.frc.tup.piv.fakegateway.identity;

import ar.edu.utn.frc.tup.piv.fakegateway.error.GatewayException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;

/**
 * Codec JWT HS256 mínimo implementado con javax.crypto (sin dependencias de
 * terceros).
 * Solo acepta HS256 y exige el claim exp vigente.
 */
public final class Hs256Jwt {

    /** Algoritmo de la MAC. */
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    /** Cabecera fija HS256. */
    private static final String HEADER_JSON = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
    /** Único algoritmo aceptado. */
    private static final String EXPECTED_ALG = "HS256";
    /** Cantidad de segmentos de un JWT compacto. */
    private static final int TOKEN_PARTS = 3;
    /** Tipo genérico para leer claims. */
    private static final TypeReference<Map<String, Object>> CLAIMS_TYPE = new TypeReference<>() { };
    /** Codificador base64url sin relleno. */
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    /** Decodificador base64url. */
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    /** Secreto HS256 en bytes. */
    private final byte[] secret;
    /** Reloj para validar exp. */
    private final Clock clock;
    /** Serializador JSON de claims. */
    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * Crea el codec con el secreto de laboratorio.
     *
     * @param keySecret secreto HS256 en UTF-8
     * @param clockSource reloj para validar exp
     */
    public Hs256Jwt(String keySecret, Clock clockSource) {
        this.secret = keySecret.getBytes(StandardCharsets.UTF_8);
        this.clock = clockSource;
    }

    /**
     * Firma los claims con HS256.
     *
     * @param claims claims del token
     * @return JWT compacto
     */
    public String issue(Map<String, Object> claims) {
        String header = ENCODER.encodeToString(HEADER_JSON.getBytes(StandardCharsets.UTF_8));
        String payload = ENCODER.encodeToString(writeJson(claims));
        String signingInput = header + "." + payload;
        return signingInput + "." + ENCODER.encodeToString(sign(signingInput));
    }

    /**
     * Verifica firma, algoritmo y expiración; devuelve los claims.
     *
     * @param token JWT compacto recibido
     * @return claims verificados
     * @throws GatewayException 401 si el token es inválido o está vencido
     */
    public Map<String, Object> verify(String token) {
        String[] parts = token.split("\\.", -1);
        if (parts.length != TOKEN_PARTS) {
            throw unauthorized("Token malformado");
        }
        Map<String, Object> header = readJson(parts[0]);
        if (!EXPECTED_ALG.equals(header.get("alg"))) {
            throw unauthorized("Algoritmo no permitido");
        }
        byte[] expected = sign(parts[0] + "." + parts[1]);
        if (!MessageDigest.isEqual(expected, decode(parts[2]))) {
            throw unauthorized("Firma inválida");
        }
        Map<String, Object> claims = readJson(parts[1]);
        if (!(claims.get("exp") instanceof Number exp) || exp.longValue() <= clock.instant().getEpochSecond()) {
            throw unauthorized("Token vencido o sin exp");
        }
        return claims;
    }

    private byte[] sign(String signingInput) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 no disponible en la JVM", ex);
        }
    }

    private byte[] writeJson(Map<String, Object> claims) {
        try {
            return mapper.writeValueAsBytes(claims);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("No se pudieron serializar los claims", ex);
        }
    }

    private Map<String, Object> readJson(String segment) {
        try {
            return mapper.readValue(decode(segment), CLAIMS_TYPE);
        } catch (IOException ex) {
            throw unauthorized("Token malformado", ex);
        }
    }

    private static byte[] decode(String segment) {
        try {
            return DECODER.decode(segment);
        } catch (IllegalArgumentException ex) {
            throw unauthorized("Token malformado", ex);
        }
    }

    private static GatewayException unauthorized(String detail) {
        return new GatewayException(HttpStatus.UNAUTHORIZED, detail, null);
    }

    private static GatewayException unauthorized(String detail, Throwable cause) {
        return new GatewayException(HttpStatus.UNAUTHORIZED, detail, cause);
    }
}
