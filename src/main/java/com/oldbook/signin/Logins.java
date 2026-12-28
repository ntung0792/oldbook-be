package com.oldbook.signin;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The logins of the owner and of customers. A login begins with signing in on one browser and has one refresh token
 * at a time. Every use replaces that token, so a stolen one is noticed as soon as both sides have used it.
 */
@Component
public class Logins {

	private static final Logger log = LoggerFactory.getLogger(Logins.class);

	/** The owner's logins are shorter, because they open the details of all customers. */
	private static final Duration OWNER_LIFETIME = Duration.ofDays(7);
	private static final Duration CUSTOMER_LIFETIME = Duration.ofDays(30);

	/** @param refreshToken missing when the browser already has a newer one */
	record Started(CurrentLogin login, String refreshToken, Instant expiresAt) {
	}

	private record Found(long id, Long customerId, Instant expiresAt, boolean used, boolean justUsed) {
	}

	private final SecureRandom random = new SecureRandom();
	private final JdbcClient jdbc;
	private final EndedLogins endedLogins;

	Logins(JdbcClient jdbc, EndedLogins endedLogins) {
		this.jdbc = jdbc;
		this.endedLogins = endedLogins;
	}

	/** @param currentRole runs in the same transaction, so it can lock the account and check it once more */
	@Transactional
	Started start(Person person, Supplier<Role> currentRole) {
		Role role = currentRole.get();
		record Created(long id, Instant expiresAt) {
		}
		Duration lifetime = person.isOwner() ? OWNER_LIFETIME : CUSTOMER_LIFETIME;
		Created created = jdbc.sql("""
				INSERT INTO login (customer_id, expires_at)
				VALUES (CAST(:customer AS bigint), now() + make_interval(secs => :secs)) RETURNING id, expires_at
				""")
				.param("customer", person.customerId())
				.param("secs", lifetime.toSeconds())
				.query(Created.class)
				.single();
		return new Started(new CurrentLogin(created.id(), person, role), addToken(created.id()), created.expiresAt());
	}

	/**
	 * Continues a login. Empty when the token is unknown or used up, or when the login has ended.
	 *
	 * @param currentRole asks what the person may do now. Empty ends the login.
	 */
	@Transactional
	Optional<Started> refresh(boolean owner, String refreshToken, Function<Person, Optional<Role>> currentRole) {
		String hash = hash(refreshToken);
		// Locked, so two requests with the same token are handled one after the other.
		Optional<Found> token = jdbc.sql("""
				SELECT login.id, login.customer_id, login.expires_at, used_at IS NOT NULL AS used,
				       coalesce(used_at > now() - interval '30 seconds', false) AS just_used
				FROM refresh_token JOIN login ON login.id = refresh_token.login_id
				WHERE token_hash = :hash AND ended_at IS NULL AND expires_at > now()
				  AND (customer_id IS NULL) = :owner
				FOR UPDATE
				""")
				.param("hash", hash)
				.param("owner", owner)
				.query(Found.class)
				.optional();
		if (token.isEmpty()) {
			return Optional.empty();
		}
		Found found = token.get();
		if (found.used() && !found.justUsed()) {
			// Two parties have this token, and nobody can tell which one is the thief.
			log.warn("A refresh token was used twice. Login {} has ended.", found.id());
			end(found.id());
			return Optional.empty();
		}
		Person person = new Person(found.customerId());
		Optional<Role> role = currentRole.apply(person);
		if (role.isEmpty()) {
			end(found.id());
			return Optional.empty();
		}
		CurrentLogin login = new CurrentLogin(found.id(), person, role.get());
		if (found.justUsed()) {
			// Usually a second tab that asked at the same moment. The first answer already brought the new token.
			return Optional.of(new Started(login, null, found.expiresAt()));
		}
		jdbc.sql("UPDATE refresh_token SET used_at = now() WHERE token_hash = :hash").param("hash", hash).update();
		return Optional.of(new Started(login, addToken(found.id()), found.expiresAt()));
	}

	private String addToken(long login) {
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		jdbc.sql("INSERT INTO refresh_token (token_hash, login_id) VALUES (:hash, :login)")
				.param("hash", hash(token))
				.param("login", login)
				.update();
		return token;
	}

	/** A plain hash is enough, because nobody can guess 256 random bits. */
	private static String hash(String token) {
		try {
			return HexFormat.of().formatHex(
					MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	@Transactional
	void end(long id) {
		endedLogins.add(jdbc.sql("UPDATE login SET ended_at = now() WHERE id = :id AND ended_at IS NULL RETURNING id")
				.param("id", id)
				.query(Long.class)
				.list());
	}

	/** For signing out after the access token has expired. */
	@Transactional
	void endByToken(boolean owner, String refreshToken) {
		jdbc.sql("""
				SELECT login.id FROM refresh_token JOIN login ON login.id = refresh_token.login_id
				WHERE token_hash = :hash AND (customer_id IS NULL) = :owner
				""")
				.param("hash", hash(refreshToken))
				.param("owner", owner)
				.query(Long.class)
				.optional()
				.ifPresent(this::end);
	}

	/** Signs a person out on every device. Nobody else is affected. */
	@Transactional
	public void endAll(Person person) {
		List<Long> ended = jdbc.sql("""
				UPDATE login SET ended_at = now()
				WHERE customer_id IS NOT DISTINCT FROM CAST(:customer AS bigint) AND ended_at IS NULL RETURNING id
				""")
				.param("customer", person.customerId())
				.query(Long.class)
				.list();
		endedLogins.add(ended);
	}

	@Scheduled(fixedDelayString = "PT1H")
	void deleteOldLogins() {
		jdbc.sql("DELETE FROM login WHERE least(ended_at, expires_at) < now() - interval '1 day'").update();
	}
}
