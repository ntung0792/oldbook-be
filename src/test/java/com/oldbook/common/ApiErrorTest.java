package com.oldbook.common;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class ApiErrorTest {

	private final MockMvcTester mvc = MockMvcTester.of(java.util.List.of(new Sample()),
			builder -> builder.setControllerAdvice(new ApiExceptionHandler()).build());

	@Test
	void invalidInputNamesTheFieldInVietnamese(CapturedOutput output) {
		var result = post("/sample", "{\"name\":\" \",\"year\":1}");
		assertThat(result).hasStatus(400).bodyJson().extractingPath("$.errors[0].message").isEqualTo("Vui lòng nhập tên.");
		assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("name");

		var wrongType = post("/sample", "{\"name\":\"bi-mat-123\",\"year\":\"abc\"}");
		assertThat(wrongType).hasStatus(400).bodyJson().extractingPath("$.errors[0].field").isEqualTo("year");
		assertThat(output).doesNotContain("bi-mat-123");
	}

	@Test
	void unexpectedErrorShowsOnlyACodeThatIsInTheLog(CapturedOutput output) throws Exception {
		var result = post("/fail", "{\"name\":\"bi-mat-123\",\"year\":1}");
		assertThat(result).hasStatus(500);
		String body = result.getResponse().getContentAsString();
		assertThat(body).doesNotContain("internal detail");
		String code = body.replaceAll("(?s).*\"code\":\"([0-9a-f]+)\".*", "$1");
		assertThat(output).contains("Unexpected error " + code).contains("internal detail").doesNotContain("bi-mat-123");
	}

	private org.springframework.test.web.servlet.assertj.MvcTestResult post(String uri, String json) {
		return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
	}

	record Input(@NotBlank(message = "Vui lòng nhập tên.") String name, int year) {
	}

	@RestController
	static class Sample {

		@PostMapping("/sample")
		void sample(@Valid @RequestBody Input input) {
		}

		@PostMapping("/fail")
		void fail(@RequestBody Input input) {
			throw new IllegalStateException("internal detail");
		}
	}
}
