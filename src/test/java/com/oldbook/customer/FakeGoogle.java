package com.oldbook.customer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;

/** Publishes its own keys on this computer and signs tokens like Google does. */
final class FakeGoogle {

	static final String CLIENT_ID = "test-client.apps.googleusercontent.com";

	private final RSAKey key = newKey("first");
	private final HttpServer server;

	FakeGoogle() {
		try {
			server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
		byte[] keys = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
		server.createContext("/certs", exchange -> {
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, keys.length);
			exchange.getResponseBody().write(keys);
			exchange.close();
		});
		server.start();
	}

	static RSAKey newKey(String id) {
		try {
			return new RSAKeyGenerator(2048).keyID(id).generate();
		}
		catch (JOSEException e) {
			throw new IllegalStateException(e);
		}
	}

	String keysUrl() {
		return "http://localhost:" + server.getAddress().getPort() + "/certs";
	}

	/** Everything a correct token contains. Tests change single values. */
	static Map<String, Object> claims(String subject, String nonce) {
		Map<String, Object> claims = new HashMap<>();
		claims.put("iss", "https://accounts.google.com");
		claims.put("aud", CLIENT_ID);
		claims.put("sub", subject);
		claims.put("email", subject + "@example.com");
		claims.put("email_verified", true);
		claims.put("name", "Trần Văn Mẫu");
		claims.put("nonce", nonce);
		claims.put("iat", Date.from(Instant.now()));
		claims.put("exp", Date.from(Instant.now().plusSeconds(3600)));
		return claims;
	}

	String sign(Map<String, Object> claims) {
		return sign(claims, key);
	}

	static String sign(Map<String, Object> claims, RSAKey key) {
		try {
			var content = new JWTClaimsSet.Builder();
			claims.forEach(content::claim);
			var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
					content.build());
			token.sign(new RSASSASigner(key));
			return token.serialize();
		}
		catch (JOSEException e) {
			throw new IllegalStateException(e);
		}
	}
}
