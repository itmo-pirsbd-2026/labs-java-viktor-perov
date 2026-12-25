package org.lab.capacity.app;

/** Очередь нативного движка заполнена или исполнитель уже останавливается. */
public final class OverloadException extends RuntimeException {

    private final boolean shuttingDown;

    public OverloadException(String message, boolean shuttingDown) {
        super(message);
        this.shuttingDown = shuttingDown;
    }

    public boolean shuttingDown() {
        return shuttingDown;
    }
}
