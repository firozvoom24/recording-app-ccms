package com.ccms.security;

import com.ccms.config.CcmsProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;

@Service
public class JwtService {
    private final CcmsProperties properties;

    public JwtService(CcmsProperties properties) {
        this.properties = properties;
    }

    private SecretKey signingKey() {
        String secret = properties.getJwt().getSecret();
        if (secret == null || secret.length() < 32) {
            throw new IllegalStateException(
                "JWT_SECRET environment variable must be set and at least 32 characters long."
            );
        }
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public String issueUserAccessToken(String userId, String email, List<String> roles) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(properties.getJwt().getAccessTokenTtlSeconds());
        return Jwts.builder()
            .subject(userId)
            .claim("typ", "USER")
            .claim("ident", email)
            .claim("roles", roles)
            .issuedAt(Date.from(now))
            .expiration(Date.from(exp))
            .signWith(signingKey())
            .compact();
    }

    public String issueDeviceAccessToken(String deviceUuid, String deviceCode) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(properties.getJwt().getAccessTokenTtlSeconds());
        return Jwts.builder()
            .subject(deviceUuid)
            .claim("typ", "DEVICE")
            .claim("ident", deviceCode)
            .claim("roles", List.of("DEVICE"))
            .issuedAt(Date.from(now))
            .expiration(Date.from(exp))
            .signWith(signingKey())
            .compact();
    }

    public CcmsPrincipal parseAndVerify(String token) {
        Claims claims = Jwts.parser()
            .verifyWith(signingKey())
            .build()
            .parseSignedClaims(token)
            .getPayload();

        String subject = claims.getSubject();
        String type = claims.get("typ", String.class);
        String ident = claims.get("ident", String.class);
        @SuppressWarnings("unchecked")
        List<String> roles = claims.get("roles", List.class);
        return new CcmsPrincipal(
            type != null ? type : "USER",
            subject,
            ident != null ? ident : subject,
            roles != null ? roles : List.of()
        );
    }
}
