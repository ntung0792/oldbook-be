package com.oldbook.mail;

import java.nio.charset.StandardCharsets;
import java.util.Properties;

import com.oldbook.store.MailProperties;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/** Hands one email to the mail service. */
@Component
public class Mailer {

	private static final int IMPLICIT_ENCRYPTION_PORT = 465;

	private final JavaMailSenderImpl service = new JavaMailSenderImpl();
	private final MailProperties mail;

	public Mailer(MailProperties mail) {
		this.mail = mail;
		service.setHost(mail.host());
		service.setPort(mail.port());
		service.setDefaultEncoding(StandardCharsets.UTF_8.name());
		if (mail.needsSignIn()) {
			service.setUsername(mail.username());
			service.setPassword(mail.password());
		}
		Properties settings = service.getJavaMailProperties();
		settings.setProperty("mail.smtp.auth", String.valueOf(mail.needsSignIn()));
		settings.setProperty("mail.smtp.connectiontimeout", "10000");
		settings.setProperty("mail.smtp.timeout", "20000");
		settings.setProperty("mail.smtp.writetimeout", "20000");
		if (mail.encrypted()) {
			// Without encryption, or with a wrong certificate, nothing is sent.
			settings.setProperty("mail.smtp.ssl.checkserveridentity", "true");
			settings.setProperty(mail.port() == IMPLICIT_ENCRYPTION_PORT ? "mail.smtp.ssl.enable"
					: "mail.smtp.starttls.required", "true");
		}
	}

	/** Can take up to a minute when the mail service does not answer. Do not call this inside a transaction. */
	public void send(String to, String storeName, EmailText text) throws Exception {
		MimeMessage message = service.createMimeMessage();
		MimeMessageHelper email = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
		email.setTo(to);
		email.setFrom(new InternetAddress(mail.from(), storeName.replaceAll("\\p{Cntrl}", " "), "UTF-8"));
		email.setSubject(text.subject());
		email.setText(text.plain(), text.html());
		markAsAutomatic(message);
		service.send(message);
	}

	/** Keeps other programs from answering automatically, for example with holiday notices. */
	private static void markAsAutomatic(MimeMessage message) throws MessagingException {
		message.setHeader("Auto-Submitted", "auto-generated");
	}
}
