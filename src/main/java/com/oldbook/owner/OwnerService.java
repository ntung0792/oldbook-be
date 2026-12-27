package com.oldbook.owner;

import java.nio.charset.StandardCharsets;

import com.oldbook.common.ApiException;
import com.oldbook.common.Sessions;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The single owner account. */
@Service
public class OwnerService {

	/** The owner's sessions belong to this name, because the username can change. */
	static final String SESSION_NAME = "owner";

	private record Owner(String username, String passwordHash) {
	}

	private final JdbcClient jdbc;
	private final Sessions sessions;
	private final PasswordEncoder encoder = new BCryptPasswordEncoder(12);
	private final Owner nobody = new Owner("", encoder.encode("nobody"));

	OwnerService(JdbcClient jdbc, Sessions sessions) {
		this.jdbc = jdbc;
		this.sessions = sessions;
	}

	String username() {
		return find().username();
	}

	/** Fails in the same way, and takes the same time, whichever detail is wrong. */
	void checkSignIn(String username, String password) {
		Owner owner = find();
		boolean passwordMatches = encoder.matches(password, owner.passwordHash());
		if (owner == nobody || !passwordMatches || !owner.username().equals(username)) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "SIGN_IN_FAILED");
		}
	}

	void checkCurrentPassword(String password) {
		if (!encoder.matches(password, find().passwordHash())) {
			throw ApiException.invalid("currentPassword", "INCORRECT");
		}
	}

	/** Changes the password and signs out every other session of the owner. */
	@Transactional
	void changePassword(String newPassword, String currentSessionId) {
		jdbc.sql("UPDATE owner SET password_hash = :hash").param("hash", hash(newPassword)).update();
		sessions.endOthers(SESSION_NAME, currentSessionId);
	}

	/** Creates the owner, or replaces the username and password. Signs out every session of the owner. */
	@Transactional
	public void setOwner(String username, String password) {
		jdbc.sql("""
				INSERT INTO owner (id, username, password_hash) VALUES (1, :username, :hash)
				ON CONFLICT (id) DO UPDATE SET username = excluded.username, password_hash = excluded.password_hash
				""")
				.param("username", username)
				.param("hash", hash(password))
				.update();
		sessions.endAll(SESSION_NAME);
	}

	private Owner find() {
		return jdbc.sql("SELECT username, password_hash FROM owner").query(Owner.class).optional().orElse(nobody);
	}

	static boolean isAllowed(String password) {
		// BCrypt reads at most 72 bytes. Vietnamese letters can take up to 3 bytes each.
		return password.length() >= 12 && password.getBytes(StandardCharsets.UTF_8).length <= 72;
	}

	private String hash(String password) {
		if (!isAllowed(password)) {
			throw ApiException.invalid("newPassword", "LENGTH");
		}
		return encoder.encode(password);
	}
}
