package com.oldbook.signin;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

/** Creates and checks access tokens. They are signed, so nobody can change the person or the role inside. */
@Component
class AccessTokens {

	static final Duration LIFETIME = Duration.ofMinutes(10);
	private static final String ISSUER = "oldbook";

	private final JwtEncoder encoder;
	private final NimbusJwtDecoder decoder;

	AccessTokens(TokenProperties properties) {
		SecretKey key = new SecretKeySpec(properties.key().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
		this.encoder = NimbusJwtEncoder.withSecretKey(key).algorithm(MacAlgorithm.HS256).build();
		// Accepts this one algorithm only, whatever the token itself says.
		this.decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
		// The same server creates and checks the tokens, so there is no difference between clocks to allow for.
		JwtTimestampValidator time = new JwtTimestampValidator(Duration.ZERO);
		time.setAllowEmptyExpiryClaim(false);
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(time, new JwtIssuerValidator(ISSUER)));
	}

	String create(CurrentLogin login, Instant expiresAt) {
		JwtClaimsSet claims = JwtClaimsSet.builder()
				.issuer(ISSUER)
				.subject(login.getName())
				.claim("role", login.role().name())
				.claim("login", login.id())
				.id(UUID.randomUUID().toString())
				.issuedAt(Instant.now())
				.expiresAt(expiresAt)
				.build();
		return encoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
	}

	/** Empty for every token that is not valid now, whatever the reason. */
	Optional<CurrentLogin> read(String token) {
		try {
			Jwt jwt = decoder.decode(token);
			return Optional.of(new CurrentLogin(((Number) jwt.getClaim("login")).longValue(),
					Person.named(jwt.getSubject()), Role.valueOf(jwt.getClaimAsString("role"))));
		}
		catch (JwtException | IllegalArgumentException | NullPointerException | ClassCastException e) {
			return Optional.empty();
		}
	}
}
