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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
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

/** A customer proves with a link by email that an address is theirs. Only then can it be used to reset the password. */
@IntegrationTest
@TestPropertySource(properties = { "MAIL_HOST=localhost", "MAIL_FROM=tiem@example.com",
		"STORE_URL=https://books.example.com/", "mail.check-every=PT1H" })
class EmailVerificationTest {

	private static final String PHONE = "0900000123";
	private static final String OTHER_PHONE = "0900000456";
	private static final String EMAIL = "mau@example.com";
	private static final String NEW_EMAIL = "moi@example.com";
	private static final String PASSWORD = "sách cũ hay";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	EmailVerifications verifications;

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
		session = register(PHONE, EMAIL);
	}

	@AfterEach
	void clear() {
		forgetAttempts();
		jdbc.sql("DELETE FROM customer").update();
	}

	@Test
	void verifiesTheAddressOfANewAccountOnce() throws Exception {
		expectAccount(session, null, false, EMAIL);
		signIn(EMAIL).andExpect(status().isUnauthorized());
		verify(mailer, never()).send(any(), any(), any());

		EmailText email = sentTo(EMAIL);
		assertThat(email.subject()).isEqualTo("Xác nhận địa chỉ email");
		assertThat(email.plain()).contains("https://books.example.com/xac-nhan-email#", "24 giờ")
				.doesNotContain(PHONE, EMAIL, "Mẫu");
		String token = token(email);
		assertThat(jdbc.sql("SELECT to_jsonb(v)::text FROM email_verification v").query(String.class).single())
				.doesNotContain(token);

		String before = otherColumns();
		use(session, token).andExpect(status().isNoContent());
		expectAccount(session, EMAIL, true, null);
		assertThat(otherColumns()).as("nothing else changes").isEqualTo(before);
		signIn(EMAIL).andExpect(status().isOk());
		expectExpired(session, token);
		expectAccount(session, EMAIL, true, null);
	}

	/** Otherwise the owner of a mistyped address could verify it, and then reset the password. */
	@Test
	void needsTheAccountAndNotOnlyTheEmail() throws Exception {
		String token = token(sentTo(EMAIL));
		send(put("/api/customer/email-verification"), tokenInput(token)).andExpect(status().isUnauthorized());
		expectExpired(register(OTHER_PHONE, null), token);
		use(session, token).andExpect(status().isNoContent());
	}

	@Test
	void sendsNoLinkForANewPasswordToAnUnverifiedAddress() throws Exception {
		for (String name : List.of(PHONE, EMAIL)) {
			askForReset(name);
		}
		resets.sendWaiting();
		verify(mailer, never()).send(any(), any(), any());

		use(session, token(sentTo(EMAIL)));
		askForReset(EMAIL);
		resets.sendWaiting();
		verify(mailer).send(eq(EMAIL), any(), any());
	}

	@Test
	void keepsTheVerifiedAddressUntilTheNewOneIsVerified() throws Exception {
		use(session, token(sentTo(EMAIL)));
		changeEmail(NEW_EMAIL).andExpect(status().isNoContent());
		expectAccount(session, EMAIL, true, NEW_EMAIL);
		signIn(EMAIL).andExpect(status().isOk());
		signIn(NEW_EMAIL).andExpect(status().isUnauthorized());
		String token = token(sentTo(NEW_EMAIL));

		askForReset(PHONE);
		resets.sendWaiting();
		verify(mailer).send(eq(EMAIL), any(), any());
		use(session, token).andExpect(status().isNoContent());
		expectAccount(session, NEW_EMAIL, true, null);
		assertThat(jdbc.sql("SELECT count(*) FROM password_reset").query(Integer.class).single())
				.as("the link to the old address stops working").isZero();
		signIn(EMAIL).andExpect(status().isUnauthorized());
	}

	@Test
	void letsTheCustomerChangeTheirMind() throws Exception {
		use(session, token(sentTo(EMAIL)));
		changeEmail(NEW_EMAIL);
		String first = token(sentTo(NEW_EMAIL));
		// The same address again changes nothing, for example when only the nickname is new.
		changeEmail(NEW_EMAIL);
		verifications.sendWaiting();
		verify(mailer, never()).send(any(), any(), any());

		changeEmail(EMAIL).andExpect(status().isNoContent());
		expectAccount(session, EMAIL, true, null);
		expectExpired(session, first);

		changeEmail(NEW_EMAIL);
		changeEmail(null).andExpect(status().isNoContent());
		expectAccount(session, null, false, null);
	}

	@Test
	void sendsAgainAndEndsTheEarlierLink() throws Exception {
		String first = token(sentTo(EMAIL));
		sendAgain(session).andExpect(status().isNoContent());
		expectExpired(session, first);
		String second = token(sentTo(EMAIL));
		jdbc.sql("UPDATE email_verification SET valid_until = now()").update();
		expectExpired(session, second);
		expectAccount(session, null, false, EMAIL);

		sendAgain(session);
		use(session, token(sentTo(EMAIL))).andExpect(status().isNoContent());
		sendAgain(session).andExpect(status().isNoContent());
		verifications.sendWaiting();
		verify(mailer, never()).send(any(), any(), any());
	}

	/** Addresses from before this check stay, but count only after the customer verifies them. */
	@Test
	void verifiesAnAddressThatWasSavedBefore() throws Exception {
		jdbc.sql("DELETE FROM email_verification").update();
		jdbc.sql("UPDATE customer SET account_email = :email").param("email", EMAIL).update();
		expectAccount(session, EMAIL, false, null);
		signIn(EMAIL).andExpect(status().isOk());
		askForReset(EMAIL);
		resets.sendWaiting();
		verify(mailer, never()).send(any(), any(), any());

		sendAgain(session).andExpect(status().isNoContent());
		signIn(EMAIL).andExpect(status().isOk());
		use(session, token(sentTo(EMAIL))).andExpect(status().isNoContent());
		expectAccount(session, EMAIL, true, null);
	}

	/** After going back to an older server, which knows nothing about verified addresses. */
	@Test
	void doesNotTrustAnAddressThatAnOlderServerChanged() throws Exception {
		use(session, token(sentTo(EMAIL)));
		jdbc.sql("UPDATE customer SET account_email = 'older@example.com'").update();
		expectAccount(session, "older@example.com", false, null);
		assertThat(customers.emailForReset(id(PHONE))).isEmpty();
	}

	@Test
	void neverVerifiesAnAddressOfAnotherAccount() throws Exception {
		use(session, token(sentTo(EMAIL)));
		// The answer does not reveal the other account. Only the email does.
		Cookie other = register(OTHER_PHONE, "MAU@example.com");
		expectAccount(other, null, false, EMAIL);
		EmailText email = sentTo(EMAIL);
		assertThat(email.plain()).contains("đã thuộc về một tài khoản").doesNotContain("xac-nhan-email");

		Cookie third = register("0900000789", "google@example.com");
		jdbc.sql("""
				INSERT INTO external_identity (provider, subject, customer_id, email)
				VALUES ('GOOGLE', '111', :id, 'Google@example.com')
				""").param("id", id(OTHER_PHONE)).update();
		assertThat(sentTo("google@example.com").plain()).doesNotContain("xac-nhan-email");
		expectAccount(third, null, false, "google@example.com");
	}

	@Test
	void givesTheAddressToTheFirstAccountThatVerifiesIt() throws Exception {
		String first = token(sentTo(EMAIL));
		Cookie other = register(OTHER_PHONE, EMAIL);
		String second = token(sentTo(EMAIL));
		use(other, second).andExpect(status().isNoContent());
		use(session, first).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
		expectAccount(session, null, false, EMAIL);
		expectAccount(other, EMAIL, true, null);
	}

	@Test
	void refusesADisabledAccountAndATemporaryPassword() throws Exception {
		String token = token(sentTo(EMAIL));
		customers.setDisabled(id(PHONE), true);
		use(session, token).andExpect(status().isUnauthorized());
		customers.setDisabled(id(PHONE), false);
		String temporary = customers.createTemporaryPassword(id(PHONE)).password();
		Cookie limited = send(post("/api/customer/session"),
				"{\"login\":\"%s\",\"password\":\"%s\"}".formatted(PHONE, temporary)).andExpect(status().isOk())
				.andReturn().getResponse().getCookie("customer-access");
		use(limited, token).andExpect(status().isUnauthorized());
		sendAgain(limited).andExpect(status().isUnauthorized());
		expectNotVerified();
	}

	@Test
	void limitsEmailsAndWrongLinks() throws Exception {
		forgetAttempts();
		for (int i = 0; i < 5; i++) {
			sendAgain(session).andExpect(status().isNoContent());
		}
		sendAgain(session).andExpect(status().isTooManyRequests());
		// Another account cannot fill the same mailbox either.
		jdbc.sql("DELETE FROM attempt WHERE kind = 'EMAIL_VERIFICATION'").update();
		send(post("/api/customer/account"), registration(OTHER_PHONE, EMAIL)).andExpect(status().isTooManyRequests());

		String token = token(sentTo(EMAIL));
		for (int i = 0; i < 10; i++) {
			expectExpired(session, "wrong" + i);
		}
		use(session, token).andExpect(status().isTooManyRequests());
	}

	@Test
	void needsTheCurrentPasswordToChangeTheAddress() throws Exception {
		send(put("/api/customer/names").cookie(session), """
				{"email":"%s","currentPassword":"wrong password"}""".formatted(NEW_EMAIL))
				.andExpect(status().isBadRequest());
		expectAccount(session, null, false, EMAIL);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void triesAgainForThirtyMinutesAndKeepsSecretsOutOfTheLogs(CapturedOutput output) throws Exception {
		doThrow(new MailSendException("to " + EMAIL)).when(mailer).send(any(), any(), any());
		String lost = token(sentTo(EMAIL));
		doNothing().when(mailer).send(any(), any(), any());
		jdbc.sql("UPDATE email_verification SET next_attempt_at = now()").update();
		String token = token(sentTo(EMAIL));
		expectExpired(session, lost);
		assertThat(output).contains("was not sent: MailSendException").doesNotContain(EMAIL, lost, token);

		sendAgain(session);
		jdbc.sql("UPDATE email_verification SET created_at = now() - interval '31 minutes'").update();
		verifications.sendWaiting();
		verify(mailer, never()).send(any(), any(), any());
		expectAccount(session, null, false, EMAIL);
	}

	/** An unverified address hears about orders, but a verified one comes first. */
	@Test
	void choosesTheAddressForOrders() throws Exception {
		assertThat(customers.email(id(PHONE))).contains(EMAIL);
		use(session, token(sentTo(EMAIL)));
		changeEmail(NEW_EMAIL);
		assertThat(customers.email(id(PHONE))).contains(EMAIL);
	}

	private Cookie register(String phone, String email) throws Exception {
		forgetAttempts();
		Cookie access = send(post("/api/customer/account"), registration(phone, email)).andExpect(status().isCreated())
				.andReturn().getResponse().getCookie("customer-access");
		forgetAttempts();
		return access;
	}

	private static String registration(String phone, String email) {
		return """
				{"name":"Nguyễn Thị Mẫu","phone":"%s","email":%s,"password":"%s"}"""
				.formatted(phone, text(email), PASSWORD);
	}

	private static String text(String value) {
		return value == null ? "null" : "\"" + value + "\"";
	}

	private void forgetAttempts() {
		jdbc.sql("DELETE FROM attempt").update();
	}

	private long id(String phone) {
		return jdbc.sql("SELECT id FROM customer WHERE phone = :phone").param("phone", phone).query(Long.class).single();
	}

	private String otherColumns() {
		return jdbc.sql("""
				SELECT (to_jsonb(c) - ARRAY['account_email', 'verified_email'])::text
				    || (SELECT jsonb_agg(l)::text FROM login l) FROM customer c
				""").query(String.class).single();
	}

	private void expectNotVerified() {
		assertThat(jdbc.sql("SELECT count(verified_email) FROM customer").query(Integer.class).single()).isZero();
	}

	private void expectAccount(Cookie access, String email, boolean verified, String pending) throws Exception {
		mvc.perform(get("/api/customer/account").cookie(access)).andExpect(status().isOk()).andExpect(content().json("""
				{"email":%s,"emailVerified":%s,"pendingEmail":%s}""".formatted(text(email), verified, text(pending))));
	}

	/** Sends what is waiting, and returns the only email. The next call starts from the beginning. */
	private EmailText sentTo(String address) throws Exception {
		verifications.sendWaiting();
		ArgumentCaptor<EmailText> email = ArgumentCaptor.forClass(EmailText.class);
		verify(mailer).send(eq(address), any(), email.capture());
		reset(mailer);
		return email.getValue();
	}

	private static String token(EmailText email) {
		Matcher link = Pattern.compile("xac-nhan-email#([\\w-]{43})\\s").matcher(email.plain());
		assertThat(link.find()).isTrue();
		return link.group(1);
	}

	private void expectExpired(Cookie access, String token) throws Exception {
		use(access, token).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("EMAIL_LINK_EXPIRED"));
	}

	private static String tokenInput(String token) {
		return "{\"token\":\"%s\"}".formatted(token);
	}

	private ResultActions use(Cookie access, String token) throws Exception {
		return send(put("/api/customer/email-verification").cookie(access), tokenInput(token));
	}

	private ResultActions sendAgain(Cookie access) throws Exception {
		return send(post("/api/customer/email-verification").cookie(access), "");
	}

	private ResultActions changeEmail(String email) throws Exception {
		forgetAttempts();
		return send(put("/api/customer/names").cookie(session),
				"{\"email\":%s,\"currentPassword\":\"%s\"}".formatted(text(email), PASSWORD));
	}

	private void askForReset(String name) throws Exception {
		forgetAttempts();
		send(post("/api/customer/password-reset"), "{\"login\":\"%s\"}".formatted(name))
				.andExpect(status().isNoContent()).andExpect(content().string(""));
	}

	private ResultActions signIn(String name) throws Exception {
		return send(post("/api/customer/session"), "{\"login\":\"%s\",\"password\":\"%s\"}".formatted(name, PASSWORD));
	}

	private ResultActions send(MockHttpServletRequestBuilder request, String json) throws Exception {
		return mvc.perform(request.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
	}
}
