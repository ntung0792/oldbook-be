package com.oldbook.sample;

import java.io.IOException;

import com.oldbook.common.Command;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Fills a new store with sample books for development and tests: --command=add-sample-data */
@Component
@ConditionalOnProperty(name = "command", havingValue = "add-sample-data")
class AddSampleDataCommand implements Command {

	private final SampleData sampleData;

	AddSampleDataCommand(SampleData sampleData) {
		this.sampleData = sampleData;
	}

	@Override
	public void run(ApplicationArguments arguments) throws IOException {
		sampleData.add();
		System.out.println("The store has sample books and test settings now.");
	}
}
