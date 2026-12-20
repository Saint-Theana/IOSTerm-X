package io.github.sainttheana;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.TextColor;
import com.googlecode.lanterna.terminal.virtual.DefaultVirtualTerminal;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScreenTest {
    private final AtomicInteger flushes = new AtomicInteger();
    private final DefaultVirtualTerminal terminal = new DefaultVirtualTerminal(new TerminalSize(40, 9)) {
        @Override public void flush() { super.flush(); flushes.incrementAndGet(); }
    };
    private FrameTerminalScreen screen;

    private void start() throws Exception {
        screen = new FrameTerminalScreen(terminal);
        screen.setCursorText("> ");
        screen.startScreen();
        paint();
    }

    @After public void stop() throws IOException {
        if (screen != null) screen.stopScreen();
    }

    private void paint() throws Exception {
        boolean done = screen.awaitRefresh(2500);
        if (screen.getLastFailure() != null) throw screen.getLastFailure();
        assertTrue("renderer timed out", done);
    }

    private String row(int y) {
        StringBuilder line = new StringBuilder();
        for (int x = 0; x < terminal.getTerminalSize().getColumns(); x++) {
            line.append(terminal.getCharacter(x, y).getCharacterString());
            if (terminal.getCharacter(x, y).isDoubleWidth()) x++;
        }
        return line.toString().trim();
    }

    @Test(timeout=3000) public void partialAndInvalidControlsAlwaysMakeProgress() {
        for (String end : new String[]{"\033", "\033[", "\033[3", "\033[12;", "\033]abc", "\033[?25l"}) {
            assertEquals(3, StringUtil.getDisplaySizeOfANSIString("abc" + end));
            assertEquals(Collections.singletonList("abc"), new StringContentParser("abc" + end, 3).parse());
        }
        assertEquals(Arrays.asList("a中b", "c文"), new StringContentParser("a中bc文", 4).parse());
        assertEquals(Collections.singletonList("?"), new StringContentParser("文", 1).parse());
        assertEquals(7, StringUtil.getDisplaySizeOfANSIString("\033[32ma中bc文\033[0m"));
        assertEquals(1, new StringContentParser("XYZ\033[0m", 3).parse().size());
    }

    @Test(timeout=6000) public void splitBytesAnsiAndCrLfSurviveFlush() throws Exception {
        start();
        TerminalPrintStream out = new TerminalPrintStream(screen);
        out.print("abc\033[3");
        paint();
        assertEquals("abc", row(0));
        for (byte b : "2m中文\033[0m".getBytes(Charset.defaultCharset())) { out.write(b); out.flush(); }
        out.write('\r');
        out.write('\n');
        out.printf("%s %d%n", "row", 2);
        out.print("\033[38;5;999mOK\033[0m");
        out.close();
        paint();
        assertEquals("abc中文", row(0));
        assertEquals(TextColor.ANSI.GREEN, terminal.getCharacter(3, 0).getForegroundColor());
        assertEquals("row 2", row(1));
        assertEquals("OK", row(2));
    }

    @Test(timeout=6000) public void coalescesBurstsAndPreservesEditingPosition() throws Exception {
        start();
        screen.wrap("echo 中ab");
        screen.goLeft();
        paint();
        int x = terminal.getCursorPosition().getColumn();
        assertEquals(10, x);
        int before = flushes.get();
        for (int i = 0; i < 100; i++) screen.println("log " + i);
        paint();
        assertTrue(flushes.get() - before < 100);
        assertEquals("log 92", row(0));
        assertEquals("log 99", row(7));
        assertEquals("> echo 中ab", row(8));
        assertEquals(x, terminal.getCursorPosition().getColumn());
        screen.append('X');
        assertEquals("echo 中aXb", screen.getInput());
        screen.wrap("a\uD83D\uDE00b");
        screen.goLeft();
        screen.delete();
        assertEquals("ab", screen.getInput());
        screen.goToStart();
        screen.deleteForward();
        assertEquals("b", screen.getInput());
    }

    @Test(timeout=6000) public void scrollFreezeResizeAndResumeWithNewLogs() throws Exception {
        start();
        screen.browse();
        assertFalse(screen.scrollLines(-1));
        for (int i = 0; i < 20; i++) screen.println("line " + i);
        screen.pageUp(1);
        paint();
        assertEquals("line 11", row(7));
        assertTrue(row(8).contains("BROWSE"));
        screen.println("line 20");
        screen.freeze();
        assertFalse(screen.scrollLines(1));
        terminal.setTerminalSize(new TerminalSize(35, 6));
        paint();
        assertEquals("line 11", row(4));
        assertTrue(row(5).contains("FROZEN"));
        screen.freeze();
        screen.pageDown(2);
        paint();
        assertEquals("line 20", row(4));
        screen.browse();
        screen.freeze();
        screen.println("line 21");
        terminal.setTerminalSize(new TerminalSize(30, 5));
        paint();
        assertEquals("line 20", row(3));
        screen.freeze();
        paint();
        assertEquals("line 21", row(3));
    }

    @Test(timeout=7000) public void longPromptAndTinyWindowsNeverCreateAnInvalidCursor() throws Exception {
        start();
        screen.setCursorText("\033[32m一个很长的提示符 > \033[0m");
        screen.wrap("long command 中文1234");
        screen.goLeft();
        for (int width : new int[]{1, 2, 5, 8, 30, 4, 120}) {
            terminal.setTerminalSize(new TerminalSize(width, width == 1 ? 1 : 3));
            paint();
            int x = terminal.getCursorPosition().getColumn();
            assertTrue("cursor " + x + " width " + width, x >= 0 && x < width);
        }
        assertEquals("long command 中文1234", screen.getInput());
    }

    @Test(timeout=12000) public void resizeAndLogWritersFinishAndLastFrameIsCorrect() throws Exception {
        start();
        terminal.addResizeListener(screen); // also exercise the old explicit registration path
        CountDownLatch go = new CountDownLatch(1);
        FutureTask<Void> output = new FutureTask<>(() -> {
            go.await();
            for (int i = 0; i < 6000; i++) {
                screen.println("log " + i);
                if (i % 100 == 0) Thread.sleep(1);
            }
            return null;
        });
        FutureTask<Void> resize = new FutureTask<>(() -> {
            go.await();
            for (int i = 0; i < 2000; i++) {
                terminal.setTerminalSize(new TerminalSize(55 + i % 7, 15 + i % 6));
                if (i % 10 == 0) Thread.sleep(1);
            }
            return null;
        });
        for (FutureTask<Void> task : Arrays.asList(output, resize)) {
            Thread t = new Thread(task);
            t.setDaemon(true);
            t.start();
        }
        go.countDown();
        output.get(4, TimeUnit.SECONDS);
        resize.get(4, TimeUnit.SECONDS);
        assertNull(ManagementFactory.getThreadMXBean().findDeadlockedThreads());
        paint();
        assertEquals(terminal.getTerminalSize(), screen.getTerminalSize());
        assertEquals("log 5999", row(terminal.getTerminalSize().getRows() - 2));
        screen.println("still responsive");
        paint();
        assertEquals("still responsive", row(terminal.getTerminalSize().getRows() - 2));
    }
}
