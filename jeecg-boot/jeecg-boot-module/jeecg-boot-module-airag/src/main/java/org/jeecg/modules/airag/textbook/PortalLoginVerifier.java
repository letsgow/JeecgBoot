package org.jeecg.modules.airag.textbook;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import java.util.Optional;

/** 只信任本地配置的学习凭证公钥，不根据请求中的密钥地址加载公钥。 */
@Component
public class PortalLoginVerifier {
    private final JWTVerifier verifier;
    private final String keyId;
    public record Study(String accountId, String textbookId, boolean allowed) {}

    public PortalLoginVerifier(@Value("${FM_STUDY_RSA_PUBLIC_JWK:}") String publicJwk) {
        JWTVerifier configured = null;
        String kid = null;
        try {
            var jwk = new ObjectMapper().readTree(publicJwk);
            if (jwk != null && "RSA".equals(jwk.path("kty").asText()) && !jwk.has("d")
                    && "RS256".equals(jwk.path("alg").asText("RS256")) && "sig".equals(jwk.path("use").asText("sig"))) {
                var decoder = Base64.getUrlDecoder();
                var spec = new RSAPublicKeySpec(new BigInteger(1, decoder.decode(jwk.path("n").asText())),
                        new BigInteger(1, decoder.decode(jwk.path("e").asText())));
                var key = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(spec);
                kid = jwk.path("kid").asText(null);
                configured = JWT.require(Algorithm.RSA256(key, null)).withClaim("type", "study")
                        .withClaimPresence("exp").withClaimPresence("nbf").build();
            }
        } catch (IOException | GeneralSecurityException | IllegalArgumentException invalidKey) {
            // 配置异常只关闭网页问答，避免将密钥原文写入日志。
        }
        verifier = configured;
        keyId = kid;
    }

    public boolean configured() {
        return verifier != null;
    }

    public Optional<Study> verify(HttpServletRequest request) {
        var headers = request.getHeaders("Authorization");
        if (!configured() || !headers.hasMoreElements()) return Optional.empty();
        String jwt = headers.nextElement();
        if (headers.hasMoreElements()) return Optional.empty();
        if (jwt.regionMatches(true, 0, "Bearer ", 0, 7)) jwt = jwt.substring(7);
        if (!jwt.matches("[a-zA-Z0-9_-]+\\.[a-zA-Z0-9_-]+\\.[a-zA-Z0-9_-]+")) return Optional.empty();
        try {
            var token = verifier.verify(jwt);
            String issuer = token.getIssuer();
            String id = token.getSubject();
            if (issuer == null || !issuer.matches("EDU-[0-9]{1,19}") || (keyId != null && !keyId.equals(token.getKeyId()))
                    || token.getExpiresAt() == null || token.getNotBefore() == null
                    || id == null || !id.matches("[1-9][0-9]{0,18}")) return Optional.empty();
            Long.parseLong(issuer.substring(4));
            Long.parseLong(id);
            var book = token.getClaim("textbookId").as(java.math.BigInteger.class);
            if (book == null || book.signum() <= 0 || book.bitLength() > 63) return Optional.empty();
            boolean allowed = Boolean.TRUE.equals(token.getClaim("purchased").asBoolean())
                    || Boolean.TRUE.equals(token.getClaim("freeTrial").asBoolean());
            return Optional.of(new Study(id, book.toString(), allowed));
        } catch (JWTVerificationException | IllegalArgumentException | java.time.DateTimeException e) {
            return Optional.empty();
        }
    }
}
