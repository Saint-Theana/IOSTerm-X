/*
 This library is free software; you can redistribute it and/or
 modify it under the terms of the GNU Lesser General Public
 License as published by the Free Software Foundation; either
 version 2.1 of the License, or (at your option) any later version.

 This library is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 Lesser General Public License for more details.

 You should have received a copy of the GNU Lesser General Public
 License along with this library; if not, write to the Free Software
 Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301
 USA

 Please contact Saint-Theana by email the.winter.will.come@gmail.com if you need
 additional information or have any questions
 */
package io.github.sainttheana;

import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import com.googlecode.lanterna.terminal.DefaultTerminalFactory;
import com.googlecode.lanterna.terminal.Terminal;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

public class BasicTerminal implements ThreadFactory, AutoCloseable {
    private final FrameTerminalScreen screen;
    private final TerminalInputStream inputStream = new TerminalInputStream();
    public TerminalPrintStream out;
    private final Object lifecycle = new Object();
    private final CountDownLatch stopped = new CountDownLatch(1);
    private volatile boolean running, closing;
    private volatile boolean overrideStandardIn, overrideStandardOut, overrideStandardErr, inputRequested;
    private volatile IOException failure;
    private InputStream originalIn;
    private PrintStream originalOut, originalErr;
    private Thread reader, saver;

    private final File historyFile;
    private final LimitedList<String> history = new LimitedList<>(100);
    private boolean saveRequested, finishSaving, visible = true;
    private volatile boolean historyWritable = true;
    private int historyIndex;
    private String draft = "";

    public BasicTerminal() throws Exception {
        this(new File(".history"));
    }

    public BasicTerminal(File historyFile) throws IOException {
        this(new DefaultTerminalFactory(System.out, System.in, StandardCharsets.UTF_8).createTerminal(), historyFile);
    }

    /** The terminal is owned by this instance. Pass null as historyFile to disable persistence. */
    public BasicTerminal(Terminal terminal, File historyFile) throws IOException {
        try {
            screen = new FrameTerminalScreen(terminal);
        } catch (IOException | RuntimeException ex) {
            try { terminal.close(); } catch (IOException suppressed) { ex.addSuppressed(suppressed); }
            throw ex;
        }
        this.historyFile = historyFile;
        out = new TerminalPrintStream(screen);
        if (historyFile != null) initHistory(historyFile);
    }

    @Override public Thread newThread(Runnable job) { return new Thread(job, "IOSTerm-Input"); }
    public void setOverrideStandardOut(boolean override) { overrideStandardOut = override; }
    public boolean isOverrideStandardOut() { return overrideStandardOut; }
    public void setOverrideStandardErr(boolean override) { overrideStandardErr = override; }
    public boolean isOverrideStandardErr() { return overrideStandardErr; }
    public void setOverrideStandardIn(boolean override) { overrideStandardIn = override; }
    public boolean isOverrideStandardIn() { return overrideStandardIn; }
    public void setMaxContentSize(int size) { screen.setMaxContentSize(size); }
    public void setCursorText(String cursorText) { screen.setCursorText(cursorText); }
    public int getColumn() { return screen.getColumn(); }
    public IOException getLastFailure() { return failure != null ? failure : screen.getLastFailure(); }
    public TerminalInputStream getInputStream() { inputRequested = true; return inputStream; }

    public void disableInputVisibility() {
        synchronized (history) {
            visible = false;
            draft = "";
            historyIndex = history.size();
            screen.disableInputVisibility();
        }
    }

    public void enableInputVisibility() {
        synchronized (history) {
            if (!visible) screen.clear();
            visible = true;
            screen.enableInputVisibility();
        }
    }

    public void initHistory(File file) {
        if (!file.isFile()) return;
        try {
            LimitedList<String> loaded;
            try { loaded = readHistory(file, StandardCharsets.UTF_8); }
            catch (MalformedInputException legacy) {
                // Prior releases used the platform default (e.g. GBK on some Windows systems).
                if (Charset.defaultCharset().equals(StandardCharsets.UTF_8)) throw legacy;
                loaded = readHistory(file, Charset.defaultCharset());
            }
            synchronized (history) {
                history.clear();
                for (int i = 0; i < loaded.size(); i++) history.add(loaded.get(i));
                historyIndex = history.size();
            }
        } catch (IOException ex) {
            if (file.equals(historyFile)) historyWritable = false;
            failure = ex; // never overwrite an unreadable history with a partial copy
        }
    }

    private static LimitedList<String> readHistory(File file, Charset charset) throws IOException {
        LimitedList<String> loaded = new LimitedList<>(100);
        try (BufferedReader in = Files.newBufferedReader(file.toPath(), charset)) {
            String line;
            while ((line = in.readLine()) != null) loaded.add(line);
        }
        return loaded;
    }

    public void saveHistory(File file) {
        List<String> lines = new ArrayList<>();
        synchronized (history) {
            for (int i = 0; i < history.size(); i++) lines.add(history.get(i));
        }
        Path target = file.toPath().toAbsolutePath();
        try {
            Path temp = Files.createTempFile(target.getParent(), ".iosterm-", ".tmp");
            try {
                Files.write(temp, lines, StandardCharsets.UTF_8);
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally { Files.deleteIfExists(temp); }
        } catch (IOException ex) { failure = ex; }
    }

    private void saveLoop() {
        try {
            while (true) {
                synchronized (history) {
                    while (!saveRequested && !finishSaving) history.wait();
                    if (!saveRequested) return;
                    saveRequested = false;
                }
                saveHistory(historyFile);
            }
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
    }

    private void recall(int direction) {
        if (screen.isBrowsing()) {
            screen.scrollLines(direction);
            return;
        }
        synchronized (history) {
            if (!visible || history.size() == 0) return;
            if (historyIndex == history.size()) draft = screen.getInput();
            historyIndex = Math.min(history.size(), Math.max(0, historyIndex + direction));
            screen.wrap(historyIndex == history.size() ? draft : history.get(historyIndex));
        }
    }

    private void submit() {
        synchronized (history) {
            String command = screen.getInput();
            screen.clear();
            if (visible) {
                screen.println(screen.getCusorText() + command);
                if (!command.trim().isEmpty()) {
                    history.add(command);
                    if (historyFile != null && historyWritable) {
                        saveRequested = true;
                        history.notifyAll();
                    }
                }
            }
            historyIndex = history.size();
            draft = "";
            if (inputRequested) {
                inputStream.submit((command + "\n").getBytes(Charset.defaultCharset()), !visible);
            }
        }
    }

    private void onKey(KeyStroke key) {
        if (key.isCtrlDown() && key.getKeyType() == KeyType.Character) {
            switch (key.getCharacter()) {
                case 'b': screen.browse(); break;
                case 'f': screen.freeze(); break;
                default: break;
            }
            return;
        }
        switch (key.getKeyType()) {
            case Character: screen.append(key.getCharacter()); break;
            case Backspace: screen.delete(); break;
            case Delete: screen.deleteForward(); break;
            case ArrowUp: recall(-1); break;
            case ArrowDown: recall(1); break;
            case ArrowLeft: screen.goLeft(); break;
            case ArrowRight: screen.goRight(); break;
            case PageUp: screen.pageUp(1); break;
            case PageDown: screen.pageDown(1); break;
            case Home: screen.goToStart(); break;
            case End: screen.gotoEnd(); break;
            case Enter: submit(); break;
            case Escape:
                if (screen.isFrozen()) screen.freeze();
                else if (screen.isBrowsing()) screen.browse();
                break;
            default: break;
        }
    }

    private void inputLoop() {
        try {
            while (running && screen.getLastFailure() == null) {
                KeyStroke key = screen.pollInput();
                if (key == null) {
                    Thread.sleep(8);
                } else if (key.getKeyType() == KeyType.EOF) {
                    break;
                } else if (running) {
                    onKey(key);
                }
            }
        } catch (InterruptedException ex) {
            // A normal shutdown wakes the reader when it is idle.
        } catch (IOException | RuntimeException ex) {
            if (running) failure = new IOException("Terminal input failed", ex);
        } finally { destroy(); }
    }

    public void process() throws IOException {
        synchronized (lifecycle) {
            if (closing) throw new IOException("Terminal is closed");
            if (running) return;
            originalIn = System.in;
            originalOut = System.out;
            originalErr = System.err;
            try {
                screen.startScreen();
                if (overrideStandardIn) System.setIn(getInputStream());
                if (overrideStandardOut) System.setOut(out);
                if (overrideStandardErr) System.setErr(out);
                if (historyFile != null && historyWritable) {
                    saver = new Thread(this::saveLoop, "IOSTerm-History");
                    saver.setDaemon(true);
                    saver.start();
                }
                reader = newThread(this::inputLoop);
                running = true;
                reader.start();
            } catch (IOException | RuntimeException ex) {
                destroy();
                throw ex;
            }
        }
    }

    @Override public void close() { destroy(); }

    public void destroy() {
        boolean owner;
        synchronized (lifecycle) {
            owner = !closing;
            closing = true;
            running = false;
        }
        if (!owner) {
            if (Thread.currentThread() != reader) {
                try { stopped.await(5, TimeUnit.SECONDS); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            }
            return;
        }
        boolean interrupted = Thread.interrupted();
        try {
            if (originalIn != null && System.in == inputStream) System.setIn(originalIn);
            if (originalOut != null && System.out == out) System.setOut(originalOut);
            if (originalErr != null && System.err == out) System.setErr(originalErr);
            if (reader != null && reader != Thread.currentThread()) {
                reader.interrupt();
                try { reader.join(1000); } catch (InterruptedException ex) { interrupted = true; }
            }
            inputStream.close();
            synchronized (history) {
                finishSaving = true;
                history.notifyAll();
            }
            try { screen.stopScreen(); }
            catch (IOException ex) { failure = ex; }
            try { screen.getTerminal().close(); }
            catch (IOException ex) { failure = ex; }
            if (saver != null && saver != Thread.currentThread()) {
                try { saver.join(1500); } catch (InterruptedException ex) { interrupted = true; }
                if (saver.isAlive()) failure = new IOException("History save timed out");
            }
        } finally {
            stopped.countDown();
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
