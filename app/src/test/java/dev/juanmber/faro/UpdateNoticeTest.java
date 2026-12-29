package dev.juanmber.faro;

import org.junit.Test;
import static org.junit.Assert.*;

public class UpdateNoticeTest {
    private final UpdateNotice notice = new UpdateNotice();

    private UpdateClient.Release release(String version) throws Exception {
        return UpdateClient.parse("{\"version\":\"" + version + "\",\"size\":100,\"sha256\":\""
                + "a".repeat(64) + "\"}");
    }

    @Test public void checksOnReturnAndEveryFiveMinutesWithoutOverlap() {
        assertTrue(notice.begin(100));
        notice.resume();
        assertFalse(notice.begin(110));
        notice.complete(null, "1.3.0");
        assertTrue(notice.begin(120));
        notice.complete(null, "1.3.0");
        assertFalse(notice.begin(300119));
        assertTrue(notice.begin(300120));
        notice.complete(null, "1.3.0");
        notice.resume();
        assertTrue(notice.begin(300140));
    }

    @Test public void dismissUntilReopeningOrNewerVersion() throws Exception {
        notice.complete(release("1.4.0"), "1.3.0");
        assertEquals("1.4.0",notice.visible().version);
        notice.dismiss();
        notice.complete(release("1.4.0"), "1.3.0");
        assertNull(notice.visible());
        notice.leave();
        assertNotNull(notice.visible());
        notice.dismiss();
        notice.complete(release("1.4.1"), "1.3.0");
        assertEquals("1.4.1",notice.visible().version);
    }

    @Test public void currentOlderOrUnavailableDoNotTriggerNotice() throws Exception {
        notice.complete(null, "1.3.0");
        assertNull(notice.visible());
        notice.complete(release("1.2.0"), "1.3.0");
        assertNull(notice.visible());
        notice.complete(release("1.3.0"), "1.3.0");
        assertNull(notice.visible());
    }
}
