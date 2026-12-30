package com.oldbook.chat;

import java.util.List;

import com.oldbook.chat.EvaluationData.Question;

/** Any search that the evaluation can compare with others. */
public interface EvaluatedSearch {

	/**
	 * @param books ids of the found books, the best first
	 * @param policies the found parts of the policies, the best first
	 * @param context everything that the AI would read, without the conversation. Null when it is made of the results.
	 */
	record Found(List<Long> books, List<String> policies, String context) {
	}

	String name();

	/** Called before the questions of each catalogue. */
	void prepare(int size);

	Found find(Question question);
}
