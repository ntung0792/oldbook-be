package com.oldbook.owner;

import com.oldbook.common.ApiException;
import com.oldbook.common.Passwords;
import com.oldbook.signin.Logins;
import com.oldbook.signin.Person;
import com.oldbook.signin.Role;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The single owner account. */
@Service
public class OwnerService {

	private record Owner(String username, String passwordHash) {
	}

	private final JdbcClient jdbc;
	private final Logins logins;
	private final Passwords passwords;

	OwnerService(JdbcClient jdbc, Logins logins, Passwords passwords) {
		this.jdbc = jdbc;
		this.logins = logins;
		this.passwords = passwords;
	}

	String username() {
		return find().username();
	}

	/** Fails in the same way, and takes the same time, whichever detail is wrong. Returns the hash it compared. */
	String checkSignIn(String username, String password) {
		Owner owner = find();
		boolean passwordMatches = passwords.matches(password, owner.passwordHash());
		if (!passwordMatches || !owner.username().equals(username)) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "SIGN_IN_FAILED");
		}
		return owner.passwordHash();
	}

	/** Refuses when the password was replaced since it was checked. A replacement at this moment waits. */
	Role confirm(String checkedHash) {
		return jdbc.sql("SELECT 1 FROM owner WHERE password_hash = :hash FOR SHARE").param("hash", checkedHash)
				.query(Integer.class).optional().map(found -> Role.OWNER)
				.orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "SIGN_IN_FAILED"));
	}

	String checkCurrentPassword(String password) {
		String hash = find().passwordHash();
		if (!passwords.matches(password, hash)) {
			throw ApiException.invalid("currentPassword", "INCORRECT");
		}
		return hash;
	}

	/** Changes the password and signs the owner out everywhere. */
	@Transactional
	void changePassword(String newPassword) {
		jdbc.sql("UPDATE owner SET password_hash = :hash").param("hash", hash(newPassword)).update();
		logins.endAll(Person.OWNER);
	}

	/** Creates the owner, or replaces the username and password. Signs the owner out everywhere. */
	@Transactional
	public void setOwner(String username, String password) {
		jdbc.sql("""
				INSERT INTO owner (id, username, password_hash) VALUES (1, :username, :hash)
				ON CONFLICT (id) DO UPDATE SET username = excluded.username, password_hash = excluded.password_hash
				""")
				.param("username", username)
				.param("hash", hash(password))
				.update();
		logins.endAll(Person.OWNER);
	}

	/** Before the owner account exists, there is no password that matches. */
	private Owner find() {
		return jdbc.sql("SELECT username, password_hash FROM owner").query(Owner.class).optional()
				.orElse(new Owner("", null));
	}

	static boolean isAllowed(String password) {
		return Passwords.hasLength(password, 12);
	}

	private String hash(String password) {
		if (!isAllowed(password)) {
			throw ApiException.invalid("newPassword", "LENGTH");
		}
		return passwords.hash(password);
	}
}
