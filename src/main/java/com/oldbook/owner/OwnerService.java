package com.oldbook.owner;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.oldbook.common.ApiError;
import com.oldbook.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The single owner account. */
@Service
public class OwnerService {

	private record Owner(String username, String passwordHash) {
	}

	private final JdbcClient jdbc;
	private final PasswordEncoder encoder = new BCryptPasswordEncoder(12);
	private final Owner nobody = new Owner("", encoder.encode("nobody"));

	OwnerService(JdbcClient jdbc) {
		this.jdbc = jdbc;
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
			throw invalid("currentPassword", "INCORRECT");
		}
	}

	/** Changes the password and signs out every session except the given one. */
	@Transactional
	void changePassword(String newPassword, String currentSessionId) {
		jdbc.sql("UPDATE owner SET password_hash = :hash").param("hash", hash(newPassword)).update();
		jdbc.sql("DELETE FROM spring_session WHERE session_id <> :id").param("id", currentSessionId).update();
	}

	/** Creates the owner, or replaces the username and password. Signs out every session. */
	@Transactional
	public void setOwner(String username, String password) {
		jdbc.sql("""
				INSERT INTO owner (id, username, password_hash) VALUES (1, :username, :hash)
				ON CONFLICT (id) DO UPDATE SET username = excluded.username, password_hash = excluded.password_hash
				""")
				.param("username", username)
				.param("hash", hash(password))
				.update();
		jdbc.sql("DELETE FROM spring_session").update();
	}

	private Owner find() {
		return jdbc.sql("SELECT username, password_hash FROM owner").query(Owner.class).optional().orElse(nobody);
	}

	private String hash(String password) {
		// BCrypt reads at most 72 bytes. Vietnamese letters can take up to 3 bytes each.
		if (password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
			throw invalid("newPassword", "LENGTH");
		}
		return encoder.encode(password);
	}

	private static ApiException invalid(String field, String code) {
		return new ApiException(HttpStatus.BAD_REQUEST,
				new ApiError("INVALID_INPUT", List.of(new ApiError.Field(field, code))));
	}
}
