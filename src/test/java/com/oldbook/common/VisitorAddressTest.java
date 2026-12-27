package com.oldbook.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;

import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Uses a real server and connection, because the server itself reads the visitor's address. */
@IntegrationTest
class VisitorAddressTest {

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	VisitorId visitorId;

	@Autowired
	AttemptLimiter limiter;

	@Test
	void ignoresAnAddressSuppliedByTheVisitor() throws Exception {
		// The web server adds the real address at the end. Everything before it comes from the visitor.
		for (int i = 0; i < 5; i++) {
			assertThat(failToSignIn("198.51.100." + i + ", 203.0.113.7")).isEqualTo(401);
		}
		assertThat(failToSignIn("198.51.100.99, 203.0.113.7")).isEqualTo(429);
		assertThat(failToSignIn("203.0.113.8")).isEqualTo(401);
	}

	@Test
	void treatsOneIpv6ConnectionAsOneVisitor() {
		assertThat(visitorId.of("2001:db8:1:2::1")).isEqualTo(visitorId.of("2001:db8:1:2:ffff::9"))
				.isNotEqualTo(visitorId.of("2001:db8:1:3::1"));
		assertThat(visitorId.of("::ffff:203.0.113.7")).isEqualTo(visitorId.of("203.0.113.7"));
	}

	@Test
	void parsesOnlyCompleteAddresses() {
		// Java itself reads 1.2.3 as 1.2.0.3.
		assertThat(visitorId.of("1.2.3")).isNotEqualTo(visitorId.of("1.2.0.3"));
	}

	@Test
	void deletesAttemptsAfterADay() {
		jdbc.sql("""
				INSERT INTO attempt (kind, visitor_id, created_at)
				VALUES ('SIGN_IN', 'old', now() - interval '25 hours'), ('SIGN_IN', 'recent', now() - interval '23 hours')
				""").update();
		limiter.deleteOldAttempts();
		assertThat(jdbc.sql("SELECT visitor_id FROM attempt WHERE visitor_id IN ('old', 'recent')")
				.query(String.class).list()).containsExactly("recent");
	}

	private int failToSignIn(String forwardedFor) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/admin/session"))
				.header("Content-Type", "application/json")
				.header("X-Forwarded-For", forwardedFor)
				.header("Cookie", "XSRF-TOKEN=token")
				.header("X-XSRF-TOKEN", "token")
				.POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"a\",\"password\":\"b\"}"))
				.build();
		try (HttpClient client = HttpClient.newHttpClient()) {
			return client.send(request, BodyHandlers.discarding()).statusCode();
		}
	}
}
