package com.oldbook.mail;

/** An email, once for programs that show HTML and once as plain text. EmailBuilder creates both. */
public record EmailText(String subject, String html, String plain) {
}
