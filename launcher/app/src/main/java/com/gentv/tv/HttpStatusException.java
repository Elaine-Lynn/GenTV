package com.gentv.tv;

import java.io.IOException;

/** Non-200 HTTP response carried through IO paths so telemetry distinguishes server/client status codes from local IO. */
final class HttpStatusException extends IOException {
    final int status;

    HttpStatusException(int status, String message) {
        super(message);
        this.status = status;
    }
}
