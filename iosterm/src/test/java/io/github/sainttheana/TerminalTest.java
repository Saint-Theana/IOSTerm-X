package io.github.sainttheana;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import com.googlecode.lanterna.terminal.virtual.DefaultVirtualTerminal;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class TerminalTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private final DefaultVirtualTerminal term = new DefaultVirtualTerminal(new TerminalSize(40, 8));
    private void key(KeyType type) { term.addInput(new KeyStroke(type)); }
    private void type(String s) {
        for (char c : s.toCharArray()) term.addInput(new KeyStroke(c, false, false));
    }

    @Test(timeout=6000) public void enteredCommandsPreservePathsDraftAndWhitespace() throws Exception {
        File file = temp.newFile();
        BasicTerminal app = new BasicTerminal(term, file);
        try (BasicTerminal terminal = app) {
            BufferedReader reader = new BufferedReader(new InputStreamReader(terminal.getInputStream()));
            terminal.process();
            terminal.process();
            String path = "  C:\\test\\name 中文  ";
            type(path); key(KeyType.Enter);
            type("draft"); key(KeyType.ArrowUp); key(KeyType.ArrowDown); key(KeyType.Enter);
            assertEquals(path, reader.readLine());
            assertEquals("draft", reader.readLine());
            terminal.disableInputVisibility();
            key(KeyType.ArrowUp);
            type("fake-secret"); key(KeyType.Enter);
            assertEquals("fake-secret", reader.readLine());
            terminal.enableInputVisibility();
            key(KeyType.ArrowUp); key(KeyType.Enter);
            assertEquals("draft", reader.readLine());
        }
        app.destroy();
        assertNull(app.getLastFailure());
        assertEquals(Arrays.asList("  C:\\test\\name 中文  ", "draft", "draft"),
                Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
    }

    @Test(timeout=6000) public void eofRestoresStandardStreamsReleasesReadersAndStopsWorkers() throws Exception {
        InputStream in = System.in;
        PrintStream out = System.out, err = System.err;
        BasicTerminal terminal = new BasicTerminal(term, temp.newFile());
        try {
            terminal.setOverrideStandardIn(true);
            terminal.setOverrideStandardOut(true);
            terminal.setOverrideStandardErr(true);
            terminal.process();
            assertSame(terminal.out, System.out);
            assertSame(terminal.out, System.err);
            assertSame(terminal.getInputStream(), System.in);
            System.out.println("output");
            InputDistributor distributor = new InputDistributor();
            distributor.start();
            key(KeyType.EOF);
            distributor.join(1500);
            assertFalse(distributor.isAlive());
        } finally { terminal.destroy(); }
        assertSame(in, System.in);
        assertSame(out, System.out);
        assertSame(err, System.err);
        assertNull(terminal.getLastFailure());
        assertThrows(IOException.class, terminal::process);
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().startsWith("IOSTerm-")) {
                thread.join(800);
                assertFalse(thread.getName(), thread.isAlive());
            }
        }
    }

    @Test(timeout=6000) public void repeatedCloseDoesNotOverwriteAnotherOutputStream() throws Exception {
        PrintStream saved = System.out;
        PrintStream replacement = new PrintStream(new java.io.ByteArrayOutputStream());
        try {
            try (BasicTerminal terminal = new BasicTerminal(term, null)) {
                terminal.setOverrideStandardOut(true);
                terminal.process();
                System.setOut(replacement);
            }
            assertSame(replacement, System.out);
        } finally { System.setOut(saved); }
    }

    @Test(timeout=6000) public void slowTerminalDoesNotBlockProducersOrResizeNotification() throws Exception {
        CountDownLatch flushing = new CountDownLatch(1), release = new CountDownLatch(1);
        DefaultVirtualTerminal slow = new DefaultVirtualTerminal() {
            @Override public synchronized void flush() {
                flushing.countDown();
                try { release.await(4, TimeUnit.SECONDS); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
                super.flush();
            }
        };
        FrameTerminalScreen screen = new FrameTerminalScreen(slow);
        screen.setMaxContentSize(15);
        try {
            screen.startScreen();
            assertTrue(flushing.await(1, TimeUnit.SECONDS));
            FutureTask<Void> work = new FutureTask<>(() -> {
                for (int i = 0; i < 10000; i++) screen.println("log " + i);
                screen.onResized(slow, new TerminalSize(60, 7));
                screen.wrap("still editable");
                return null;
            });
            Thread writer = new Thread(work);
            writer.setDaemon(true);
            writer.start();
            work.get(1500, TimeUnit.MILLISECONDS);
            assertEquals("still editable", screen.getInput());
            assertFalse(screen.awaitRefresh(10));
            release.countDown();
            assertTrue(screen.awaitRefresh(1800));
            assertEquals(60, screen.getColumn());
            assertNull(screen.getLastFailure());
        } finally {
            release.countDown();
            screen.stopScreen();
        }
    }

    @Test(timeout=6000) public void longInteractivePasteAndImmediateShutdownSaveLastCommand() throws Exception {
        File file = temp.newFile();
        String longLine = String.join("", Collections.nCopies(4097, "x"));
        try (BasicTerminal app = new BasicTerminal(term, file)) {
            BufferedReader reader = new BufferedReader(new InputStreamReader(app.getInputStream()));
            app.process();
            type(longLine);
            key(KeyType.Enter);
            type("next");
            key(KeyType.Enter);
            assertEquals(longLine, reader.readLine());
            assertEquals("next", reader.readLine());
        }
        assertEquals(Arrays.asList(longLine, "next"), Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
    }
}
