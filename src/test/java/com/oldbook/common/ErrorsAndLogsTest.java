package com.oldbook.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.oldbook.IntegrationTest;
import jakarta.servlet.http.Cookie;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@IntegrationTest
@Import(ErrorsAndLogsTest.SampleController.class)
@ExtendWith(OutputCaptureExtension.class)
class ErrorsAndLogsTest {

	@Autowired
	MockMvc mvc;

	@Test
	void namesEveryInvalidField() throws Exception {
		mvc.perform(post("/api/sample").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"\",\"note\":\"too long\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_INPUT"))
				.andExpect(jsonPath("$.fields[?(@.field=='name')].code").value("REQUIRED"))
				.andExpect(jsonPath("$.fields[?(@.field=='note')].code").value("LENGTH"));
	}

	@Test
	void namesAnInvalidParameter() throws Exception {
		mvc.perform(get("/api/sample/x").param("page", "99"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_INPUT"))
				.andExpect(jsonPath("$.fields[0].field").value("page"))
				.andExpect(jsonPath("$.fields[0].code").value("RANGE"));
	}

	@Test
	void usesTheSameFormatForOtherErrors() throws Exception {
		mvc.perform(post("/api/sample").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("not json"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
		mvc.perform(get("/api/unknown"))
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		mvc.perform(get("/api/sample/refused"))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SAMPLE_REFUSED"));
	}

	@Test
	void hidesTheDetailsOfUnexpectedErrors(CapturedOutput output) throws Exception {
		mvc.perform(get("/api/sample/database"))
				.andExpect(status().isInternalServerError())
				.andExpect(content().json("{\"code\":\"INTERNAL_ERROR\",\"fields\":[]}"));
		assertThat(output).contains("Unexpected error").doesNotContain("0900000123");
	}

	@Test
	void logsTheRouteButNothingPersonal(CapturedOutput output) throws Exception {
		mvc.perform(get("/api/sample/SECRET-CODE").param("q", "secret-search")
				.cookie(new Cookie("visitor", "secret-cookie"))
				.with(request -> {
					request.setRemoteAddr("203.0.113.7");
					return request;
				}));
		mvc.perform(post("/api/sample").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"secret-name\",\"note\":\"secret-note\"}"));
		assertThat(output).contains("GET /api/sample/{code} 200")
				.doesNotContainIgnoringCase("secret")
				.doesNotContain("203.0.113.7");
	}

	record Sample(@NotBlank String name, @Size(max = 5) String note) {
	}

	@TestConfiguration
	@RestController
	static class SampleController {

		@Autowired
		JdbcClient jdbc;

		@PostMapping("/api/sample")
		void save(@Valid @RequestBody Sample sample) {
		}

		@GetMapping("/api/sample/{code}")
		void read(@PathVariable String code, @RequestParam(defaultValue = "1") @Max(10) int page) {
			if (code.equals("refused")) {
				throw new ApiException(HttpStatus.CONFLICT, "SAMPLE_REFUSED");
			}
			if (code.equals("database")) {
				jdbc.sql("SELECT CAST('phone 0900000123' AS integer)").query(Integer.class).single();
			}
		}
	}
}
