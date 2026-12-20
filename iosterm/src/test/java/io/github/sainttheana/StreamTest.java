package io.github.sainttheana;

import java.io.ByteArrayInputStream;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import static org.junit.Assert.*;

public class StreamTest {
    @Test(timeout=3000) public void longSubmitDoesNotRequireAConcurrentReader() throws Exception {
        TerminalInputStream in = new TerminalInputStream();
        byte[] data = new byte[65537];
        for (int i = 0; i < data.length; i++) data[i] = (byte) i;
        in.wrap(new byte[]{(byte)255});
        in.wrap(data);
        in.wrap(new byte[]{17});
        assertEquals(255, in.read());
        byte[] result = new byte[data.length];
        assertEquals(result.length, in.read(result));
        assertArrayEquals(data, result);
        in.close();
        assertEquals(17, in.read());
        assertEquals(-1, in.read(result));
        assertEquals(0, in.read(result, 1, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> in.read(result, -1, 0));
    }

    @Test(timeout=3000) public void closeReleasesABlockedReader() throws Exception {
        TerminalInputStream in = new TerminalInputStream();
        CountDownLatch started = new CountDownLatch(1);
        FutureTask<Integer> call = new FutureTask<>(() -> { started.countDown(); return in.read(); });
        Thread reader = new Thread(call);
        reader.setDaemon(true);
        reader.start();
        assertTrue(started.await(1, TimeUnit.SECONDS));
        in.close();
        assertEquals(Integer.valueOf(-1), call.get(1, TimeUnit.SECONDS));
    }

    @Test(timeout=3000) public void interruptedReadDoesNotConsumeTheNextCommand() throws Exception {
        TerminalInputStream in = new TerminalInputStream();
        FutureTask<Boolean> call = new FutureTask<>(() -> {
            try { in.read(); return false; }
            catch (InterruptedIOException ex) { return Thread.currentThread().isInterrupted(); }
        });
        Thread reader = new Thread(call);
        reader.setDaemon(true);
        reader.start();
        reader.interrupt();
        assertTrue(call.get(1, TimeUnit.SECONDS));
        in.wrap(new byte[]{72});
        assertEquals(72, in.read());
    }

    @Test(timeout=3000) public void callbacksCanUnregisterAndHiddenInputSkipsObservers() throws Exception {
        List<String> events = new ArrayList<>();
        InputDistributor.InputReader once = new InputDistributor.InputReader() {
            @Override public void read(String s) {
                events.add("once-" + s);
                InputDistributor.unregister(this);
            }
        };
        InputDistributor.InputReader observer = s -> events.add("observe-" + s);
        InputDistributor.InputReader first = s -> events.add("first-" + s);
        InputDistributor.InputReader last = s -> events.add("last-" + s);
        InputDistributor.registerAlways(once);
        InputDistributor.registerAlways(observer);
        InputDistributor.registerLowPriority(last);
        InputDistributor.registerHighPriority(first);
        try {
            TerminalInputStream stream = new TerminalInputStream();
            stream.wrap("one\n".getBytes());
            stream.submit("hidden\n".getBytes(), true);
            stream.wrap("two\n".getBytes());
            stream.close();
            InputDistributor distributor = new InputDistributor(stream);
            distributor.start();
            distributor.join(1200);
            assertFalse(distributor.isAlive());
            assertEquals(Arrays.asList("once-one","observe-one","first-one","first-hidden",
                    "observe-two","first-two"), events);
            InputDistributor.unregister(first);
            new InputDistributor(new ByteArrayInputStream("tail".getBytes())).run();
            assertEquals("last-tail", events.get(events.size() - 1));
        } finally {
            InputDistributor.unregister(once);
            InputDistributor.unregister(observer);
            InputDistributor.unregister(first);
            InputDistributor.unregister(last);
        }
    }

    @Test public void historyIsBoundedAndRetainsNewestWhenShrunk() {
        Text text = new Text(3);
        assertTrue(text.getLines(-1, 1).isEmpty());
        for (int i = 0; i < 30; i++) text.appendLine("" + i);
        assertEquals(Arrays.asList("28", "29"), text.getLastLines(2));
        text.setMaxContentSize(1);
        assertEquals(Arrays.asList("29"), text.getLastLines(100));
        text.setMaxContentSize(0);
        text.appendLine("ignored");
        assertTrue(text.getLastLines(1).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> text.setMaxContentSize(-1));
    }
}
