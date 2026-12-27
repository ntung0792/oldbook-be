package com.oldbook.common;

import org.springframework.boot.ApplicationRunner;

/** A task that is run from the command line with --command=name instead of starting the server. */
public interface Command extends ApplicationRunner {
}
