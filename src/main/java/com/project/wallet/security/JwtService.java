package com.project.wallet.security;

import com.project.wallet.config.AppProperties;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class JwtService {

    public record AccessToken(String value, long expiresInSeconds) {}

    private final JwtEncoder encoder;
    private final AppProperties props;

    public AccessToken issue(long userId, String role) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
            .issuer(props.jwt().issuer())
            .subject(String.valueOf(userId))
            .id(UUID.randomUUID().toString())
            .issuedAt(now)
            .expiresAt(now.plus(props.jwt().accessTtl()))
            .claim("role", role)
            .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new AccessToken(token, props.jwt().accessTtl().toSeconds());
    }

    public long extractUserId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
