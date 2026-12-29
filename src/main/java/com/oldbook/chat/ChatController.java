package com.oldbook.chat;

import java.util.List;

import com.oldbook.catalog.BookCard;
import com.oldbook.common.Text;
import com.oldbook.common.VisitorId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Visitors ask the AI assistant about books and the store. The conversation is kept only in their browser. */
@RestController
@RequestMapping("/api/chat")
class ChatController {

	static final int MAX_ANSWER = 2000;

	/** @param history the latest questions and answers, oldest first */
	record ChatInput(@NotNull @Size(max = 500) String question,
			@NotNull @Size(max = 4) List<@NotNull @Valid Turn> history) {

		ChatInput {
			question = Text.clean(question);
		}
	}

	/** @param bookIds the books shown with the answer */
	record Turn(@NotNull @Size(max = 500) String question, @NotNull @Size(max = MAX_ANSWER) String answer,
			@NotNull @Size(max = 5) List<@NotNull Long> bookIds) {
	}

	/** @param answer plain text */
	record ChatAnswer(@NotNull String answer, @NotNull List<BookCard> books) {
	}

	private final ChatService chat;
	private final VisitorId visitorId;

	ChatController(ChatService chat, VisitorId visitorId) {
		this.chat = chat;
		this.visitorId = visitorId;
	}

	@PostMapping
	ChatAnswer answer(@Valid @RequestBody ChatInput input, HttpServletRequest request) {
		return chat.answer(input, visitorId.of(request.getRemoteAddr()));
	}
}
