package com.oldbook.mail;

import java.nio.charset.StandardCharsets;

import org.springframework.web.util.HtmlUtils;

/**
 * Adds every part to both versions of the text. Mail programs support only simple HTML with styles in it.
 * The colours are those of the website.
 *
 * @param <B> the class itself, so its own parts can follow the common ones
 */
public abstract class EmailBuilder<B extends EmailBuilder<B>> {

	protected static final String TEXT = "margin:0 0 18px;";
	private static final String SMALL = "margin:0 0 14px;font-size:14px;color:#5b6170;";

	protected final StringBuilder html = new StringBuilder();
	protected final StringBuilder plain = new StringBuilder();

	protected EmailBuilder(String storeName) {
		html.append("<p style=\"%sfont-size:19px;font-weight:bold;color:#75452f\">%s</p>".formatted(TEXT,
				escape(storeName)));
		plain.append(storeName).append("\n\n");
	}

	protected abstract B self();

	public B paragraph(String text) {
		return paragraph(TEXT, text);
	}

	public B small(String text) {
		return paragraph(SMALL, text);
	}

	private B paragraph(String style, String text) {
		html.append("<p style=\"%s\">%s</p>".formatted(style, escape(text)));
		plain.append(text).append("\n\n");
		return self();
	}

	public B button(String label, String url) {
		html.append(("<p style=\"%s\"><a href=\"%s\" style=\"display:inline-block;padding:12px 20px;background:#496044;"
				+ "color:#ffffff;font-weight:bold;text-decoration:none;border-radius:6px\">%s</a></p>")
				.formatted(TEXT, escape(url), label));
		plain.append(label).append(": ").append(url).append("\n\n");
		return self();
	}

	public EmailText build(String subject) {
		return new EmailText(subject, """
				<!DOCTYPE html>
				<html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width">
				<title>%s</title></head>
				<body style="margin:0;padding:16px;background:#f6f0e4">
				<div style="max-width:560px;margin:0 auto;padding:26px;background:#ffffff;border-radius:8px;\
				font-family:Arial,sans-serif;font-size:16px;line-height:1.5;color:#1a1d24">%s</div>
				</body></html>
				""".formatted(escape(subject), html), plain.toString().strip() + "\n");
	}

	protected static String escape(String text) {
		return HtmlUtils.htmlEscape(text, StandardCharsets.UTF_8.name());
	}
}
