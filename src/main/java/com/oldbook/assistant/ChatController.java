package com.oldbook.assistant;

import java.util.List;

import com.oldbook.assistant.Assistant.Outcome;
import com.oldbook.assistant.Assistant.Reply;
import com.oldbook.assistant.Assistant.Suggestion;
import com.oldbook.assistant.OpenAi.Message;
import com.oldbook.common.AddressFingerprint;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The chat API. The conversation lives in the reader's browser tab and comes along with each question. */
@RestController
@RequestMapping("/api/chat")
class ChatController {

	static final String COOKIE = "chat";

	record Earlier(@NotNull @Pattern(regexp = "user|assistant", message = "Vai trò không hợp lệ.") String role,
			@NotNull @Size(max = 2000, message = "Tin nhắn trước quá dài.") String text) {
	}

	record Question(
			@NotBlank(message = "Vui lòng nhập câu hỏi.")
			@Size(max = 500, message = "Câu hỏi dài tối đa 500 ký tự.") String message,
			@Size(max = 6, message = "Chỉ gửi tối đa 6 tin nhắn trước.") List<@Valid @NotNull Earlier> history) {
	}

	record Status(boolean available) {
	}

	private final Assistant assistant;
	private final BookFinder finder;
	private final ChatLimits limits;
	private final AiBudget budget;
	private final AddressFingerprint fingerprint;
	private final AssistantProperties settings;

	ChatController(Assistant assistant, BookFinder finder, ChatLimits limits, AiBudget budget,
			AddressFingerprint fingerprint, AssistantProperties settings) {
		this.assistant = assistant;
		this.finder = finder;
		this.limits = limits;
		this.budget = budget;
		this.fingerprint = fingerprint;
		this.settings = settings;
	}

	@GetMapping("/status")
	Status status() {
		return new Status(settings.ready());
	}

	@PostMapping
	ResponseEntity<Reply> ask(@Valid @RequestBody Question question,
			@CookieValue(name = COOKIE, required = false) String cookie, HttpServletRequest request) {
		if (!settings.ready()) {
			return ResponseEntity.ok(withoutAi(Outcome.UNAVAILABLE, "Trợ lý tìm sách đang tạm nghỉ.", question));
		}
		String session = limits.session(cookie);
		Reply reply = switch (limits.tryQuestion(session, fingerprint.of(request.getRemoteAddr()))) {
			case OK -> answer(question);
			case TOO_FAST -> withoutAi(Outcome.LIMITED, "Bạn hỏi hơi nhanh. Vui lòng đợi một phút rồi hỏi tiếp.", question);
			case SESSION_USED_UP -> withoutAi(Outcome.LIMITED,
					"Bạn đã dùng hết số câu hỏi của cuộc trò chuyện này. Mời bạn quay lại vào ngày mai.", question);
			case DAY_USED_UP -> withoutAi(Outcome.LIMITED,
					"Hôm nay mạng của bạn đã dùng hết số câu hỏi. Mời bạn quay lại vào ngày mai.", question);
		};
		ResponseCookie sessionCookie = ResponseCookie.from(COOKIE, session).httpOnly(true).secure(request.isSecure())
				.sameSite("Lax").path("/api/chat").maxAge(ChatLimits.DAY).build();
		return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, sessionCookie.toString()).body(reply);
	}

	private Reply answer(Question question) {
		budget.recordQuestion();
		try {
			List<Message> history = question.history() == null ? List.of()
					: question.history().stream().map(earlier -> new Message(earlier.role(), earlier.text())).toList();
			return assistant.answer(question.message(), history);
		}
		catch (AssistantUnavailable ex) {
			return switch (ex.reason()) {
				case BUDGET_SPENT -> withoutAi(Outcome.LIMITED, "Trợ lý đã dùng hết lượt của tháng này.", question);
				case BUSY -> withoutAi(Outcome.LIMITED, "Nhiều người đang hỏi cùng lúc. Vui lòng thử lại sau ít giây.", question);
				default -> withoutAi(Outcome.UNAVAILABLE, "Trợ lý chưa trả lời được lúc này.", question);
			};
		}
	}

	/** The reason, plus whatever ordinary search finds. */
	private Reply withoutAi(Outcome outcome, String reason, Question question) {
		List<Suggestion> books = finder.byWords(question.message()).stream().map(book -> new Suggestion(book, null)).toList();
		String more = books.isEmpty() ? " Bạn có thể dùng ô tìm sách trên trang chủ." : " Đây là vài cuốn khớp với từ khóa của bạn:";
		return new Reply(outcome, reason + more, books);
	}
}
