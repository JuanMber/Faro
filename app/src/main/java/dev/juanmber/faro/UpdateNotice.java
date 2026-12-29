package dev.juanmber.faro;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/** Foreground-only policy, called on the main thread. */
final class UpdateNotice {
    private static final long INTERVAL = TimeUnit.MINUTES.toMillis(5);
    private long nextCheck;
    private boolean checking;
    private String dismissed;
    private UpdateClient.Release available;

    void resume() {
        nextCheck = 0;
    }

    boolean begin(long now) {
        if (checking || now < nextCheck) return false;
        checking = true;
        nextCheck = now + INTERVAL;
        return true;
    }

    void complete(UpdateClient.Release result, String installed) {
        checking = false;
        if (result == null) return;
        try {
            available = UpdateClient.newer(result.version, installed) ? result : null;
        } catch (IOException ignored) {
            // A failed automatic check must not interrupt local transfers.
        }
    }

    UpdateClient.Release visible() {
        return available != null && !available.version.equals(dismissed) ? available : null;
    }

    void dismiss() {
        if (available != null) dismissed = available.version;
    }

    void leave() {
        dismissed = null;
    }
}
