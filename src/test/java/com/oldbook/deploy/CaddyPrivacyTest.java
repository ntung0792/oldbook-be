package com.oldbook.deploy;

import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

import static org.assertj.core.api.Assertions.assertThat;

/** The web server in front of everything must not keep readers' addresses either. */
class CaddyPrivacyTest {

	@Test
	void failedRequestsLeaveNothingAboutTheReaderInTheLog() throws Exception {
		try (var caddy = new GenericContainer<>("caddy:2-alpine").withExposedPorts(80).withEnv("SITE_ADDRESS", ":80")
				.withCopyFileToContainer(MountableFile.forHostPath("deploy/Caddyfile"), "/etc/caddy/Caddyfile")
				.waitingFor(Wait.forLogMessage(".*serving initial configuration.*", 1))) {
			caddy.start();
			String before = caddy.getLogs();

			// No backend and no web app exist here, so every request fails inside Caddy.
			String site = "http://" + caddy.getHost() + ":" + caddy.getFirstMappedPort();
			try (HttpClient http = HttpClient.newHttpClient()) {
				var chat = HttpRequest.newBuilder(URI.create(site + "/api/chat")).header("Cookie", "chat=phien-rieng")
						.header("X-Forwarded-For", "203.0.113.77").header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString("{\"message\":\"chuyen-rieng\"}")).build();
				assertThat(http.send(chat, BodyHandlers.discarding()).statusCode()).isEqualTo(502);
				var page = HttpRequest.newBuilder(URI.create(site + "/?q=chuyen-rieng")).build();
				assertThat(http.send(page, BodyHandlers.discarding()).statusCode()).isEqualTo(502);
			}
			// A reader who disappears halfway through sending.
			try (Socket socket = new Socket(caddy.getHost(), caddy.getFirstMappedPort())) {
				socket.setSoLinger(true, 0);
				socket.getOutputStream().write("POST /api/chat HTTP/1.1\r\nHost: x\r\nContent-Length: 500\r\n\r\n{".getBytes(StandardCharsets.US_ASCII));
				socket.getOutputStream().flush();
				Thread.sleep(300);
			}
			Thread.sleep(1000);

			String added = caddy.getLogs().substring(before.length());
			assertThat(added).doesNotContain("remote_ip", "client_ip", "203.0.113.77", "phien-rieng", "chuyen-rieng")
					.doesNotContainPattern("\\d{1,3}(\\.\\d{1,3}){3}");
		}
	}
}
