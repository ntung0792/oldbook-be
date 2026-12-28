package com.oldbook.customer;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.oldbook.IntegrationTest;
import com.oldbook.mail.EmailText;
import com.oldbook.mail.Mailer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.MailSendException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** A customer who forgot the password gets a link by email. */
@IntegrationTest
@TestPropertySource(properties = { "MAIL_HOST=localhost", "MAIL_FROM=tiem@example.com",
		"STORE_URL=https://books.example.com/", "mail.check-every=PT1H" })
class PasswordResetTest {

	private static final String PHONE = "0900000123";
	private static final String EMAIL = "mau@example.com";
	private static final String PASSWORD = "sách cũ hay";
	private static final String NEW_PASSWORD = "mùa thu hà nội";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PasswordResets resets;

	@Autowired
	CustomerService customers;

	@MockitoBean
	Mailer mailer;

	Cookie session;

	@BeforeEach
	void prepare() throws Exception {
		clear();
		session = send(post("/api/customer/account"), """
				{"name":"Nguyễn Thị Mẫu","phone":"%s","email":"%s","nickname":"mot.sach","password":"%s"}"""
				.formatted(PHONE, EMAIL, PASSWORD)).andExpect(status().isCreated()).andReturn().getResponse()
				.getCookie("customer-access");
		jdbc.sql("DELETE FROM email_verification").update();
		jdbc.sql("UPDATE customer SET account_email = :email, verified_email = :email").param("email", EMAIL).update();
		forgetAttempts();
	}

	@AfterEach
	void clear() {
		forgetAttempts();
		jdbc.sql("DELETE FROM customer").update();
	}

	@Test
	void changesThePasswordWithTheLinkOnce() throws Exception {
		for (int i = 0; i < 20; i++) {
			customers.find(SignInName.of(PHONE)).ifPresent(id -> jdbc
					.sql("INSERT INTO attempt (kind, visitor_id) VALUES ('CUSTOMER_PHONE', :account)")
					.param("account", customers.attemptsFor(Optional.of(id), SignInName.of(PHONE))).update());
		}
		signIn(PASSWORD).andExpect(status().isTooManyRequests());

		request("mot.sach").andExpect(status().isNoContent());
		verify(mailer, never()).send(any(), any(), any());
		EmailText email = sent();
		assertThat(email.subject()).isEqualTo("Đặt lại mật khẩu");
		assertThat(email.plain()).contains("https://books.example.com/dat-lai-mat-khau#", "30 phút")
				.doesNotContain(PHONE, EMAIL, "Mẫu", "mot.sach");
		String token = token(email);
		assertThat(jdbc.sql("SELECT to_jsonb(r)::text FROM password_reset r").query(String.class).single())
				.doesNotContain(token);

		use(token, "12345678").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("newPassword"));
		use(token, NEW_PASSWORD).andExpect(status().isNoContent());
		mvc.perform(get("/api/customer/account").cookie(session)).andExpect(status().isUnauthorized());
		signIn(PASSWORD).andExpect(status().isUnauthorized());
		signIn(NEW_PASSWORD).andExpect(status().isOk());
		expectExpired(token);
	}

	@Test
	void givesTheSameAnswerForEveryName() throws Exception {
		for (String name : List.of("nobody", "0900000999", "other@example.com")) {
			request(name).andExpect(status().isNoContent());
		}
		jdbc.sql("UPDATE customer SET account_email = NULL").update();
		request(PHONE).andExpect(status().isNoContent());
		resets.sendWaiting();
		verify(mailer, never()).send(any(), any(), any());
		request(" ").andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields[0].field").value("login"));
	}

	/** The other address was not verified. Google's address was. */
	@Test
	void usesGooglesAddressWhenTheOtherIsNotVerified() throws Exception {
		jdbc.sql("UPDATE customer SET verified_email = NULL").update();
		jdbc.sql("""
				INSERT INTO external_identity (provider, subject, customer_id, email)
				SELECT 'GOOGLE', '111', id, 'google@example.com' FROM customer
				""").update();
		request(EMAIL).andExpect(status().isNoContent());
		resets.sendWaiting();
		verify(mailer).send(eq("google@example.com"), any(), any());
	}

	@Test
	void replacesAnEarlierLinkAndEndsAfterThirtyMinutes() throws Exception {
		request(PHONE);
		String first = token(sent());
		request(EMAIL);
		expectExpired(first);
		String second = token(sent());
		expectExpired(first);
		jdbc.sql("UPDATE password_reset SET valid_until = now()").update();
		expectExpired(second);
	}

	@Test
	void endsWhenTheAccountChanges() throws Exception {
		request(PHONE);
		String token = token(sent());
		send(put("/api/customer/names").cookie(session),
				"{\"email\":\"new@example.com\",\"currentPassword\":\"%s\"}".formatted(PASSWORD))
				.andExpect(status().isNoContent());
		expectExpired(token);

		request(PHONE);
		token = token(sent());
		customers.createTemporaryPassword(id());
		expectExpired(token);
	}

	/** Then only the owner can help. */
	@Test
	void sendsNoLinkForADisabledAccountOrATemporaryPassword() throws Exception {
		request(PHONE);
		String token = token(sent());
		customers.setDisabled(id(), true);
		expectExpired(token);
		request(PHONE);
		resets.sendWaiting();
		customers.setDisabled(id(), false);
		customers.createTemporaryPassword(id());
		request(PHONE);
		resets.sendWaiting();
		verify(mailer, never()).send(any(), any(), any());
	}

	@Test
	void saysToUseGoogleWhenThereIsNoPassword() throws Exception {
		jdbc.sql("UPDATE customer SET phone = NULL, password_hash = NULL").update();
		jdbc.sql("""
				INSERT INTO external_identity (provider, subject, customer_id, email)
				SELECT 'GOOGLE', '111', id, 'google@example.com' FROM customer
				""").update();
		request("mot.sach");
		assertThat(sent().plain()).contains("bằng Google", "https://books.example.com/dang-nhap")
				.doesNotContain("dat-lai-mat-khau");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void triesAgainForThirtyMinutesAndKeepsSecretsOutOfTheLogs(CapturedOutput output) throws Exception {
		doThrow(new MailSendException("to " + EMAIL)).when(mailer).send(any(), any(), any());
		request(PHONE);
		String lost = token(sent());
		doNothing().when(mailer).send(any(), any(), any());
		jdbc.sql("UPDATE password_reset SET next_attempt_at = now()").update();
		String token = token(sent());
		expectExpired(lost);
		use(token, NEW_PASSWORD).andExpect(status().isNoContent());
		assertThat(output).contains("was not sent: MailSendException").doesNotContain(EMAIL, lost, token);

		request(PHONE);
		jdbc.sql("UPDATE password_reset SET created_at = now() - interval '31 minutes'").update();
		resets.sendWaiting();
		verify(mailer, never()).send(any(), any(), any());
		assertThat(jdbc.sql("SELECT count(*) FROM password_reset").query(Integer.class).single()).isZero();
	}

	@Test
	void limitsRequestsForEachVisitorAndEachAccount() throws Exception {
		for (int i = 0; i < 3; i++) {
			request(i == 0 ? PHONE : EMAIL, "192.0.2." + i).andExpect(status().isNoContent());
		}
		request("mot.sach", "192.0.2.9").andExpect(status().isTooManyRequests());
		for (int i = 0; i < 5; i++) {
			request("nobody" + i, "192.0.2.10").andExpect(status().isNoContent());
		}
		request("somebody", "192.0.2.10").andExpect(status().isTooManyRequests());
	}

	private void forgetAttempts() {
		jdbc.sql("DELETE FROM attempt").update();
	}

	private long id() {
		return jdbc.sql("SELECT id FROM customer").query(Long.class).single();
	}

	/** Sends what is waiting, and returns the email. The next call starts from the beginning. */
	private EmailText sent() throws Exception {
		resets.sendWaiting();
		ArgumentCaptor<EmailText> email = ArgumentCaptor.forClass(EmailText.class);
		verify(mailer).send(any(), eq(storeName()), email.capture());
		reset(mailer);
		return email.getValue();
	}

	private String storeName() {
		return jdbc.sql("SELECT name FROM store_setting").query(String.class).single();
	}

	private static String token(EmailText email) {
		Matcher link = Pattern.compile("dat-lai-mat-khau#([\\w-]{43})\\s").matcher(email.plain());
		assertThat(link.find()).isTrue();
		return link.group(1);
	}

	private void expectExpired(String token) throws Exception {
		use(token, "another password").andExpect(status().isGone())
				.andExpect(jsonPath("$.code").value("RESET_LINK_EXPIRED"));
	}

	private ResultActions request(String name) throws Exception {
		forgetAttempts();
		return request(name, "192.0.2.1");
	}

	private ResultActions request(String name, String visitor) throws Exception {
		return send(post("/api/customer/password-reset").with(request -> {
			request.setRemoteAddr(visitor);
			return request;
		}), "{\"login\":\"%s\"}".formatted(name));
	}

	private ResultActions use(String token, String password) throws Exception {
		return send(put("/api/customer/password-reset"),
				"{\"token\":\"%s\",\"newPassword\":\"%s\"}".formatted(token, password));
	}

	private ResultActions signIn(String password) throws Exception {
		return send(post("/api/customer/session"), "{\"login\":\"%s\",\"password\":\"%s\"}".formatted(PHONE, password));
	}

	private ResultActions send(MockHttpServletRequestBuilder request, String json) throws Exception {
		return mvc.perform(request.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
	}
}
