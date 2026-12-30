package com.oldbook.ai;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** The connection to Ollama for answers and for vectors. */
public final class OllamaConnection {

	/** Ollama is near. When it does not run, nobody should wait for it. */
	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);

	private OllamaConnection() {
	}

	/** @param timeout the longest time for an answer */
	public static OllamaApi to(String url, Duration timeout) {
		JdkClientHttpRequestFactory http = new JdkClientHttpRequestFactory(
				HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(CONNECT_TIMEOUT).build());
		http.setReadTimeout(timeout);
		return OllamaApi.builder().baseUrl(url).restClientBuilder(RestClient.builder().requestFactory(http)).build();
	}
}
