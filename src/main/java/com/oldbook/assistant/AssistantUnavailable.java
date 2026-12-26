package com.oldbook.assistant;

/** OpenAI was not called, or did not give a usable answer. The rest of the site carries on. */
class AssistantUnavailable extends RuntimeException {

	enum Reason {
		OFF, BUDGET_SPENT, BUSY,
		/** The service did not work: worth trying again soon. */
		FAILED,
		/** The service works but does not accept this content. */
		REFUSED
	}

	private final Reason reason;

	AssistantUnavailable(Reason reason, String detail) {
		super(reason + ": " + detail);
		this.reason = reason;
	}

	Reason reason() {
		return reason;
	}
}
